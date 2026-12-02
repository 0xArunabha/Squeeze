package dev.squeeze.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScannerAndPageRangeTest {
    @Test
    fun formatIndicesCollapsesContiguousRunsAndPreservesCustomOrder() {
        assertEquals("", PageRangeParser.formatIndices(listOf(0, 1, 2, 3, 4), 5))
        assertEquals("1-3, 5", PageRangeParser.formatIndices(listOf(0, 1, 2, 4), 5))
        assertEquals("3, 1, 5", PageRangeParser.formatIndices(listOf(2, 0, 4), 5))
    }

    @Test
    fun documentQuadValidatesGeometryAndDimensions() {
        val full = DocumentQuad()
        assertTrue(full.isFullFrame())
        assertTrue(full.isConvex())
        assertEquals(1.0f, full.areaFraction(), 0.01f)
        assertEquals(1000 to 800, full.computeTargetDimensions(1000, 800))

        val rectQuad = DocumentQuad.fromRect(CropRect(0.1f, 0.2f, 0.9f, 0.8f))
        assertTrue(rectQuad.isAxisAligned())
        assertTrue(rectQuad.isConvex())
        assertEquals(800 to 600, rectQuad.computeTargetDimensions(1000, 1000))
    }

    @Test
    fun detectDocumentQuadFindsBrightPageOnDarkDesk() {
        val w = 120
        val h = 160
        val darkDesk = (0xFF shl 24) or (30 shl 16) or (30 shl 8) or 30
        val brightPage = (0xFF shl 24) or (240 shl 16) or (240 shl 8) or 235
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 18..102 && y in 24..136) brightPage else darkDesk
        }

        val res = DocumentScanner.detectDocumentWithConfidencePixels(pixels, w, h)
        assertTrue(res.detected)
        assertTrue("Expected confidence >= 0.45, got ${res.confidence}", res.confidence >= 0.45f)
        val quad = res.quad
        assertTrue(quad.isConvex())
        assertTrue("Expected area around 0.49, got ${quad.areaFraction()}", quad.areaFraction() in 0.35f..0.70f)
        assertTrue(quad.tl.x in 0.08f..0.24f)
        assertTrue(quad.br.x in 0.76f..0.92f)

        // Flat / uniform wall must NEVER trigger auto-snap detection
        val blankWall = IntArray(w * h) { (0xFF shl 24) or (115 shl 16) or (115 shl 8) or 115 }
        val blankRes = DocumentScanner.detectDocumentWithConfidencePixels(blankWall, w, h)
        assertTrue("Expected detected == false on flat surface", !blankRes.detected)
        assertEquals(0f, blankRes.confidence, 0.001f)
    }

    @Test
    fun applyScanFilterProducesCleanGrayscaleAndBwOutputs() {
        val w = 48
        val h = 48
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            // Dark text line across shadowed gray paper
            if (y in 20..24 && x in 10..38) {
                (0xFF shl 24) or (40 shl 16) or (40 shl 8) or 40
            } else {
                (0xFF shl 24) or (170 shl 16) or (165 shl 8) or 160
            }
        }

        val gray = DocumentScanner.applyScanFilterPixels(pixels, w, h, ScanFilter.GRAYSCALE)
        val firstR = (gray[0] ushr 16) and 0xFF
        val firstG = (gray[0] ushr 8) and 0xFF
        val firstB = gray[0] and 0xFF
        assertEquals(firstR, firstG)
        assertEquals(firstG, firstB)

        val bw = DocumentScanner.applyScanFilterPixels(pixels, w, h, ScanFilter.BW_SCAN)
        val paperLuma = (bw[0] ushr 16) and 0xFF
        val inkLuma = (bw[22 * w + 20] ushr 16) and 0xFF
        assertTrue("Expected paper >= 245, got $paperLuma", paperLuma >= 245)
        assertTrue("Expected ink <= 60, got $inkLuma", inkLuma <= 60)
    }
}
