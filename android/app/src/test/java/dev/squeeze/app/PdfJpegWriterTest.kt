package dev.squeeze.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class PdfJpegWriterTest {
    @Test
    fun writeEmbedsJpegDirectlyWithValidPdfStructure() {
        val fakeJpeg = ByteArray(128) { it.toByte() }
        val pdfBytes = PdfJpegWriter.write(
            listOf(
                PdfJpegPage(jpegBytes = fakeJpeg, pixelWidth = 1000, pixelHeight = 1400),
                PdfJpegPage(jpegBytes = fakeJpeg, pixelWidth = 1400, pixelHeight = 1000),
            ),
        )
        val text = String(pdfBytes, StandardCharsets.US_ASCII)
        assertTrue(text.startsWith("%PDF-1.4"))
        assertTrue(text.contains("/Count 2"))
        assertTrue(text.contains("/Filter /DCTDecode"))
        assertTrue(text.contains("%%EOF"))
        // Should add minimal overhead (< 2 KB) beyond the two 128-byte payloads
        assertTrue(pdfBytes.size < 2048)
    }

    @Test
    fun writeEmbedsInvisibleOcrWordsAndDiagonalWatermark() {
        val fakeJpeg = ByteArray(64) { it.toByte() }
        val pdfBytes = PdfJpegWriter.write(
            pages = listOf(
                PdfJpegPage(
                    jpegBytes = fakeJpeg,
                    pixelWidth = 1000,
                    pixelHeight = 1400,
                    ocrWords = listOf(
                        OcrWordBox("Invoice", 0.1f, 0.1f, 0.3f, 0.15f),
                        OcrWordBox("(Total)", 0.4f, 0.1f, 0.6f, 0.15f),
                    ),
                ),
            ),
            watermarkText = "FOR KYC — ONLY",
        )
        val text = String(pdfBytes, StandardCharsets.US_ASCII)
        assertTrue(text.contains("/BaseFont /Helvetica"))
        assertTrue(text.contains("/ExtGState"))
        assertTrue(text.contains("3 Tr"))
        assertTrue(text.contains("(Invoice) Tj"))
        assertTrue(text.contains("(\\(Total\\)) Tj"))
        assertTrue(text.contains("/GS1 gs"))
        assertTrue(text.contains("(FOR KYC - ONLY) Tj"))
        assertTrue(text.contains("%%EOF"))
    }
}
