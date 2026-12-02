package dev.squeeze.app

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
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
        composeRule.onNodeWithText("Compress").assertIsDisplayed()
        composeRule.onNodeWithText("Records").assertIsDisplayed()
        composeRule.onNodeWithText("Photos").assertIsDisplayed()
        composeRule.onNodeWithText("PDFs").assertIsDisplayed()
        composeRule.onNodeWithText("Scan Pages").assertIsDisplayed()
        composeRule.onNodeWithText("LAN Drop").assertIsDisplayed()

        // Tap clearly labeled LAN Drop tile -> verify TLS/Browser/Destination controls -> Keep Running -> Stop
        composeRule.onNodeWithText("LAN Drop").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Keep Running").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("CLI & QR (TLS)").assertIsDisplayed()
        composeRule.onNodeWithText("Browser (HTTP)").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Require 8-digit PIN").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("CLI & QR (TLS)").performClick()
        composeRule.onNodeWithText("Keep Running").performClick()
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
        // Compact 2x2 quick-add grid still keeps LAN Drop clearly visible
        composeRule.onNodeWithText("LAN Drop").assertIsDisplayed()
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
}
