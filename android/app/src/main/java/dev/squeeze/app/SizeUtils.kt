package dev.squeeze.app

import java.util.concurrent.CancellationException
import kotlin.math.max
import kotlin.math.roundToInt

data class BudgetFitResult(
    val payload: ByteArray,
    val quality: Int,
    val fitted: Boolean,
)

object SizeUtils {
    fun formatSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        var value = bytes.toDouble()
        val units = arrayOf("KB", "MB", "GB", "TB")
        for (unit in units) {
            value /= 1024.0
            if (value < 1024.0 || unit == "TB") {
                return if (value < 10.0) {
                    String.format(java.util.Locale.US, "%.2f %s", value, unit)
                } else {
                    String.format(java.util.Locale.US, "%.1f %s", value, unit)
                }
            }
        }
        return "$bytes B"
    }

    fun computeScaledDimensions(
        width: Int,
        height: Int,
        maxDim: Int?,
        scaleFactor: Float = 1f,
    ): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Dimensions must be positive" }
        var targetW = width * scaleFactor
        var targetH = height * scaleFactor

        if (maxDim != null && maxDim > 0) {
            val longest = max(targetW, targetH)
            if (longest > maxDim) {
                val ratio = maxDim.toFloat() / longest
                targetW *= ratio
                targetH *= ratio
            }
        }

        val outW = max(1, targetW.roundToInt())
        val outH = max(1, targetH.roundToInt())
        return if (outW >= width && outH >= height) {
            width to height
        } else {
            outW to outH
        }
    }

    fun calculateInSampleSize(width: Int, height: Int, reqMaxDim: Int?): Int {
        if (reqMaxDim == null || reqMaxDim <= 0) return 1
        var inSampleSize = 1
        val longest = max(width, height)
        while ((longest / (inSampleSize * 2)) >= reqMaxDim) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    fun fitQualityWithinBudget(
        maxBytes: Long,
        minQ: Int = 20,
        maxQ: Int = 95,
        isCancelled: () -> Boolean = { false },
        encode: (Int) -> ByteArray,
    ): BudgetFitResult {
        if (isCancelled()) throw CancellationException("Cancelled by user")
        val highPayload = encode(maxQ)
        if (highPayload.size <= maxBytes) {
            return BudgetFitResult(highPayload, maxQ, fitted = true)
        }

        var bestPayload: ByteArray? = null
        var bestQ = minQ
        var lo = minQ
        var hi = maxQ - 1

        while (lo <= hi) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            val mid = (lo + hi) / 2
            val candidate = encode(mid)
            if (candidate.size <= maxBytes) {
                bestPayload = candidate
                bestQ = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }

        if (bestPayload != null) {
            return BudgetFitResult(bestPayload, bestQ, fitted = true)
        }

        val lowPayload = encode(minQ)
        return BudgetFitResult(lowPayload, minQ, fitted = lowPayload.size <= maxBytes)
    }
}
