package dev.squeeze.app

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class SqueezeUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun resetState() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                composeRule.activity.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }
        composeRule.runOnUiThread {
            composeRule.activity.viewModel.updateScanFilter(ScanFilter.NONE)
            composeRule.activity.viewModel.updatePrefs { SavedPreferences() }
            composeRule.activity.viewModel.clearAllCache()
            composeRule.activity.viewModel.clearHistory()
        }
        composeRule.waitForIdle()
    }

    @After
    fun cleanUpState() {
        composeRule.runOnUiThread {
            composeRule.activity.viewModel.updateScanFilter(ScanFilter.NONE)
            composeRule.activity.viewModel.updatePrefs { SavedPreferences() }
            composeRule.activity.viewModel.clearAllCache()
            composeRule.activity.viewModel.clearHistory()
        }
    }

    @Test
    fun organizedWorkspaceLanDropSheetsAndSourceGroupedRecordsWork() {
        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithText("Squeeze").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Squeeze").assertIsDisplayed()
        composeRule.onNodeWithText("Transfer").assertIsDisplayed()
        composeRule.onNodeWithText("Compress").assertIsDisplayed()
        composeRule.onNodeWithText("Records").assertIsDisplayed()
        composeRule.onNodeWithText("Photos").assertIsDisplayed()
        composeRule.onNodeWithText("PDFs").assertIsDisplayed()
        composeRule.onNodeWithText("Scan Pages").assertIsDisplayed()

        // Tap dedicated Transfer button on top -> verify simplified dialog, Hotspot/USB expander, Browser/PIN -> Keep Running -> cross-tab banner -> Stop
        composeRule.onNodeWithText("Transfer").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Keep Running").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("File Transfer").assertIsDisplayed()
        composeRule.onNodeWithText("CLI & QR (TLS)").assertIsDisplayed()
        composeRule.onNodeWithText("Hotspot, USB & Network Details").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Direct Hotspot").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Browser (HTTP)").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Require 8-digit PIN").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("CLI & QR (TLS)").performClick()
        composeRule.onNodeWithText("Keep Running").performClick()
        // Live Transfer banner remains visible across tabs
        composeRule.onNodeWithText("Tools").performClick()
        composeRule.onNodeWithText("Stop").assertIsDisplayed()
        composeRule.onNodeWithText("Compress").performClick()
        composeRule.onNodeWithText("Stop").assertIsDisplayed()
        composeRule.onNodeWithText("Stop").performClick()

        // Open Workflows sheet and verify grouped categories
        composeRule.onNodeWithText("Workflows").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Documents & PDFs").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Photos & Sharing").assertIsDisplayed()
        composeRule.onNodeWithText("Govt < 2 MB").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Save current").fetchSemanticsNodes().isEmpty()
        }

        // Open Customize sheet and verify separated sections
        composeRule.onNodeWithText("Customize").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Customize Output").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("This Batch Export").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Done").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Customize Output").fetchSemanticsNodes().isEmpty()
        }

        // Switch to Records (empty) -> Preferences -> jump back into Records
        composeRule.onNodeWithText("Records").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("No processed documents yet").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Preferences").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Preferences").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Processed records").assertIsDisplayed()
        composeRule.onNodeWithText("Open Records").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Processed Records").fetchSemanticsNodes().isNotEmpty()
        }

        // Process a simulated camera scan document and verify source-grouped Record entry
        composeRule.onNodeWithText("Compress").performClick()
        val scanFile = File(composeRule.activity.cacheDir, "ui_scan_receipt.jpg")
        val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 42f
            }
            canvas.drawText("SCAN RECEIPT 2026", 40f, 180f, paint)
            FileOutputStream(scanFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
        } finally {
            bmp.recycle()
        }
        composeRule.runOnUiThread {
            composeRule.activity.viewModel.addCameraCapture(scanFile)
        }
        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.onAllNodesWithText("Squeeze 1 file", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        // Compact 3-action intake bar stays clean while Transfer remains accessible in top bar
        composeRule.onNodeWithText("Photos").assertIsDisplayed()
        composeRule.onNodeWithText("PDFs").assertIsDisplayed()
        composeRule.onNodeWithText("Scan").assertIsDisplayed()
        composeRule.onNodeWithText("Transfer").assertIsDisplayed()
        composeRule.onNodeWithText("Squeeze 1 file", substring = true).performClick()

        composeRule.waitUntil(timeoutMillis = 30_000L) {
            composeRule.activity.viewModel.processedDocs.isNotEmpty() &&
                !composeRule.activity.viewModel.isProcessing
        }

        composeRule.onNodeWithText("Records (1)").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("From Camera Scan").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("From Camera Scan").assertIsDisplayed()
        composeRule.onNodeWithText("Camera Scan").assertIsDisplayed()
        composeRule.onNodeWithText("ui_scan_receipt.pdf").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ui_scan_receipt.jpg").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun pdfToolboxTabShowsAllToolsAndOpensWorkspace() {
        composeRule.onNodeWithText("Tools").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Organize Pages").fetchSemanticsNodes().isNotEmpty()
        }
        listOf(
            "Organize Pages",
            "Merge PDFs",
            "Split PDF",
            "Page Numbers",
            "Signature Stamp",
            "Watermark",
            "PDF to Images",
            "Password Protect",
            "Unlock PDF",
        ).forEach { title ->
            composeRule.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        }

        composeRule.onNodeWithText("Signature Stamp").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Add PDF").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Source PDF").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("All tools").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("PDF Toolbox").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Compress").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Scan Pages").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun screenOffTransferKeepsForegroundServiceWakeLockAndCompletesUpload() {
        val uiAuto = InstrumentationRegistry.getInstrumentation().uiAutomation
        composeRule.runOnUiThread {
            composeRule.activity.viewModel.updatePrefs { cur ->
                cur.copy(lanUseTls = true, transferDestination = TransferDestination.COMPRESS_QUEUE)
            }
            composeRule.activity.viewModel.startLanDropIfNeeded()
        }
        composeRule.waitUntil(timeoutMillis = 8_000L) {
            composeRule.activity.viewModel.lanDropUrl != null
        }
        val qrUrl = composeRule.activity.viewModel.lanDropQrUrl ?: error("Missing QR URL")
        val parsedUri = Uri.parse(qrUrl.replaceFirst("sqz://", "https://"))
        val host = parsedUri.host ?: "127.0.0.1"
        val port = parsedUri.port
        val key = parsedUri.getQueryParameter("key").orEmpty()
        val expectedFp = parsedUri.getQueryParameter("fp").orEmpty()
        org.junit.Assert.assertTrue(port > 0 && key.isNotEmpty() && expectedFp.length == 64)

        try {
            // Wait briefly for ForegroundService onStartCommand to acquire PARTIAL_WAKE_LOCK & WifiLock
            Thread.sleep(500)
            val powerDump = ParcelFileDescriptor.AutoCloseInputStream(
                uiAuto.executeShellCommand("dumpsys power"),
            ).use { it.readBytes().decodeToString() }
            org.junit.Assert.assertTrue(
                "Expected squeeze:LanTransferWakeLock held while Transfer service active",
                powerDump.contains("squeeze:LanTransferWakeLock"),
            )

            // Turn screen OFF (KEYCODE_POWER = 26 -> triggers Activity ON_STOP and Asleep/Dozing)
            uiAuto.executeShellCommand("input keyevent 26").close()
            Thread.sleep(900)

            // Server stays alive through ON_STOP and accepts TLS upload cleanly while screen is OFF
            org.junit.Assert.assertTrue(
                "Transfer server must stay live after screen off",
                composeRule.activity.viewModel.lanDropUrl != null,
            )
            val pinTm = object : javax.net.ssl.X509TrustManager {
                override fun checkClientTrusted(c: Array<out java.security.cert.X509Certificate>?, a: String?) = Unit
                override fun checkServerTrusted(c: Array<out java.security.cert.X509Certificate>?, a: String?) {
                    val cert = c?.firstOrNull() ?: throw java.security.cert.CertificateException("No cert")
                    val fp = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(cert.encoded)
                        .joinToString("") { "%02x".format(java.util.Locale.US, it) }
                    if (!fp.equals(expectedFp, ignoreCase = true)) {
                        throw java.security.cert.CertificateException("Fingerprint mismatch")
                    }
                }
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
            }
            val sslCtx = javax.net.ssl.SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<javax.net.ssl.TrustManager>(pinTm), java.security.SecureRandom())
            }
            val pngBaos = java.io.ByteArrayOutputStream()
            val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            try {
                bmp.eraseColor(Color.WHITE)
                bmp.compress(Bitmap.CompressFormat.PNG, 100, pngBaos)
            } finally {
                bmp.recycle()
            }
            val payload = pngBaos.toByteArray()
            val conn = (java.net.URL("https://$host:$port/upload").openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                sslSocketFactory = sslCtx.socketFactory
                hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("X-Squeeze-Key", key)
                setRequestProperty("X-File-Name", "screen_off_test.png")
                setRequestProperty("Content-Type", "image/png")
                setFixedLengthStreamingMode(payload.size)
            }
            conn.outputStream.use { it.write(payload) }
            org.junit.Assert.assertEquals(200, conn.responseCode)
            conn.disconnect()
        } finally {
            uiAuto.executeShellCommand("input keyevent 224").close()
            uiAuto.executeShellCommand("wm dismiss-keyguard").close()
            Thread.sleep(300)
            composeRule.runOnUiThread {
                composeRule.activity.viewModel.stopLanDrop()
                composeRule.activity.viewModel.clearInputs()
            }
        }
    }
}
