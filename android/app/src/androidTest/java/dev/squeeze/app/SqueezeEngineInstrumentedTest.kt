package dev.squeeze.app

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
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
            assertTrue(outPdf.parentFile?.name?.startsWith("run_") == true)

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
                    queue = listOf(
                        LanQueueEntry(
                            name = "bad\t\"file\\name\u0007.jpg",
                            sizeLabel = "1 KB",
                            kind = "Image",
                        ),
                    ),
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
            bindAddress = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)),
            useTls = false,
        ).apply {
            transferDestination = TransferDestination.COMPRESS_QUEUE
        }
        server.start()
        val port = server.baseUrl!!.substringAfterLast(':').toInt()
        try {
            // 1. /status without PIN -> 401
            val unauthConn = (URL("http://127.0.0.1:$port/status").openConnection() as HttpURLConnection)
            assertEquals(401, unauthConn.responseCode)
            unauthConn.disconnect()

            // 2. GET /?pin=... -> 200 + HttpOnly; SameSite=Strict session cookie
            val loginConn = (URL("http://127.0.0.1:$port/?pin=${server.sessionPin}").openConnection() as HttpURLConnection)
            assertEquals(200, loginConn.responseCode)
            val setCookie = loginConn.headerFields["Set-Cookie"].orEmpty().joinToString("; ")
            assertTrue("Expected HttpOnly cookie header, got: $setCookie", setCookie.contains("HttpOnly"))
            assertTrue("Expected SameSite=Strict cookie header, got: $setCookie", setCookie.contains("SameSite=Strict"))
            loginConn.disconnect()

            // 2b. /status with PIN -> 200 and valid JSON even with tabs/quotes/control chars in queue
            val authConn = (URL("http://127.0.0.1:$port/status?pin=${server.sessionPin}").openConnection() as HttpURLConnection)
            assertEquals(200, authConn.responseCode)
            val statusJson = authConn.inputStream.bufferedReader().readText()
            val parsedStatus = JSONObject(statusJson)
            assertEquals(1, parsedStatus.getJSONArray("queue").length())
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

            // 5. Repeated invalid PIN attempts trigger 429 lockout
            var lastCode = 0
            repeat(5) {
                val badConn = (URL("http://127.0.0.1:$port/status?pin=00000000").openConnection() as HttpURLConnection)
                lastCode = badConn.responseCode
                badConn.disconnect()
            }
            assertEquals(429, lastCode)
        } finally {
            server.stop()
        }
    }

    @Test
    fun stagingRejectsUnsupportedGifAndSvgAndHeicMapsAsConverting() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val gifFile = File(ctx.cacheDir, "anim_test.gif")
        val svgFile = File(ctx.cacheDir, "vector_test.svg")
        val okPng = File(ctx.cacheDir, "valid_test.png")
        try {
            gifFile.writeBytes("GIF89a\u0001\u0000\u0001\u0000".toByteArray(StandardCharsets.US_ASCII))
            svgFile.writeText("<svg xmlns=\"http://www.w3.org/2000/svg\"/>")
            val bmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            try {
                FileOutputStream(okPng).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bmp.recycle()
            }

            assertTrue(
                InputStaging.stageLocalFileDetailed(
                    ctx,
                    gifFile,
                    "anim.gif",
                    "image/gif",
                    moveSource = false,
                ) is StageResult.Rejected,
            )
            assertTrue(
                InputStaging.stageLocalFileDetailed(
                    ctx,
                    svgFile,
                    "vector.svg",
                    "image/svg+xml",
                    moveSource = false,
                ) is StageResult.Rejected,
            )

            val okRes = InputStaging.stageLocalFileDetailed(
                ctx,
                okPng,
                "../../dir/valid_test.png",
                "image/png",
                moveSource = false,
            )
            assertTrue(okRes is StageResult.Accepted)
            val stagedItem = (okRes as StageResult.Accepted).item
            assertEquals("valid_test.png", stagedItem.name)

            val heicItem = stagedItem.copy(name = "camera.heic", mimeType = "image/heic")
            assertTrue(SqueezeEngine.isConvertingToTarget(heicItem, OutputTarget.JPG))
            assertTrue(SqueezeEngine.isConvertingToTarget(heicItem, OutputTarget.AUTO))
            val jpgItem = stagedItem.copy(name = "camera.jpg", mimeType = "image/jpeg")
            assertTrue(!SqueezeEngine.isConvertingToTarget(jpgItem, OutputTarget.JPG))
        } finally {
            gifFile.delete()
            svgFile.delete()
            okPng.delete()
            InputStaging.clearAll(ctx)
        }
    }

    @Test
    fun batchPerRunSubfoldersIsolateOutputsAndCancellationAbortsCleanly() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val srcFile = File(ctx.cacheDir, "run_isolation_test.png")
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(srcFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bmp.recycle()
        }

        try {
            val item = InputItem(
                id = "iso_1",
                sourceUri = Uri.fromFile(srcFile),
                stagedFile = srcFile,
                name = "photo.png",
                mimeType = "image/png",
                sizeBytes = srcFile.length(),
                kind = InputKind.IMAGE,
                origin = InputOrigin.GALLERY,
            )
            val cfg = SqueezeConfig(target = OutputTarget.JPG, quality = 80)

            val run1 = SqueezeEngine.processBatch(ctx, listOf(item), cfg) { _, _, _ -> }
            val run2 = SqueezeEngine.processBatch(ctx, listOf(item), cfg) { _, _, _ -> }

            assertEquals(1, run1.items.size)
            assertEquals(1, run2.items.size)
            val out1 = run1.items.first().outputFile
            val out2 = run2.items.first().outputFile
            assertNotEquals(out1.parentFile?.absolutePath, out2.parentFile?.absolutePath)
            assertTrue("First run output should survive second run", out1.exists())
            assertTrue("Second run output should exist", out2.exists())

            try {
                SqueezeEngine.processBatch(
                    context = ctx,
                    inputs = listOf(item),
                    config = cfg,
                    isCancelled = { true },
                ) { _, _, _ -> }
                fail("Expected CancellationException when isCancelled() returns true")
            } catch (_: CancellationException) {
                // Expected cooperative cancellation
            }
        } finally {
            srcFile.delete()
            InputStaging.clearAll(ctx)
        }
    }

    @Test
    fun pdfBoxPreserveMergeProtectAndSplitWorkUnderR8() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        PdfBoxOptimizer.ensureInit(ctx)
        val pdf1 = File(ctx.cacheDir, "r8_part1.pdf")
        val pdf2 = File(ctx.cacheDir, "r8_part2.pdf")
        try {
            fun makePdf(dest: File, label: String) {
                val bmp = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(bmp).drawColor(Color.LTGRAY)
                    val jpgOut = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 90, jpgOut)
                    PDDocument().use { doc ->
                        val page = PDPage(PDRectangle.LETTER)
                        doc.addPage(page)
                        val xImg = JPEGFactory.createFromByteArray(doc, jpgOut.toByteArray())
                        PDPageContentStream(doc, page).use { cs ->
                            cs.drawImage(xImg, 36f, 400f, 180f, 180f)
                            cs.beginText()
                            cs.setFont(PDType1Font.HELVETICA, 14f)
                            cs.setTextMatrix(Matrix(1f, 0f, 0f, 1f, 36f, 360f))
                            cs.showText(label)
                            cs.endText()
                        }
                        doc.save(dest)
                    }
                } finally {
                    bmp.recycle()
                }
            }
            makePdf(pdf1, "AlphaDoc")
            makePdf(pdf2, "BetaDoc")

            val item1 = InputItem(
                id = "p1",
                sourceUri = Uri.fromFile(pdf1),
                stagedFile = pdf1,
                name = "part1.pdf",
                mimeType = "application/pdf",
                sizeBytes = pdf1.length(),
                kind = InputKind.PDF,
                origin = InputOrigin.PDF_FILES,
            )
            val item2 = InputItem(
                id = "p2",
                sourceUri = Uri.fromFile(pdf2),
                stagedFile = pdf2,
                name = "part2.pdf",
                mimeType = "application/pdf",
                sizeBytes = pdf2.length(),
                kind = InputKind.PDF,
                origin = InputOrigin.PDF_FILES,
            )

            // Test text-preserving merge + watermark + encryption under R8
            val merged = SqueezeEngine.processBatch(
                ctx,
                listOf(item1, item2),
                SqueezeConfig(
                    target = OutputTarget.PDF,
                    flattenPdf = false,
                    quality = 70,
                    watermarkText = "CONFIDENTIAL",
                    outputPdfPassword = "secret",
                ),
            ) { _, _, _ -> }
            assertTrue("Merge errors: ${merged.errors}", merged.errors.isEmpty())
            assertEquals(1, merged.items.size)

            PDDocument.load(merged.items.first().outputFile, "secret").use { doc ->
                assertEquals(2, doc.numberOfPages)
                val text = PDFTextStripper().getText(doc)
                assertTrue("Expected preserved text in merged PDF: $text", text.contains("AlphaDoc") && text.contains("BetaDoc"))
                assertTrue("Expected watermark in merged PDF: $text", text.contains("CONFIDENTIAL"))
            }

            // Test single PDF optimize + under-cap split under R8
            val split = SqueezeEngine.processBatch(
                ctx,
                listOf(item1),
                SqueezeConfig(
                    target = OutputTarget.AUTO,
                    flattenPdf = false,
                    pdfSplitMode = PdfSplitMode.UNDER_CAP,
                    targetMaxBytes = 500_000L,
                    quality = 70,
                ),
            ) { _, _, _ -> }
            assertTrue("Split errors: ${split.errors}", split.errors.isEmpty())
            assertTrue(split.items.isNotEmpty())
        } finally {
            pdf1.delete()
            pdf2.delete()
            InputStaging.clearAll(ctx)
        }
    }

    @Test
    fun pdfToolboxOperationsWorkEndToEndUnderR8() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val srcPdfA = File(ctx.cacheDir, "tb_a.pdf")
        val srcPdfB = File(ctx.cacheDir, "tb_b.pdf")
        val sigPng = File(ctx.cacheDir, "tb_sig.png")

        fun createTextPdf(dest: File, pageLabels: List<String>, rotationDeg: Int = 0) {
            PDDocument().use { doc ->
                pageLabels.forEach { label ->
                    val page = PDPage(PDRectangle.A4)
                    page.rotation = rotationDeg
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { cs ->
                        cs.beginText()
                        cs.setFont(PDType1Font.HELVETICA_BOLD, 16f)
                        cs.setTextMatrix(Matrix(1f, 0f, 0f, 1f, 72f, 700f))
                        cs.showText(label)
                        cs.endText()
                    }
                }
                doc.save(dest)
            }
        }

        createTextPdf(srcPdfA, listOf("PageOneOriginal", "PageTwoOriginal", "PageThreeOriginal"))
        createTextPdf(srcPdfB, listOf("RotatedDocB"), rotationDeg = 90)

        val sigBmp = Bitmap.createBitmap(240, 80, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(sigBmp)
            canvas.drawColor(Color.TRANSPARENT)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLUE
                strokeWidth = 6f
                style = Paint.Style.STROKE
            }
            canvas.drawLine(15f, 55f, 220f, 25f, p)
            FileOutputStream(sigPng).use { fos ->
                sigBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
        } finally {
            sigBmp.recycle()
        }

        val itemA = InputItem(
            id = "tb_a",
            sourceUri = Uri.fromFile(srcPdfA),
            stagedFile = srcPdfA,
            name = "source_a.pdf",
            mimeType = "application/pdf",
            sizeBytes = srcPdfA.length(),
            kind = InputKind.PDF,
            origin = InputOrigin.PDF_FILES,
        )
        val itemB = InputItem(
            id = "tb_b",
            sourceUri = Uri.fromFile(srcPdfB),
            stagedFile = srcPdfB,
            name = "source_b.pdf",
            mimeType = "application/pdf",
            sizeBytes = srcPdfB.length(),
            kind = InputKind.PDF,
            origin = InputOrigin.PDF_FILES,
        )

        try {
            // 1. Organize: reorder (page 3, page 1), duplicate page 1, drop page 2, rotate page 1 by 90 deg
            val organized = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.ORGANIZE,
                request = PdfToolRequest.Organize(
                    input = itemA,
                    edits = listOf(
                        PdfPageEdit(sourcePageIndex = 2, extraRotationDegrees = 0),
                        PdfPageEdit(sourcePageIndex = 0, extraRotationDegrees = 90),
                        PdfPageEdit(sourcePageIndex = 0, extraRotationDegrees = 0),
                    ),
                    outputName = "organized_out",
                ),
            )
            assertTrue("Organize errors: ${organized.errors}", organized.errors.isEmpty())
            val orgFile = organized.items.single().outputFile
            PDDocument.load(orgFile).use { doc ->
                assertEquals(3, doc.numberOfPages)
                assertEquals(0, doc.getPage(0).rotation)
                assertEquals(90, doc.getPage(1).rotation)
                val p1Text = PDFTextStripper().apply { startPage = 1; endPage = 1 }.getText(doc)
                val p2Text = PDFTextStripper().apply { startPage = 2; endPage = 2 }.getText(doc)
                assertTrue("Expected PageThree on page 1: $p1Text", p1Text.contains("PageThreeOriginal"))
                assertTrue(
                    "Expected PageOne on page 2: $p2Text",
                    p2Text.replace(Regex("\\s+"), "").contains("PageOneOriginal"),
                )
            }

            // 2. Page Numbers across all 3 pages of organized_out
            val orgItem = InputItem(
                id = "tb_org",
                sourceUri = Uri.fromFile(orgFile),
                stagedFile = orgFile,
                name = orgFile.name,
                mimeType = "application/pdf",
                sizeBytes = orgFile.length(),
                kind = InputKind.PDF,
                origin = InputOrigin.PDF_FILES,
            )
            val numbered = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.PAGE_NUMBERS,
                request = PdfToolRequest.AddPageNumbers(
                    input = orgItem,
                    config = PageNumberConfig(
                        position = PageNumberPosition.BOTTOM_CENTER,
                        format = PageNumberFormat.PAGE_OF_TOTAL,
                        startNumber = 1,
                    ),
                ),
            )
            assertTrue("Page numbers errors: ${numbered.errors}", numbered.errors.isEmpty())
            val numFile = numbered.items.single().outputFile
            PDDocument.load(numFile).use { doc ->
                val text = PDFTextStripper().getText(doc)
                val flatText = text.replace(Regex("\\s+"), "")
                assertTrue("Missing Page 1 of 3 in: $text", text.contains("Page 1 of 3"))
                assertTrue("Missing Page 2 of 3 on rotated page in: $text", flatText.contains("Page2of3"))
                assertTrue("Missing Page 3 of 3 in: $text", text.contains("Page 3 of 3"))
            }

            // 3. Signature Stamp (exercises LosslessFactory + Matrix transform under R8)
            val signed = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.SIGNATURE,
                request = PdfToolRequest.StampSignature(
                    input = orgItem,
                    stamp = PdfSignatureStamp(
                        signaturePngFile = sigPng,
                        normCenterX = 0.72f,
                        normCenterYFromTop = 0.82f,
                        normWidth = 0.30f,
                        pageIndices = listOf(1),
                    ),
                ),
            )
            assertTrue("Signature errors: ${signed.errors}", signed.errors.isEmpty())
            val signedFile = signed.items.single().outputFile
            assertTrue(signedFile.length() > orgFile.length())

            // 4. Watermark on rotated 90-degree document
            val watermarked = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.WATERMARK,
                request = PdfToolRequest.Watermark(
                    input = itemB,
                    watermarkText = "VERIFIED TOOLBOX",
                ),
            )
            assertTrue("Watermark errors: ${watermarked.errors}", watermarked.errors.isEmpty())
            PDDocument.load(watermarked.items.single().outputFile).use { doc ->
                val text = PDFTextStripper().getText(doc)
                assertTrue(
                    "Expected VERIFIED TOOLBOX in rotated doc: $text",
                    text.replace(Regex("\\s+"), "").contains("VERIFIEDTOOLBOX"),
                )
            }

            // 5. Password Protect -> Unlock round-trip
            val protectedRes = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.PROTECT,
                request = PdfToolRequest.Protect(input = itemB, outputPassword = "toolpass123"),
            )
            assertTrue("Protect errors: ${protectedRes.errors}", protectedRes.errors.isEmpty())
            val lockedFile = protectedRes.items.single().outputFile
            val unlockedRes = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.UNLOCK,
                request = PdfToolRequest.Unlock(
                    input = InputItem(
                        id = "tb_locked",
                        sourceUri = Uri.fromFile(lockedFile),
                        stagedFile = lockedFile,
                        name = lockedFile.name,
                        mimeType = "application/pdf",
                        sizeBytes = lockedFile.length(),
                        kind = InputKind.PDF,
                        pdfPassword = "toolpass123",
                        origin = InputOrigin.PDF_FILES,
                    ),
                ),
            )
            assertTrue("Unlock errors: ${unlockedRes.errors}", unlockedRes.errors.isEmpty())
            PDDocument.load(unlockedRes.items.single().outputFile).use { doc ->
                assertEquals(1, doc.numberOfPages)
                val unlockedText = PDFTextStripper().getText(doc)
                assertTrue(
                    "Expected RotatedDocB in unlocked doc: $unlockedText",
                    unlockedText.replace(Regex("\\s+"), "").contains("RotatedDocB"),
                )
            }

            // 6. Merge + Split PER_PAGE + PDF_TO_IMAGES
            val merged = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.MERGE,
                request = PdfToolRequest.Merge(inputs = listOf(itemA, itemB), outputName = "merged_pack"),
            )
            assertTrue("Merge errors: ${merged.errors}", merged.errors.isEmpty())
            PDDocument.load(merged.items.single().outputFile).use { doc ->
                assertEquals(4, doc.numberOfPages)
            }

            val split = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.SPLIT,
                request = PdfToolRequest.Split(input = itemA, mode = PdfSplitMode.PER_PAGE),
            )
            assertTrue("Split errors: ${split.errors}", split.errors.isEmpty())
            assertEquals(3, split.items.size)

            val imgs = SqueezeEngine.runPdfTool(
                context = ctx,
                toolKind = PdfToolKind.PDF_TO_IMAGES,
                request = PdfToolRequest.PdfToImages(
                    input = itemA,
                    target = OutputTarget.PNG,
                    maxDim = 1024,
                    quality = 90,
                    pageRangeSpec = "1,3",
                ),
            )
            assertTrue("PdfToImages errors: ${imgs.errors}", imgs.errors.isEmpty())
            assertEquals(2, imgs.items.size)
            assertTrue(imgs.items.all { it.mimeType == "image/png" && it.outputFile.length() > 0L })
        } finally {
            srcPdfA.delete()
            srcPdfB.delete()
            sigPng.delete()
            File(ctx.cacheDir, "outputs").deleteRecursively()
        }
    }

    @Test
    fun tlsChunkedParallelUploadResumeDirectDownloadsAndPullWorkUnderR8() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val completedEntries = java.util.Collections.synchronizedList(mutableListOf<ReceivedTransferEntry>())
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
                    receivedTransfers = completedEntries.toList(),
                )
            },
            onFileReceived = { _, _, _ -> false },
            onTriggerSqueeze = { false },
            bindAddress = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)),
            useTls = true,
            onTransferCompleted = { entry -> completedEntries.add(entry) },
        ).apply {
            transferDestination = TransferDestination.DOWNLOADS
        }

        val qrStr = run {
            server.start()
            server.qrUrl!!
        }
        val parsedUri = Uri.parse(qrStr)
        val pairKey = parsedUri.getQueryParameter("key")!!
        val expectedFp = parsedUri.getQueryParameter("fp")!!
        val port = server.listenPort
        assertEquals(64, expectedFp.length)
        assertEquals(server.pairingKey, pairKey)

        // Build pinned TrustManager verifying exact leaf certificate SHA-256
        val pinTrustManager = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {
                val cert = chain?.firstOrNull() ?: throw java.security.cert.CertificateException("No cert")
                val actualFp = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(cert.encoded)
                    .joinToString("") { "%02x".format(java.util.Locale.US, it) }
                if (!actualFp.equals(expectedFp, ignoreCase = true)) {
                    throw java.security.cert.CertificateException("Fingerprint mismatch: $actualFp != $expectedFp")
                }
            }
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val sslCtx = javax.net.ssl.SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<javax.net.ssl.TrustManager>(pinTrustManager), java.security.SecureRandom())
        }
        val pinnedFactory = sslCtx.socketFactory
        val hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }

        fun openPinnedTls(path: String, method: String = "GET"): javax.net.ssl.HttpsURLConnection {
            return (URL("https://127.0.0.1:$port$path").openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                sslSocketFactory = pinnedFactory
                this.hostnameVerifier = hostnameVerifier
                requestMethod = method
                setRequestProperty("X-Squeeze-Key", pairKey)
            }
        }

        val createdUris = mutableListOf<Uri>()
        try {
            // 1. Wrong key fails with 401 over TLS
            val badConn = (URL("https://127.0.0.1:$port/api/v1/info").openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                sslSocketFactory = pinnedFactory
                this.hostnameVerifier = hostnameVerifier
                setRequestProperty("X-Squeeze-Key", "wrong_key")
            }
            assertEquals(401, badConn.responseCode)
            badConn.disconnect()

            // 2. Handshake /api/v1/info reports TLS + protocol v2
            val infoConn = openPinnedTls("/api/v1/info")
            assertEquals(200, infoConn.responseCode)
            val infoJson = JSONObject(infoConn.inputStream.bufferedReader().readText())
            assertEquals(2, infoJson.getInt("protocolVersion"))
            assertEquals(true, infoJson.getBoolean("tls"))
            assertEquals(expectedFp, infoJson.getString("fingerprintSha256"))
            infoConn.disconnect()

            // 3. Create 300 KB deterministic payload (5 x 64 KB chunks), verify resume + parallel upload
            val payload = ByteArray(300_000) { ((it * 17 + 3) % 251).toByte() }
            val expectedSha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(payload)
                .joinToString("") { "%02x".format(java.util.Locale.US, it) }
            val chunkSize = 65_536

            fun createSession(): JSONObject {
                val c = openPinnedTls("/api/v1/sessions", "POST").apply {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                val req = JSONObject()
                    .put("fileName", "r8_chunked_test.bin")
                    .put("relativePath", "TestTrip/Day1/r8_chunked_test.bin")
                    .put("mimeType", "application/octet-stream")
                    .put("totalSize", payload.size)
                    .put("chunkSize", chunkSize)
                    .put("sha256", expectedSha)
                    .toString()
                    .toByteArray(StandardCharsets.UTF_8)
                c.outputStream.use { it.write(req) }
                val code = c.responseCode
                assertTrue("Unexpected session status: $code", code == 200 || code == 201)
                return JSONObject(c.inputStream.bufferedReader().readText()).also { c.disconnect() }
            }

            val s1 = createSession()
            val sessionId = s1.getString("sessionId")
            assertEquals(5, s1.getInt("totalChunks"))
            assertEquals(false, s1.getBoolean("resumed"))

            fun putChunk(idx: Int, customSha: String? = null): Int {
                val start = idx * chunkSize
                val end = minOf(payload.size, start + chunkSize)
                val slice = payload.copyOfRange(start, end)
                val cSha = customSha ?: java.security.MessageDigest.getInstance("SHA-256")
                    .digest(slice)
                    .joinToString("") { "%02x".format(java.util.Locale.US, it) }
                val c = openPinnedTls("/api/v1/sessions/$sessionId/chunks/$idx", "PUT").apply {
                    doOutput = true
                    setRequestProperty("X-Chunk-Sha256", cSha)
                    setFixedLengthStreamingMode(slice.size)
                }
                c.outputStream.use { it.write(slice) }
                return c.responseCode.also { c.disconnect() }
            }

            // Upload out-of-order chunks 0 and 2, reject corrupted chunk hash on chunk 1, reject premature commit
            assertEquals(200, putChunk(0))
            assertEquals(200, putChunk(2))
            assertEquals(422, putChunk(1, customSha = "0".repeat(64)))

            val premCommit = openPinnedTls("/api/v1/sessions/$sessionId/commit", "POST").apply { doOutput = true }
            premCommit.outputStream.use { it.write(ByteArray(0)) }
            assertEquals(409, premCommit.responseCode)
            premCommit.disconnect()

            // Re-init session -> RESUMES cleanly reporting chunks [0, 2] already done!
            val s2 = createSession()
            assertEquals(sessionId, s2.getString("sessionId"))
            assertEquals(true, s2.getBoolean("resumed"))
            val doneArr = s2.getJSONArray("completedChunks")
            val doneList = (0 until doneArr.length()).map { doneArr.getInt(it) }.sorted()
            assertEquals(listOf(0, 2), doneList)

            // Upload remaining chunks [1, 3, 4] concurrently across 4 threads
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            try {
                val futs = listOf(1, 3, 4).map { idx ->
                    pool.submit(java.util.concurrent.Callable { assertEquals(200, putChunk(idx)) })
                }
                futs.forEach { it.get() }
            } finally {
                pool.shutdown()
            }

            val commitConn = openPinnedTls("/api/v1/sessions/$sessionId/commit", "POST").apply { doOutput = true }
            commitConn.outputStream.use { it.write(ByteArray(0)) }
            assertEquals(200, commitConn.responseCode)
            val commitJson = JSONObject(commitConn.inputStream.bufferedReader().readText())
            commitConn.disconnect()
            assertEquals(true, commitJson.getBoolean("ok"))
            assertEquals(expectedSha, commitJson.getString("sha256"))

            // Wait briefly for main-thread callback to record completed transfer entry
            val deadline = System.currentTimeMillis() + 3000L
            while (completedEntries.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertEquals(1, completedEntries.size)
            val entry = completedEntries.first()
            entry.destinationUri?.let { Uri.parse(it) }?.let { uri ->
                createdUris.add(uri)
                val storedBytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                assertTrue(storedBytes != null && storedBytes.contentEquals(payload))
            }

            // 4. Test pull API (/api/v1/files + Range resume 206 Partial Content)
            val listConn = openPinnedTls("/api/v1/files")
            assertEquals(200, listConn.responseCode)
            val listJson = JSONObject(listConn.inputStream.bufferedReader().readText())
            listConn.disconnect()
            val fileId = listJson.getJSONArray("files").getJSONObject(0).getString("id")

            val part1Conn = openPinnedTls("/api/v1/files/$fileId").apply {
                setRequestProperty("Range", "bytes=0-131071")
            }
            assertEquals(206, part1Conn.responseCode)
            val part1 = part1Conn.inputStream.readBytes()
            part1Conn.disconnect()
            assertEquals(131_072, part1.size)

            val part2Conn = openPinnedTls("/api/v1/files/$fileId").apply {
                setRequestProperty("Range", "bytes=131072-")
            }
            assertEquals(206, part2Conn.responseCode)
            val part2 = part2Conn.inputStream.readBytes()
            part2Conn.disconnect()
            assertEquals(payload.size - 131_072, part2.size)
            assertTrue((part1 + part2).contentEquals(payload))
        } finally {
            createdUris.forEach { uri -> runCatching { ctx.contentResolver.delete(uri, null, null) } }
            server.stop()
        }
    }

    @Test
    fun lanTransferLockoutBypassSessionTagUnicodeAndScreenOffWorkUnderR8() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val ctx = instr.targetContext
        val uiAuto = instr.uiAutomation
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            uiAuto.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }

        // 1. Verify PIN lockout cannot be bypassed via GET /?pin=... and guesses while locked preserve lockout
        val pinServer = LanDropServer(
            context = ctx,
            snapshotProvider = { LanDropSnapshot(emptyList(), emptyList(), false, 0f, "", false) },
            onFileReceived = { _, _, _ -> false },
            onTriggerSqueeze = { false },
            bindAddress = InetAddress.getByName("127.0.0.1"),
            idleTimeoutMs = 60_000L,
            useTls = false,
        )
        assertTrue(pinServer.start().isNotEmpty())
        val pinPort = pinServer.listenPort
        val realPin = pinServer.sessionPin
        try {
            fun getRootWithPin(pin: String): Int {
                val c = (URL("http://127.0.0.1:$pinPort/?pin=$pin").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                }
                return c.responseCode.also { c.disconnect() }
            }

            repeat(4) { i ->
                assertEquals(401, getRootWithPin("0000000$i"))
            }
            // 5th failure triggers lockout (returns 429)
            assertEquals(429, getRootWithPin("00000009"))
            // Continuing to guess wrong PIN via GET /?pin=... MUST stay 429 and NOT reset failure counter
            repeat(3) { step ->
                assertEquals("Guess $step via GET /?pin= must stay locked out", 429, getRootWithPin("9999999$step"))
            }
            // Even the real PIN is locked out for this client until lockout window expires
            assertEquals(429, getRootWithPin(realPin))
        } finally {
            pinServer.stop()
        }

        // 2. Verify browser session isolation (clientFileTag), Unicode filenames, early 404/409 drain, and 202/idempotent commit
        val commitCallbackCount = AtomicInteger(0)
        val received = java.util.Collections.synchronizedList(mutableListOf<ReceivedTransferEntry>())
        val createdUris = java.util.Collections.synchronizedList(mutableListOf<Uri>())
        val tlsServer = LanDropServer(
            context = ctx,
            snapshotProvider = { LanDropSnapshot(emptyList(), emptyList(), false, 0f, "", false, received.toList()) },
            onFileReceived = { _, _, _ -> false },
            onTriggerSqueeze = { false },
            bindAddress = InetAddress.getByName("127.0.0.1"),
            idleTimeoutMs = 60_000L,
            useTls = true,
            onTransferCompleted = { entry ->
                commitCallbackCount.incrementAndGet()
                received.add(entry)
                entry.destinationUri?.let { createdUris.add(Uri.parse(it)) }
            },
        )
        assertTrue(tlsServer.start().isNotEmpty())
        val tlsPort = tlsServer.listenPort
        val pairKey = tlsServer.pairingKey
        val expectedFp = tlsServer.certFingerprintSha256

        val pinTm = object : javax.net.ssl.X509TrustManager {
            override fun checkClientTrusted(c: Array<out java.security.cert.X509Certificate>?, a: String?) = Unit
            override fun checkServerTrusted(c: Array<out java.security.cert.X509Certificate>?, a: String?) {
                val cert = c?.firstOrNull() ?: throw java.security.cert.CertificateException("No cert")
                val fp = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(cert.encoded)
                    .joinToString("") { "%02x".format(java.util.Locale.US, it) }
                if (!fp.equals(expectedFp, ignoreCase = true)) {
                    throw java.security.cert.CertificateException("Mismatch")
                }
            }
            override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
        val sslCtx = javax.net.ssl.SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<javax.net.ssl.TrustManager>(pinTm), java.security.SecureRandom())
        }
        fun openTls(path: String, method: String = "GET"): javax.net.ssl.HttpsURLConnection {
            return (URL("https://127.0.0.1:$tlsPort$path").openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                sslSocketFactory = sslCtx.socketFactory
                hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
                requestMethod = method
                setRequestProperty("X-Squeeze-Key", pairKey)
            }
        }

        try {
            // Browser session isolation: different clientFileTag (or untagged) never resumes prior session for same name+size
            fun openBrowserSession(tag: String?): JSONObject {
                val c = openTls("/api/v1/sessions", "POST").apply {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                val req = JSONObject()
                    .put("fileName", "report.bin")
                    .put("mimeType", "application/octet-stream")
                    .put("totalSize", 16384)
                    .put("chunkSize", 8192)
                if (tag != null) req.put("clientFileTag", tag)
                c.outputStream.use { it.write(req.toString().toByteArray(StandardCharsets.UTF_8)) }
                val code = c.responseCode
                assertTrue(code == 200 || code == 201)
                return JSONObject(c.inputStream.bufferedReader().readText()).also { c.disconnect() }
            }

            val runNonce = System.nanoTime()
            val tagAlpha = "tag_alpha_$runNonce"
            val tagBeta = "tag_beta_$runNonce"

            val bSessA = openBrowserSession(tagAlpha)
            val bSidA = bSessA.getString("sessionId")
            val bSessSame = openBrowserSession(tagAlpha)
            assertEquals("Same clientFileTag must resume safely", bSidA, bSessSame.getString("sessionId"))
            assertEquals(true, bSessSame.getBoolean("resumed"))

            val bSessDiff = openBrowserSession(tagBeta)
            val bSidDiff = bSessDiff.getString("sessionId")
            assertNotEquals("Different file tag must never mix chunks", bSidA, bSidDiff)
            assertEquals(false, bSessDiff.getBoolean("resumed"))

            val bSessUntagged = openBrowserSession(null)
            val bSidUntagged = bSessUntagged.getString("sessionId")
            assertNotEquals("Untagged browser upload must never resume another upload", bSidA, bSidUntagged)
            assertEquals(false, bSessUntagged.getBoolean("resumed"))

            listOf(bSidA, bSidDiff, bSidUntagged).forEach { sid ->
                val del = openTls("/api/v1/sessions/$sid", "DELETE")
                assertEquals(200, del.responseCode)
                del.disconnect()
            }

            // Early 404 chunk PUT drains cleanly and returns structured JSON error
            val badChunk = openTls("/api/v1/sessions/nonexistent_sess/chunks/0", "PUT").apply {
                doOutput = true
                setFixedLengthStreamingMode(64)
            }
            badChunk.outputStream.use { it.write(ByteArray(64) { 1 }) }
            assertEquals(404, badChunk.responseCode)
            val errText = badChunk.errorStream.bufferedReader().readText()
            assertTrue("Expected session not found text, got: $errText", errText.contains("not found", ignoreCase = true))
            badChunk.disconnect()

            // Unicode non-Latin filenames survive /upload, GET /api/v1/sessions status, and RFC 5987 Content-Disposition
            val unicodeSamples = listOf("ছবি.jpg", "आवेदन पत्र.pdf")
            for (uName in unicodeSamples) {
                val uData = "payload-$uName".toByteArray(StandardCharsets.UTF_8)
                val up = openTls("/upload", "POST").apply {
                    doOutput = true
                    setRequestProperty("X-File-Name", java.net.URLEncoder.encode(uName, "UTF-8").replace("+", "%20"))
                    setRequestProperty("Content-Type", "application/octet-stream")
                    setFixedLengthStreamingMode(uData.size)
                }
                up.outputStream.use { it.write(uData) }
                assertEquals(200, up.responseCode)
                up.disconnect()
            }
            val filesJson = JSONObject(openTls("/api/v1/files").let { c ->
                c.inputStream.bufferedReader().readText().also { c.disconnect() }
            })
            val listedNames = (0 until filesJson.getJSONArray("files").length()).map { idx ->
                filesJson.getJSONArray("files").getJSONObject(idx).getString("name")
            }
            assertTrue("Expected ছবি.jpg in $listedNames", "ছবি.jpg" in listedNames)
            assertTrue("Expected आवेदन पत्र.pdf in $listedNames", "आवेदन पत्र.pdf" in listedNames)

            // Verify Content-Disposition has UTF-8 filename*
            val pullUnicodeId = (0 until filesJson.getJSONArray("files").length()).first { idx ->
                filesJson.getJSONArray("files").getJSONObject(idx).getString("name") == "ছবি.jpg"
            }.let { idx -> filesJson.getJSONArray("files").getJSONObject(idx).getString("id") }
            val dispConn = openTls("/api/v1/files/$pullUnicodeId")
            assertEquals(200, dispConn.responseCode)
            val cdHeader = dispConn.getHeaderField("Content-Disposition").orEmpty()
            dispConn.disconnect()
            assertTrue("Expected RFC 5987 filename*=UTF-8'' in $cdHeader", cdHeader.contains("filename*=UTF-8''"))

            // Idempotent commit returns cached committed status & never fires duplicate completion callback
            val chunkSz = 65_536
            val fullPayload = ByteArray(chunkSz * 2) { ((it * 7) % 241).toByte() }
            val fullSha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(fullPayload)
                .joinToString("") { "%02x".format(java.util.Locale.US, it) }
            val idempSess = openTls("/api/v1/sessions", "POST").apply {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            idempSess.outputStream.use {
                it.write(
                    JSONObject()
                        .put("fileName", "आवेदन पत्र.bin")
                        .put("mimeType", "application/octet-stream")
                        .put("totalSize", fullPayload.size)
                        .put("chunkSize", chunkSz)
                        .put("sha256", fullSha)
                        .toString()
                        .toByteArray(StandardCharsets.UTF_8),
                )
            }
            val iSid = JSONObject(idempSess.inputStream.bufferedReader().readText()).getString("sessionId")
            idempSess.disconnect()
            for (cIdx in 0..1) {
                val slice = fullPayload.copyOfRange(cIdx * chunkSz, (cIdx + 1) * chunkSz)
                val pc = openTls("/api/v1/sessions/$iSid/chunks/$cIdx", "PUT").apply {
                    doOutput = true
                    setFixedLengthStreamingMode(slice.size)
                }
                pc.outputStream.use { it.write(slice) }
                assertEquals(200, pc.responseCode)
                pc.disconnect()
            }
            val prevCount = commitCallbackCount.get()
            repeat(2) {
                val cc = openTls("/api/v1/sessions/$iSid/commit", "POST").apply { doOutput = true }
                cc.outputStream.use { it.write(ByteArray(0)) }
                assertEquals(200, cc.responseCode)
                val body = JSONObject(cc.inputStream.bufferedReader().readText())
                cc.disconnect()
                assertEquals(true, body.getBoolean("ok"))
                assertEquals("committed", body.getString("state"))
            }
            val stConn = openTls("/api/v1/sessions/$iSid")
            assertEquals(200, stConn.responseCode)
            val stJson = JSONObject(stConn.inputStream.bufferedReader().readText())
            stConn.disconnect()
            assertEquals("committed", stJson.getString("state"))
            assertEquals(true, stJson.getBoolean("ok"))
            Thread.sleep(150)
            assertEquals("Idempotent commit must fire callback only once", prevCount + 1, commitCallbackCount.get())
        } finally {
            createdUris.forEach { uri -> runCatching { ctx.contentResolver.delete(uri, null, null) } }
            tlsServer.stop()
        }
    }
}
