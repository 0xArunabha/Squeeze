package dev.squeeze.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SizeUtilsTest {
    @Test
    fun formatSizeFormatsReadableUnits() {
        assertEquals("512 B", SizeUtils.formatSize(512))
        assertEquals("2.00 KB", SizeUtils.formatSize(2048))
        assertEquals("10.0 KB", SizeUtils.formatSize(10240))
    }

    @Test
    fun computeScaledDimensionsCapsWithoutUpscaling() {
        assertEquals(1920 to 1080, SizeUtils.computeScaledDimensions(3840, 2160, 1920))
        assertEquals(800 to 600, SizeUtils.computeScaledDimensions(800, 600, 1920))
        assertEquals(400 to 300, SizeUtils.computeScaledDimensions(800, 600, null, 0.5f))
    }

    @Test
    fun calculateInSampleSizeUsesPowersOfTwo() {
        assertEquals(1, SizeUtils.calculateInSampleSize(1200, 900, 1920))
        assertEquals(2, SizeUtils.calculateInSampleSize(4000, 3000, 1920))
        assertEquals(4, SizeUtils.calculateInSampleSize(8000, 6000, 1920))
    }

    @Test
    fun fitQualityWithinBudgetSelectsHighestQualityThatFits() {
        val result = SizeUtils.fitQualityWithinBudget(maxBytes = 60L, minQ = 20, maxQ = 95) { q ->
            ByteArray(q)
        }
        assertTrue(result.fitted)
        assertEquals(60, result.quality)
        assertEquals(60, result.payload.size)

        val tooTight = SizeUtils.fitQualityWithinBudget(maxBytes = 10L, minQ = 20, maxQ = 95) { q ->
            ByteArray(q)
        }
        assertFalse(tooTight.fitted)
        assertEquals(20, tooTight.quality)
    }
}
