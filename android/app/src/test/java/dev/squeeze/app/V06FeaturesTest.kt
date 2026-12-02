package dev.squeeze.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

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
        assertEquals("report_2026.pdf", LanDropServer.sanitizeUploadName("..\\dir\\report\t2026.pdf"))
        assertTrue(LanDropServer.sanitizeUploadName("...").startsWith("file_"))

        val generatedPin = LanDropServer.generateSessionPin()
        assertEquals(8, generatedPin.length)
        assertTrue(generatedPin.all { it.isDigit() })

        val cookieHeader = LanDropServer.buildSessionCookieHeader(generatedPin)
        assertTrue(cookieHeader.contains("squeeze_pin=$generatedPin"))
        assertTrue(cookieHeader.contains("HttpOnly"))
        assertTrue(cookieHeader.contains("SameSite=Strict"))

        val pin = "48291034"
        assertTrue(!LanDropServer.isAuthorizedRequest(true, pin, null, null, null))
        assertTrue(!LanDropServer.isAuthorizedRequest(true, pin, "pin=00000000", null, null))
        assertTrue(LanDropServer.isAuthorizedRequest(true, pin, "pin=48291034", null, null))
        assertTrue(LanDropServer.isAuthorizedRequest(true, pin, null, "48291034", null))
        assertTrue(LanDropServer.isAuthorizedRequest(true, pin, null, null, "other=1; squeeze_pin=48291034"))
        assertTrue(LanDropServer.isAuthorizedRequest(false, pin, null, null, null))

        val limiter = PinRateLimiter(maxFailures = 5, lockoutDurationMs = 60_000L)
        repeat(4) {
            assertEquals(0L, limiter.recordFailure("192.168.1.50", nowMs = 1_000L + it))
            assertEquals(0L, limiter.remainingLockoutMs("192.168.1.50", nowMs = 1_000L + it))
        }
        val lockedMs = limiter.recordFailure("192.168.1.50", nowMs = 2_000L)
        assertTrue(lockedMs >= 60_000L)
        assertTrue(limiter.remainingLockoutMs("192.168.1.50", nowMs = 30_000L) > 0L)
        assertEquals(0L, limiter.remainingLockoutMs("192.168.1.50", nowMs = 63_000L))
        limiter.recordSuccess("192.168.1.50")
    }

    @Test
    fun stagingSanitizesTraversalPathsAndSummaryCarriesWarnings() {
        assertEquals("x.jpg", InputStaging.sanitizeFileName("../../files/x.jpg"))
        val cleaned = InputStaging.sanitizeFileName("a/b\\c\n\t.pdf")
        assertTrue(!cleaned.contains('/'))
        assertTrue(!cleaned.contains('\\'))
        assertTrue(!cleaned.contains('\n'))

        val dir = Files.createTempDirectory("squeeze_path_test").toFile()
        try {
            val out = SqueezeEngine.uniqueFile(dir, "../../files/x.jpg")
            assertEquals(dir.canonicalFile, out.parentFile?.canonicalFile)
            assertEquals("x.jpg", out.name)
            assertTrue(out.canonicalPath.startsWith(dir.canonicalPath + File.separator))
        } finally {
            dir.deleteRecursively()
        }

        val summary = BatchSummary(
            items = emptyList(),
            errors = emptyList(),
            totalInputBytes = 100L,
            totalOutputBytes = 100L,
            warnings = listOf("OCR skipped on page 2"),
        )
        assertEquals(listOf("OCR skipped on page 2"), summary.warnings)
    }

    @Test
    fun pdfGeometryHelperComputesRotatedCoordinatesAndFormatting() {
        assertEquals(0, PdfGeometryHelper.normalizeRotation(360))
        assertEquals(270, PdfGeometryHelper.normalizeRotation(-90))
        assertEquals(595f to 842f, PdfGeometryHelper.visualDimensions(595f, 842f, 0))
        assertEquals(842f to 595f, PdfGeometryHelper.visualDimensions(595f, 842f, 90))
        assertEquals(842f to 595f, PdfGeometryHelper.visualDimensions(595f, 842f, 270))

        val numCfg = PageNumberConfig(
            position = PageNumberPosition.TOP_RIGHT,
            format = PageNumberFormat.PAGE_OF_TOTAL,
            startNumber = 5,
            fontSizePt = 12f,
            marginPt = 20f,
        )
        assertEquals("Page 5 of 9", PdfGeometryHelper.formatPageNumber(0, 5, numCfg))
        assertEquals("Page 9 of 9", PdfGeometryHelper.formatPageNumber(4, 5, numCfg))
        val (nx, ny) = PdfGeometryHelper.computePageNumberVisualPosition(600f, 800f, 80f, numCfg)
        assertEquals(500f, nx, 0.01f)
        assertTrue(ny > 760f)

        val sigBox = PdfGeometryHelper.computeSignatureVisualRect(
            visW = 600f,
            visH = 800f,
            imgWidthPx = 400,
            imgHeightPx = 100,
            normCenterX = 0.5f,
            normCenterYFromTop = 0.8f,
            normWidth = 0.5f,
        )
        assertEquals(300f, sigBox.widthPt, 0.01f)
        assertEquals(75f, sigBox.heightPt, 0.01f)
        assertEquals(150f, sigBox.vx, 0.01f)
        assertEquals(122.5f, sigBox.vy, 0.01f)

        // Tall signature clamps height <= 65% of visual page height and scales width proportionally
        val tallBox = PdfGeometryHelper.computeSignatureVisualRect(
            visW = 600f,
            visH = 200f,
            imgWidthPx = 100,
            imgHeightPx = 400,
            normCenterX = 0.5f,
            normCenterYFromTop = 0.5f,
            normWidth = 0.5f,
        )
        assertEquals(130f, tallBox.heightPt, 0.01f)
        assertEquals(32.5f, tallBox.widthPt, 0.01f)

        // 90 deg CW: visual BL (0,0) -> raw BR (boxMaxX, boxMinY); +vx -> +rawY; +vy -> -rawX
        val m90 = PdfGeometryHelper.buildVisualImageTransformParams(
            boxMinX = 0f,
            boxMinY = 0f,
            boxMaxX = 595f,
            boxMaxY = 842f,
            rotationDeg = 90,
            vx = 40f,
            vy = 30f,
            wPt = 120f,
            hPt = 50f,
        )
        assertEquals(0f, m90[0], 0.01f)
        assertEquals(120f, m90[1], 0.01f)
        assertEquals(-50f, m90[2], 0.01f)
        assertEquals(0f, m90[3], 0.01f)
        assertEquals(565f, m90[4], 0.01f)
        assertEquals(40f, m90[5], 0.01f)

        val (tx270, ty270, rad270) = PdfGeometryHelper.buildVisualTextOriginAndAngle(
            boxMinX = 0f,
            boxMinY = 0f,
            boxMaxX = 595f,
            boxMaxY = 842f,
            rotationDeg = 270,
            vx = 25f,
            vy = 40f,
        )
        assertEquals(40f, tx270, 0.01f)
        assertEquals(817f, ty270, 0.01f)
        assertEquals(Math.toRadians(270.0), rad270, 0.0001)
    }

    @Test
    fun tlsCertManagerAndTransferStorageHelpersWorkCleanly() {
        val mat = LanTlsCertManager.createSelfSignedMaterial(
            sanIpAddresses = listOf("192.168.43.1", "127.0.0.1"),
            sanDnsNames = listOf("squeeze.local"),
        )
        assertEquals(64, mat.fingerprintSha256Hex.length)
        assertTrue(mat.fingerprintSha256Hex.matches(Regex("[0-9a-f]{64}")))
        assertEquals("CN=Squeeze LAN Transfer", mat.certificate.subjectX500Principal.name)

        val sanList = mat.certificate.subjectAlternativeNames?.map { it[1].toString() }.orEmpty()
        assertTrue("Expected squeeze.local SAN in $sanList", "squeeze.local" in sanList)
        assertTrue("Expected 192.168.43.1 SAN in $sanList", "192.168.43.1" in sanList)

        val digestHex = java.security.MessageDigest.getInstance("SHA-256")
            .digest(mat.certificate.encoded)
            .joinToString("") { "%02x".format(java.util.Locale.US, it) }
        assertEquals(mat.fingerprintSha256Hex, digestHex)

        // Verify KeyUsage bit 0 (digitalSignature) is actually set so BoringSSL/Conscrypt/JDK TLS accepts it
        assertTrue("digitalSignature KeyUsage must be true", mat.certificate.keyUsage?.getOrNull(0) == true)

        // Perform a genuine SSLServerSocket <-> SSLSocket handshake with the generated cert
        val srvSock = mat.sslContext.serverSocketFactory.createServerSocket(
            0,
            4,
            java.net.InetAddress.getByName("127.0.0.1"),
        )
        try {
            val tm = object : javax.net.ssl.X509TrustManager {
                override fun checkClientTrusted(c: Array<out java.security.cert.X509Certificate>?, a: String?) = Unit
                override fun checkServerTrusted(c: Array<out java.security.cert.X509Certificate>?, a: String?) = Unit
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
            }
            val clientCtx = javax.net.ssl.SSLContext.getInstance("TLS").apply {
                init(null, arrayOf<javax.net.ssl.TrustManager>(tm), java.security.SecureRandom())
            }
            val acceptThread = Thread {
                srvSock.accept().use { s ->
                    val ins = s.getInputStream()
                    val b = ins.read()
                    s.getOutputStream().write(if (b >= 0) b else 42)
                    s.getOutputStream().flush()
                }
            }.apply { start() }

            (clientCtx.socketFactory.createSocket("127.0.0.1", srvSock.localPort) as javax.net.ssl.SSLSocket).use { cli ->
                cli.startHandshake()
                val peerCert = cli.session.peerCertificates.first() as java.security.cert.X509Certificate
                val peerFp = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(peerCert.encoded)
                    .joinToString("") { "%02x".format(java.util.Locale.US, it) }
                assertEquals(mat.fingerprintSha256Hex, peerFp)
                cli.getOutputStream().write(77)
                cli.getOutputStream().flush()
                assertEquals(77, cli.getInputStream().read())
            }
            acceptThread.join(3000)
        } finally {
            srvSock.close()
        }

        // Check pairing key + key auth helper
        val key = LanDropServer.generatePairingKey()
        assertEquals(43, key.length)
        assertTrue(
            LanDropServer.isAuthorizedRequest(
                pinEnabled = true,
                expectedPin = "12345678",
                queryString = "key=$key",
                headerPin = null,
                cookieHeader = null,
                expectedKey = key,
            ),
        )
        assertTrue(
            !LanDropServer.isAuthorizedRequest(
                pinEnabled = true,
                expectedPin = "12345678",
                queryString = "key=wrong_key",
                headerPin = null,
                cookieHeader = null,
                expectedKey = key,
            ),
        )

        // Relative path sanitization rejects traversal
        assertEquals("", TransferStorage.sanitizeRelativePath("../../etc/passwd"))
        assertEquals("Photos/Day1", TransferStorage.sanitizeRelativePath("Photos\\Day1/img.jpg"))
        assertEquals("", TransferStorage.sanitizeRelativePath("C:/Users/secret.pdf"))

        // Network interface classification & cellular exclusion
        assertEquals(NetworkLinkKind.USB_TETHER, TransferStorage.classifyInterface("rndis0"))
        assertEquals(NetworkLinkKind.HOTSPOT, TransferStorage.classifyInterface("swlan0"))
        assertEquals(NetworkLinkKind.HOTSPOT, TransferStorage.classifyInterface("ap0"))
        assertEquals(NetworkLinkKind.WIFI, TransferStorage.classifyInterface("wlan0"))
        assertTrue(TransferStorage.isDisallowedInterface("rmnet_data0"))
        assertTrue(TransferStorage.isDisallowedInterface("tun0"))
    }

    @Test
    fun pinRateLimiterPreservesLockoutWhenGuessesContinueWhileLocked() {
        val limiter = PinRateLimiter(maxFailures = 5, lockoutDurationMs = 60_000L)
        val ip = "192.168.1.42"
        val t0 = 1_000_000L

        // First 4 wrong attempts stay unlocked
        repeat(4) { i ->
            assertEquals(0L, limiter.recordFailure(ip, nowMs = t0 + i * 100L))
            assertEquals(0L, limiter.remainingLockoutMs(ip, nowMs = t0 + i * 100L))
        }

        // 5th wrong attempt triggers 60s lockout
        val lockMs = limiter.recordFailure(ip, nowMs = t0 + 500L)
        assertEquals(60_000L, lockMs)
        assertTrue(limiter.remainingLockoutMs(ip, nowMs = t0 + 600L) > 59_000L)

        // Wrong guess while ALREADY locked MUST preserve lockout and NOT reset failure count
        val whileLockedRem = limiter.recordFailure(ip, nowMs = t0 + 5_000L)
        assertEquals(55_500L, whileLockedRem)
        assertEquals(55_400L, limiter.remainingLockoutMs(ip, nowMs = t0 + 5_100L))

        // 10 more rapid guesses while locked still stay locked until t0 + 60_500L
        repeat(10) { step ->
            val rem = limiter.recordFailure(ip, nowMs = t0 + 10_000L + step)
            assertTrue("Guess $step while locked must stay locked ($rem ms)", rem > 40_000L)
        }
        assertTrue(limiter.remainingLockoutMs(ip, nowMs = t0 + 60_400L) > 0L)

        // Once lockout expires, a single wrong attempt starts a fresh cycle cleanly
        assertEquals(0L, limiter.remainingLockoutMs(ip, nowMs = t0 + 61_000L))
        assertEquals(0L, limiter.recordFailure(ip, nowMs = t0 + 61_001L))
    }

    @Test
    fun sanitizeFileNamePreservesUnicodeLettersAndStripsUnsafeCharacters() {
        assertEquals("ছবি.jpg", InputStaging.sanitizeFileName("ছবি.jpg"))
        assertEquals("आवेदन पत्र.pdf", InputStaging.sanitizeFileName("आवेदन पत्र.pdf"))
        assertEquals("résumé_2026.pdf", InputStaging.sanitizeFileName("résumé_2026.pdf"))
        assertEquals("日本語ファイル.png", InputStaging.sanitizeFileName("日本語ファイル.png"))
        assertEquals("photo.jpg", InputStaging.sanitizeFileName("../../files/photo.jpg"))
        assertEquals("ছবি_2026_.jpg", InputStaging.sanitizeFileName("../dir/ছবি:2026?.jpg\u0000"))
    }
}
