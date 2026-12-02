package dev.squeeze.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SqueezeEngineInstrumentedTest {
    @Test
    fun endToEndSearchableWatermarkedRedactedPdfSucceedsOnDevice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val tmpPng = File(ctx.cacheDir, "ui_test_invoice.png")
        val bmp = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 56f
                isFakeBoldText = true
            }
            canvas.drawText("SQUEEZE INVOICE 2026", 80f, 180f, paint)
            canvas.drawText("TOTAL AMOUNT PAID", 80f, 280f, paint)
            FileOutputStream(tmpPng).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        } finally {
            bmp.recycle()
        }

        val inputItem = InputItem(
            id = "test_invoice",
            sourceUri = Uri.fromFile(tmpPng),
            stagedFile = tmpPng,
            name = "invoice.png",
            sizeBytes = tmpPng.length(),
            mimeType = "image/png",
            kind = InputKind.IMAGE,
            redactions = listOf(CropRect(0.05f, 0.70f, 0.45f, 0.90f)),
            origin = InputOrigin.SCANNER,
            originDetail = "Camera Scan",
        )

        val config = SqueezeConfig(
            target = OutputTarget.PDF,
            quality = 80,
            maxDim = 1280,
            flattenPdf = true,
            searchablePdf = true,
            watermarkText = "COPY",
            customPdfName = "verified_receipt",
        )

        try {
            val summary = SqueezeEngine.processBatch(ctx, listOf(inputItem), config) { _, _, _ -> }
            assertTrue("Errors: ${summary.errors}", summary.errors.isEmpty())
            assertEquals(1, summary.items.size)

            val firstResult = summary.items.first()
            assertEquals(InputOrigin.SCANNER, firstResult.origin)
            assertEquals("Camera Scan", firstResult.originDetail)
            assertEquals(listOf("invoice.png"), firstResult.sourceNames)

            val recorded = HistoryStore.recordRun(ctx, 1, summary)
            assertEquals(1, recorded.processedDocs.size)
            val docRecord = recorded.processedDocs.first()
            assertEquals(InputOrigin.SCANNER, docRecord.origin)
            assertEquals(listOf("invoice.png"), docRecord.sourceNames)
            assertTrue(HistoryStore.existingFileFor(docRecord) != null)

            val outPdf = firstResult.outputFile
            assertTrue(outPdf.exists() && outPdf.length() > 512L)

            PdfBoxOptimizer.ensureInit(ctx)
            PDDocument.load(outPdf).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val text = PDFTextStripper().getText(doc)
                assertTrue("Expected watermark text COPY inside PDF, got: $text", text.contains("COPY"))
                assertTrue(
                    "Expected OCR words inside PDF, got: $text",
                    text.contains("INVOICE", ignoreCase = true) || text.contains("2026"),
                )
            }
        } finally {
            HistoryStore.clearHistory(ctx)
            tmpPng.delete()
        }
    }

    @Test
    fun lanDropServerEnforcesPinRejectsTruncatedUploadsAndAcceptsCompleteFiles() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val receivedCount = AtomicInteger(0)
        var lastReceivedSize = 0L
        val server = LanDropServer(
            context = ctx,
            snapshotProvider = {
                LanDropSnapshot(
                    queue = emptyList(),
                    outputs = emptyList(),
                    isProcessing = false,
                    progressFraction = 0f,
                    progressText = "",
                    canTriggerSqueeze = false,
                )
            },
            onFileReceived = { file, _, _ ->
                receivedCount.incrementAndGet()
                lastReceivedSize = file.length()
                true
            },
            onTriggerSqueeze = { false },
        )
        server.start()
        val port = server.baseUrl!!.substringAfterLast(':').toInt()
        try {
            // 1. /status without PIN -> 401
            val unauthConn = (URL("http://127.0.0.1:$port/status").openConnection() as HttpURLConnection)
            assertEquals(401, unauthConn.responseCode)
            unauthConn.disconnect()

            // 2. /status with PIN -> 200
            val authConn = (URL("http://127.0.0.1:$port/status?pin=${server.sessionPin}").openConnection() as HttpURLConnection)
            assertEquals(200, authConn.responseCode)
            authConn.disconnect()

            // 3. Truncated upload (declares 500 bytes, sends 64 and closes) -> rejected & NOT queued
            Socket("127.0.0.1", port).use { sock ->
                val os = sock.getOutputStream()
                val hdr = (
                    "POST /upload?pin=${server.sessionPin} HTTP/1.1\r\n" +
                        "Host: localhost\r\n" +
                        "Content-Length: 500\r\n" +
                        "X-File-Name: broken.jpg\r\n" +
                        "Content-Type: image/jpeg\r\n\r\n"
                    ).toByteArray(StandardCharsets.US_ASCII)
                os.write(hdr)
                os.write(ByteArray(64) { 1 })
                os.flush()
            }
            Thread.sleep(150)
            assertEquals(0, receivedCount.get())

            // 4. Complete upload -> 200 & exact size received
            val payload = ByteArray(256) { it.toByte() }
            val uploadConn = (URL("http://127.0.0.1:$port/upload").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("X-Squeeze-Pin", server.sessionPin)
                setRequestProperty("X-File-Name", "sample.jpg")
                setRequestProperty("Content-Type", "image/jpeg")
                setFixedLengthStreamingMode(payload.size)
            }
            uploadConn.outputStream.use { it.write(payload) }
            assertEquals(200, uploadConn.responseCode)
            uploadConn.disconnect()
            assertEquals(1, receivedCount.get())
            assertEquals(256L, lastReceivedSize)
        } finally {
            server.stop()
        }
    }
}
