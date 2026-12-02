package dev.squeeze.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V06FeaturesTest {
    @Test
    fun ocrHelpersSanitizeTextAndSuggestDocumentTitle() {
        val raw = " \u201CHello \u2014 World\u2019s (100%)\u201D "
        assertEquals("\"Hello - World's (100%)\"", OcrProcessor.sanitizePdfLatinText(raw))
        assertEquals("\\(Test\\\\Line\\)", OcrProcessor.escapePdfLiteralString("(Test\\Line)"))

        val ocrSample = """
            23
            ACME CORP
            Tax Invoice #2026-884
            Total: USD 42.00
        """.trimIndent()
        assertEquals("Tax_Invoice_2026_884", OcrProcessor.suggestDocumentTitle(ocrSample))
    }

    @Test
    fun redactionPixelsBlackOutExactBoundsOnly() {
        val w = 40
        val h = 40
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val pixels = IntArray(w * h) { white }

        RedactionUtils.applyRedactionsToPixels(
            argb = pixels,
            width = w,
            height = h,
            redactions = listOf(CropRect(0.25f, 0.25f, 0.50f, 0.50f)),
        )

        assertEquals(black, pixels[12 * w + 12])
        assertEquals(black, pixels[19 * w + 19])
        assertEquals(white, pixels[2 * w + 2])
        assertEquals(white, pixels[35 * w + 35])
    }

    @Test
    fun pdfChunkPlannerPacksPagesUnderCap() {
        val chunks = PdfChunkPlanner.planChunks(
            pageByteEstimates = listOf(600_000L, 700_000L, 900_000L, 500_000L),
            maxBytes = 1_500_000L,
            containerOverheadBytes = 12_000L,
        )
        assertEquals(listOf(listOf(0, 1), listOf(2, 3)), chunks)

        val oversized = PdfChunkPlanner.planChunks(
            pageByteEstimates = listOf(2_200_000L, 300_000L),
            maxBytes = 1_500_000L,
            containerOverheadBytes = 12_000L,
        )
        assertEquals(listOf(listOf(0), listOf(1)), oversized)
    }

    @Test
    fun profileAndHistoryCodecsRoundTripCleanly() {
        val profiles = listOf(
            WorkflowProfile(
                id = "custom_1",
                name = "Visa | Docs < 2MB",
                target = OutputTarget.PDF,
                quality = 72,
                maxDim = 1600,
                targetMaxBytes = 2_000_000L,
                flattenPdf = true,
                pdfSplitMode = PdfSplitMode.UNDER_CAP,
                scanFilter = ScanFilter.BW_SCAN,
                searchablePdf = true,
                watermarkText = "FOR KYC | ONLY",
            ),
        )
        val decodedProfiles = ProfileCodec.decode(ProfileCodec.encode(profiles))
        assertEquals(profiles, decodedProfiles)

        val records = listOf(
            HistoryRecord(
                id = "run_42",
                timestampMs = 1_764_000_000_000L,
                inputCount = 3,
                outputCount = 1,
                inputBytes = 4_200_000L,
                outputBytes = 840_000L,
                label = "passport_bundle.pdf",
                outputPaths = listOf("/cache/outputs/a.pdf", "/cache/outputs/b.pdf"),
            ),
        )
        val decodedHistory = HistoryCodec.decodeRecords(HistoryCodec.encodeRecords(records))
        assertEquals(records, decodedHistory)
        assertTrue(decodedHistory.first().savedBytes == 3_360_000L)
    }

    @Test
    fun processedDocCodecAndOriginResolverTrackSourceLineage() {
        val docs = listOf(
            ProcessedDocRecord(
                id = "doc_1",
                timestampMs = 1_764_100_000_000L,
                outputName = "KYC | Passport.pdf",
                archivedPath = "/data/user/0/dev.squeeze.app/files/processed_docs/doc_1.pdf",
                mimeType = "application/pdf",
                inputBytes = 3_200_000L,
                outputBytes = 640_000L,
                origin = InputOrigin.SCANNER,
                originDetail = "Camera Scan",
                sourceNames = listOf("scan_01.jpg", "scan_02;front.jpg"),
                note = "OCR, q=72",
                savedToDownloads = true,
            ),
            ProcessedDocRecord(
                id = "doc_2",
                timestampMs = 1_764_100_050_000L,
                outputName = "receipt.webp",
                archivedPath = "/data/user/0/dev.squeeze.app/files/processed_docs/doc_2.webp",
                mimeType = "image/webp",
                inputBytes = 1_800_000L,
                outputBytes = 220_000L,
                origin = InputOrigin.LAN_DROP,
                originDetail = "PC Browser",
                sourceNames = listOf("receipt_raw.png"),
                note = "WebP q=75",
                savedToDownloads = false,
            ),
        )
        val decodedDocs = ProcessedDocCodec.decodeRecords(ProcessedDocCodec.encodeRecords(docs))
        assertEquals(docs, decodedDocs)
        assertEquals(80, decodedDocs.first().savedPct)
        assertEquals("scan_01.jpg + 1 more", decodedDocs.first().sourceSummary())

        val single = InputOriginResolver.resolveOriginAndDetail(
            listOf(InputOrigin.SCANNER to "Camera Scan", InputOrigin.SCANNER to "Camera Scan"),
        )
        assertEquals(InputOrigin.SCANNER to "Camera Scan", single)

        val mixed = InputOriginResolver.resolveOriginAndDetail(
            listOf(InputOrigin.SCANNER to "Camera Scan", InputOrigin.PDF_FILES to "Local PDFs"),
        )
        assertEquals(InputOrigin.MIXED to "Scanned + PDF Files", mixed)

        val failedSummary = BatchSummary(
            items = emptyList(),
            errors = listOf("PDF merge failed"),
            totalInputBytes = 1_240_000L,
            totalOutputBytes = 0L,
        )
        assertEquals(0L, failedSummary.savedBytes)
        assertEquals(0.0, failedSummary.savedPct, 0.0001)
    }

    @Test
    fun smartOcrFallbackAndPartNamingHandleEdgeCases() {
        assertTrue(PdfBoxOptimizer.needsOcrFallback("   \n  "))
        assertTrue(PdfBoxOptimizer.needsOcrFallback("Page 1"))
        assertTrue(!PdfBoxOptimizer.needsOcrFallback("Monthly Statement Total Amount Due"))

        assertEquals("report.pdf", PdfChunkPlanner.formatPartFileName("report", 1, 1))
        assertEquals("report_part02.pdf", PdfChunkPlanner.formatPartFileName("report", 2, 3))
    }

    @Test
    fun lanServerSanitizesUploadNamesAndEnforcesPinAuth() {
        assertEquals("invoice_2026.pdf", LanDropServer.sanitizeUploadName("../../dir/invoice?2026.pdf"))
        assertTrue(LanDropServer.sanitizeUploadName("...").startsWith("file_"))

        val pin = "4829"
        assertTrue(!LanDropServer.isAuthorizedRequest(true, pin, null, null, null))
        assertTrue(!LanDropServer.isAuthorizedRequest(true, pin, "pin=0000", null, null))
        assertTrue(LanDropServer.isAuthorizedRequest(true, pin, "pin=4829", null, null))
        assertTrue(LanDropServer.isAuthorizedRequest(true, pin, null, "4829", null))
        assertTrue(LanDropServer.isAuthorizedRequest(true, pin, null, null, "other=1; squeeze_pin=4829"))
        assertTrue(LanDropServer.isAuthorizedRequest(false, pin, null, null, null))
    }
}
