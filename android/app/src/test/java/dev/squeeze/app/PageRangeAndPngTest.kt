package dev.squeeze.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

class PageRangeAndPngTest {
    @Test
    fun parsePageRangeHandlesRangesSinglesAndOpenEnds() {
        assertEquals(listOf(0, 1, 2, 3, 4), PageRangeParser.parse("", 5))
        assertEquals(listOf(0, 1, 2, 4), PageRangeParser.parse("1-3, 5", 5))
        assertEquals(listOf(2, 3, 4), PageRangeParser.parse("3-", 5))
    }

    @Test(expected = IllegalArgumentException::class)
    fun parsePageRangeRejectsOutOfBoundsPage() {
        PageRangeParser.parse("1-6", 5)
    }

    @Test
    fun quantizeArgbPixelsProducesValidIndexedPngWithAlpha() {
        val w = 128
        val h = 128
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val a = if (x < 24 && y < 24) 0 else 255
            val r = (x * 2) and 0xFF
            val g = (y * 2) and 0xFF
            val b = ((x + y) and 0xFF)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val pngBytes = PngQuantizer.quantizeArgbPixels(pixels, w, h, maxColors = 64)
        assertArrayEquals(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            pngBytes.copyOfRange(0, 8),
        )
        // Indexed color type = 3 at byte offset 25 (8 sig + 4 len + 4 'IHDR' + 4 w + 4 h + 1 depth)
        assertEquals(3, pngBytes[25].toInt())

        val decoded = ImageIO.read(ByteArrayInputStream(pngBytes))
        assertEquals(w, decoded.width)
        assertEquals(h, decoded.height)
        assertTrue(decoded.colorModel.hasAlpha())
        // Top-left transparent corner stays transparent
        assertEquals(0, (decoded.getRGB(0, 0) ushr 24) and 0xFF)
    }
}
