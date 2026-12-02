package dev.squeeze.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class DocumentDetectionResult(
    val quad: DocumentQuad,
    val detected: Boolean,
    val confidence: Float,
)

/**
 * Pure-Kotlin document edge detector, perspective dewarp helper, and adaptive scan filters.
 */
object DocumentScanner {
    fun detectDocumentQuad(bitmap: Bitmap): DocumentQuad =
        detectDocumentWithConfidence(bitmap).quad

    fun detectDocumentWithConfidence(bitmap: Bitmap): DocumentDetectionResult {
        val longest = max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val scale = if (longest > 200) 200f / longest else 1f
        val w = max(24, (bitmap.width * scale).roundToInt())
        val h = max(24, (bitmap.height * scale).roundToInt())
        val scaled = if (w == bitmap.width && h == bitmap.height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        }
        return try {
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)
            detectDocumentWithConfidencePixels(pixels, w, h)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    fun detectDocumentQuadPixels(argb: IntArray, width: Int, height: Int): DocumentQuad =
        detectDocumentWithConfidencePixels(argb, width, height).quad

    fun detectDocumentWithConfidencePixels(argb: IntArray, width: Int, height: Int): DocumentDetectionResult {
        if (width < 16 || height < 16) {
            return DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)
        }
        val luma = FloatArray(width * height)
        for (i in argb.indices) {
            val c = argb[i]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        // Smooth slightly to reduce desk/paper grain before edge search
        val smooth = FloatArray(width * height)
        for (y in 0 until height) {
            val y0 = max(0, y - 1)
            val y1 = min(height - 1, y + 1)
            for (x in 0 until width) {
                val x0 = max(0, x - 1)
                val x1 = min(width - 1, x + 1)
                var sum = 0f
                var cnt = 0
                for (yy in y0..y1) {
                    val row = yy * width
                    for (xx in x0..x1) {
                        sum += luma[row + xx]
                        cnt++
                    }
                }
                smooth[y * width + x] = sum / cnt
            }
        }

        // Estimate center document vs outer border contrast
        val centerLuma = sampleRegionMedian(
            smooth, width,
            width / 4, (width * 3) / 4,
            height / 4, (height * 3) / 4,
        )
        val borderLuma = sampleBorderMedian(smooth, width, height)
        val lumaGap = centerLuma - borderLuma
        val brightOnDark = lumaGap > 14f
        val threshold = (borderLuma + centerLuma) * 0.5f

        val topPts = mutableListOf<Pair<Float, Float>>()
        val botPts = mutableListOf<Pair<Float, Float>>()
        val leftPts = mutableListOf<Pair<Float, Float>>()
        val rightPts = mutableListOf<Pair<Float, Float>>()

        val rays = 14
        for (i in 2 until rays - 1) {
            val x = (width * i) / rays
            findBoundaryY(smooth, width, height, x, fromTop = true, threshold = threshold, brightOnDark = brightOnDark)?.let {
                topPts.add(x.toFloat() to it.toFloat())
            }
            findBoundaryY(smooth, width, height, x, fromTop = false, threshold = threshold, brightOnDark = brightOnDark)?.let {
                botPts.add(x.toFloat() to it.toFloat())
            }
        }
        for (i in 2 until rays - 1) {
            val y = (height * i) / rays
            findBoundaryX(smooth, width, height, y, fromLeft = true, threshold = threshold, brightOnDark = brightOnDark)?.let {
                leftPts.add(it.toFloat() to y.toFloat())
            }
            findBoundaryX(smooth, width, height, y, fromLeft = false, threshold = threshold, brightOnDark = brightOnDark)?.let {
                rightPts.add(it.toFloat() to y.toFloat())
            }
        }

        val minHitsPerSide = 4
        if (topPts.size < minHitsPerSide || botPts.size < minHitsPerSide ||
            leftPts.size < minHitsPerSide || rightPts.size < minHitsPerSide
        ) {
            return DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)
        }

        // Fit lines: horizontal y = a*x + b; vertical x = c*y + d
        val (ta, tb) = fitLine(topPts)
        val (ba, bb) = fitLine(botPts)
        val (lc, ld) = fitLine(leftPts.map { it.second to it.first })
        val (rc, rd) = fitLine(rightPts.map { it.second to it.first })

        val tl = intersectHV(ta, tb, lc, ld, width, height)
            ?: return DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)
        val tr = intersectHV(ta, tb, rc, rd, width, height)
            ?: return DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)
        val br = intersectHV(ba, bb, rc, rd, width, height)
            ?: return DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)
        val bl = intersectHV(ba, bb, lc, ld, width, height)
            ?: return DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)

        val quad = DocumentQuad(tl, tr, br, bl).clamped()
        val area = quad.areaFraction()
        if (!quad.isConvex() || area !in 0.18f..0.95f) {
            return DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)
        }

        // Verify the quad genuinely encloses the brighter interior on bright-on-dark captures or strong edge rays
        val avgRays = (topPts.size + botPts.size + leftPts.size + rightPts.size) / 4f
        val maxRays = (rays - 3).toFloat().coerceAtLeast(1f)
        val rayCoverage = (avgRays / maxRays).coerceIn(0f, 1f)
        val contrastScore = if (brightOnDark) ((lumaGap - 14f) / 60f).coerceIn(0.25f, 1f) else 0.55f
        val confidence = (rayCoverage * 0.6f + contrastScore * 0.4f).coerceIn(0f, 1f)
        val validDetection = if (brightOnDark) confidence >= 0.45f else rayCoverage >= 0.65f
        return if (validDetection) {
            DocumentDetectionResult(quad, detected = true, confidence = confidence)
        } else {
            DocumentDetectionResult(fallbackInsetQuad(), detected = false, confidence = 0f)
        }
    }

    private fun fallbackInsetQuad() = DocumentQuad(
        tl = QuadPoint(0.06f, 0.06f),
        tr = QuadPoint(0.94f, 0.06f),
        br = QuadPoint(0.94f, 0.94f),
        bl = QuadPoint(0.06f, 0.94f),
    )

    private fun sampleRegionMedian(
        luma: FloatArray,
        width: Int,
        x0: Int,
        x1: Int,
        y0: Int,
        y1: Int,
    ): Float {
        val vals = ArrayList<Float>()
        val stepX = max(1, (x1 - x0) / 16)
        val stepY = max(1, (y1 - y0) / 16)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                vals.add(luma[y * width + x])
                x += stepX
            }
            y += stepY
        }
        vals.sort()
        return if (vals.isEmpty()) 128f else vals[vals.size / 2]
    }

    private fun sampleBorderMedian(luma: FloatArray, width: Int, height: Int): Float {
        val vals = ArrayList<Float>()
        val marginX = max(2, width / 18)
        val marginY = max(2, height / 18)
        for (x in 0 until width step 2) {
            vals.add(luma[marginY * width + x])
            vals.add(luma[(height - 1 - marginY) * width + x])
        }
        for (y in 0 until height step 2) {
            vals.add(luma[y * width + marginX])
            vals.add(luma[y * width + (width - 1 - marginX)])
        }
        vals.sort()
        return if (vals.isEmpty()) 64f else vals[vals.size / 2]
    }

    private fun findBoundaryY(
        luma: FloatArray,
        width: Int,
        height: Int,
        x: Int,
        fromTop: Boolean,
        threshold: Float,
        brightOnDark: Boolean,
    ): Int? {
        val maxSteps = (height * 0.45f).toInt()
        val dir = if (fromTop) 1 else -1
        var bestPos: Int? = null
        var bestGrad = 0f

        for (step in 3 until (maxSteps - 4).coerceAtLeast(4)) {
            val y = if (fromTop) step else height - 1 - step
            val prevY = y - 2 * dir
            val cur = luma[y * width + x]
            val prev = luma[prevY * width + x]
            val grad = abs(cur - prev)
            if (brightOnDark) {
                if (cur >= threshold && prev < threshold) {
                    // Require paper brightness to hold for next 3 inward steps so desk specks don't misfire
                    val sustained = (1..3).all { k ->
                        luma[(y + k * dir).coerceIn(0, height - 1) * width + x] >= threshold * 0.96f
                    }
                    if (sustained) return y
                }
            } else {
                if (grad > 22f && grad > bestGrad) {
                    bestGrad = grad
                    bestPos = y
                }
            }
        }
        return if (!brightOnDark && bestGrad > 22f) bestPos else null
    }

    private fun findBoundaryX(
        luma: FloatArray,
        width: Int,
        height: Int,
        y: Int,
        fromLeft: Boolean,
        threshold: Float,
        brightOnDark: Boolean,
    ): Int? {
        val maxSteps = (width * 0.45f).toInt()
        val dir = if (fromLeft) 1 else -1
        var bestPos: Int? = null
        var bestGrad = 0f
        val row = y * width

        for (step in 3 until (maxSteps - 4).coerceAtLeast(4)) {
            val x = if (fromLeft) step else width - 1 - step
            val prevX = x - 2 * dir
            val cur = luma[row + x]
            val prev = luma[row + prevX]
            val grad = abs(cur - prev)
            if (brightOnDark) {
                if (cur >= threshold && prev < threshold) {
                    val sustained = (1..3).all { k ->
                        luma[row + (x + k * dir).coerceIn(0, width - 1)] >= threshold * 0.96f
                    }
                    if (sustained) return x
                }
            } else {
                if (grad > 22f && grad > bestGrad) {
                    bestGrad = grad
                    bestPos = x
                }
            }
        }
        return if (!brightOnDark && bestGrad > 22f) bestPos else null
    }

    // Least-squares fit y = slope * x + intercept with basic outlier trim
    private fun fitLine(points: List<Pair<Float, Float>>): Pair<Float, Float> {
        var subset = points
        repeat(2) {
            val n = subset.size
            if (n < 2) return 0f to (subset.firstOrNull()?.second ?: 0f)
            val mx = subset.sumOf { it.first.toDouble() }.toFloat() / n
            val my = subset.sumOf { it.second.toDouble() }.toFloat() / n
            var num = 0f
            var den = 0f
            for ((x, y) in subset) {
                val dx = x - mx
                num += dx * (y - my)
                den += dx * dx
            }
            val slope = if (den > 1e-4f) num / den else 0f
            val intercept = my - slope * mx
            if (subset.size > 4) {
                val sorted = subset.sortedBy { abs(it.second - (slope * it.first + intercept)) }
                subset = sorted.take((sorted.size * 3) / 4)
            } else {
                return slope to intercept
            }
        }
        val n = subset.size
        val mx = subset.sumOf { it.first.toDouble() }.toFloat() / n
        val my = subset.sumOf { it.second.toDouble() }.toFloat() / n
        var num = 0f
        var den = 0f
        for ((x, y) in subset) {
            val dx = x - mx
            num += dx * (y - my)
            den += dx * dx
        }
        val slope = if (den > 1e-4f) num / den else 0f
        return slope to (my - slope * mx)
    }

    private fun intersectHV(
        ha: Float,
        hb: Float,
        vc: Float,
        vd: Float,
        width: Int,
        height: Int,
    ): QuadPoint? {
        // y = ha*x + hb and x = vc*y + vd  =>  x*(1 - ha*vc) = vc*hb + vd
        val denom = 1f - ha * vc
        if (abs(denom) < 0.1f) return null
        val x = (vc * hb + vd) / denom
        val y = ha * x + hb
        return QuadPoint(x / width.toFloat(), y / height.toFloat())
    }

    fun warpQuad(src: Bitmap, quad: DocumentQuad): Bitmap {
        if (quad.isFullFrame()) return src
        val clean = quad.clamped()
        val (outW, outH) = clean.computeTargetDimensions(src.width, src.height)

        if (clean.isAxisAligned()) {
            val x = (min(clean.tl.x, clean.bl.x) * src.width).roundToInt().coerceIn(0, src.width - 1)
            val y = (min(clean.tl.y, clean.tr.y) * src.height).roundToInt().coerceIn(0, src.height - 1)
            val w = outW.coerceIn(1, src.width - x)
            val h = outH.coerceIn(1, src.height - y)
            return Bitmap.createBitmap(src, x, y, w, h)
        }

        val srcPts = floatArrayOf(
            clean.tl.x * src.width, clean.tl.y * src.height,
            clean.tr.x * src.width, clean.tr.y * src.height,
            clean.br.x * src.width, clean.br.y * src.height,
            clean.bl.x * src.width, clean.bl.y * src.height,
        )
        val dstPts = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat(),
        )
        val matrix = Matrix()
        val mapped = matrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)
        if (!mapped) return src

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        out.eraseColor(Color.WHITE)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, matrix, paint)
        return out
    }

    fun applyScanFilter(src: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.NONE) return src
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val filtered = applyScanFilterPixels(pixels, w, h, filter)
        return Bitmap.createBitmap(filtered, w, h, Bitmap.Config.ARGB_8888)
    }

    fun applyScanFilterPixels(
        argb: IntArray,
        width: Int,
        height: Int,
        filter: ScanFilter,
    ): IntArray {
        if (filter == ScanFilter.NONE) return argb
        val out = IntArray(argb.size)

        if (filter == ScanFilter.GRAYSCALE) {
            for (i in argb.indices) {
                val c = argb[i]
                val a = (c ushr 24) and 0xFF
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val luma = ((299 * r + 587 * g + 114 * b) / 1000).toFloat()
                val boosted = ((luma - 128f) * 1.18f + 128f).roundToInt().coerceIn(0, 255)
                out[i] = (a shl 24) or (boosted shl 16) or (boosted shl 8) or boosted
            }
            return out
        }

        // Coarse 8x8 paper illumination map (90th percentile per cell) with 3x3 max spread
        // so thick dark headlines/QR codes inherit neighboring paper illumination cleanly.
        val gridCols = 8
        val gridRows = 8
        val rawGrid = FloatArray(gridCols * gridRows)
        val globalSamples = ArrayList<Float>(128)
        for (gy in 0 until gridRows) {
            val yStart = (gy * height) / gridRows
            val yEnd = max(yStart + 1, ((gy + 1) * height) / gridRows)
            for (gx in 0 until gridCols) {
                val xStart = (gx * width) / gridCols
                val xEnd = max(xStart + 1, ((gx + 1) * width) / gridCols)
                val samples = ArrayList<Float>(64)
                val stepY = max(1, (yEnd - yStart) / 6)
                val stepX = max(1, (xEnd - xStart) / 6)
                var y = yStart
                while (y < yEnd) {
                    var x = xStart
                    while (x < xEnd) {
                        val c = argb[y * width + x]
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        val lum = (0.299f * r + 0.587f * g + 0.114f * b).coerceAtLeast(32f)
                        samples.add(lum)
                        globalSamples.add(lum)
                        x += stepX
                    }
                    y += stepY
                }
                samples.sort()
                val p90Idx = ((samples.size - 1) * 9) / 10
                rawGrid[gy * gridCols + gx] = samples.getOrElse(p90Idx) { 220f }
            }
        }

        globalSamples.sort()
        val globalPaper = globalSamples.getOrElse(((globalSamples.size - 1) * 85) / 100) { 200f }
        val minPaperFloor = max(64f, globalPaper * 0.62f)
        val bgGrid = FloatArray(gridCols * gridRows)
        for (gy in 0 until gridRows) {
            for (gx in 0 until gridCols) {
                var best = minPaperFloor
                for (dy in -1..1) {
                    val ny = (gy + dy).coerceIn(0, gridRows - 1)
                    for (dx in -1..1) {
                        val nx = (gx + dx).coerceIn(0, gridCols - 1)
                        val v = rawGrid[ny * gridCols + nx]
                        if (v > best) best = v
                    }
                }
                bgGrid[gy * gridCols + gx] = best
            }
        }

        for (y in 0 until height) {
            val fy = (y.toFloat() / max(1, height - 1)) * (gridRows - 1)
            val gy0 = fy.toInt().coerceIn(0, gridRows - 1)
            val gy1 = min(gridRows - 1, gy0 + 1)
            val ty = fy - gy0
            val rowOffset = y * width

            for (x in 0 until width) {
                val fx = (x.toFloat() / max(1, width - 1)) * (gridCols - 1)
                val gx0 = fx.toInt().coerceIn(0, gridCols - 1)
                val gx1 = min(gridCols - 1, gx0 + 1)
                val tx = fx - gx0

                val b00 = bgGrid[gy0 * gridCols + gx0]
                val b10 = bgGrid[gy0 * gridCols + gx1]
                val b01 = bgGrid[gy1 * gridCols + gx0]
                val b11 = bgGrid[gy1 * gridCols + gx1]
                val topBg = b00 + (b10 - b00) * tx
                val botBg = b01 + (b11 - b01) * tx
                val localPaper = (topBg + (botBg - topBg) * ty).coerceAtLeast(48f)

                val c = argb[rowOffset + x]
                val a = (c ushr 24) and 0xFF
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF

                if (filter == ScanFilter.DOC_COLOR) {
                    val gain = (250f / localPaper).coerceIn(1.0f, 3.2f)
                    val nr = contrastStretch(r * gain)
                    val ng = contrastStretch(g * gain)
                    val nb = contrastStretch(b * gain)
                    out[rowOffset + x] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                } else {
                    // BW_SCAN: normalize against local paper white, then snap paper -> 255 & ink -> dark
                    val luma = 0.299f * r + 0.587f * g + 0.114f * b
                    val norm = (luma / localPaper).coerceIn(0f, 1.2f)
                    val v = when {
                        norm >= 0.80f -> 255
                        norm <= 0.45f -> (norm / 0.45f * 36f).roundToInt().coerceIn(0, 36)
                        else -> (((norm - 0.45f) / 0.35f) * 219f + 36f).roundToInt().coerceIn(36, 255)
                    }
                    out[rowOffset + x] = (a shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
        }
        return out
    }

    private fun contrastStretch(value: Float): Int {
        val scaled = ((value - 128f) * 1.15f + 132f).roundToInt()
        return scaled.coerceIn(0, 255)
    }
}
