package dev.squeeze.app

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

enum class ScanFilter(val label: String) {
    NONE("Original"),
    DOC_COLOR("Color Doc"),
    GRAYSCALE("Grayscale"),
    BW_SCAN("B&W Scan"),
}

data class QuadPoint(
    val x: Float,
    val y: Float,
)

data class DocumentQuad(
    val tl: QuadPoint = QuadPoint(0f, 0f),
    val tr: QuadPoint = QuadPoint(1f, 0f),
    val br: QuadPoint = QuadPoint(1f, 1f),
    val bl: QuadPoint = QuadPoint(0f, 1f),
) {
    fun isFullFrame(epsilon: Float = 0.005f): Boolean =
        tl.x <= epsilon && tl.y <= epsilon &&
            tr.x >= 1f - epsilon && tr.y <= epsilon &&
            br.x >= 1f - epsilon && br.y >= 1f - epsilon &&
            bl.x <= epsilon && bl.y >= 1f - epsilon

    fun isAxisAligned(epsilon: Float = 0.005f): Boolean =
        abs(tl.x - bl.x) <= epsilon &&
            abs(tr.x - br.x) <= epsilon &&
            abs(tl.y - tr.y) <= epsilon &&
            abs(bl.y - br.y) <= epsilon

    fun clamped(): DocumentQuad = DocumentQuad(
        tl = QuadPoint(tl.x.coerceIn(0f, 1f), tl.y.coerceIn(0f, 1f)),
        tr = QuadPoint(tr.x.coerceIn(0f, 1f), tr.y.coerceIn(0f, 1f)),
        br = QuadPoint(br.x.coerceIn(0f, 1f), br.y.coerceIn(0f, 1f)),
        bl = QuadPoint(bl.x.coerceIn(0f, 1f), bl.y.coerceIn(0f, 1f)),
    )

    fun areaFraction(): Float {
        // Shoelace area on normalized [0..1] square
        val pts = listOf(tl, tr, br, bl)
        var sum = 0f
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            sum += (a.x * b.y - b.x * a.y)
        }
        return abs(sum) * 0.5f
    }

    fun isConvex(): Boolean {
        val pts = listOf(tl, tr, br, bl)
        var sign = 0f
        for (i in 0 until 4) {
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            val cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            if (abs(cross) < 1e-6f) return false
            if (sign == 0f) {
                sign = cross
            } else if ((cross > 0f) != (sign > 0f)) {
                return false
            }
        }
        return true
    }

    fun computeTargetDimensions(srcWidth: Int, srcHeight: Int): Pair<Int, Int> {
        val topW = hypot((tr.x - tl.x) * srcWidth, (tr.y - tl.y) * srcHeight)
        val botW = hypot((br.x - bl.x) * srcWidth, (br.y - bl.y) * srcHeight)
        val leftH = hypot((bl.x - tl.x) * srcWidth, (bl.y - tl.y) * srcHeight)
        val rightH = hypot((br.x - tr.x) * srcWidth, (br.y - tr.y) * srcHeight)
        val outW = max(1, max(topW, botW).roundToInt()).coerceAtMost(srcWidth * 2)
        val outH = max(1, max(leftH, rightH).roundToInt()).coerceAtMost(srcHeight * 2)
        return outW to outH
    }

    companion object {
        fun fromRect(rect: CropRect): DocumentQuad {
            val n = rect.normalized()
            return DocumentQuad(
                tl = QuadPoint(n.left, n.top),
                tr = QuadPoint(n.right, n.top),
                br = QuadPoint(n.right, n.bottom),
                bl = QuadPoint(n.left, n.bottom),
            )
        }
    }
}

data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val widthFraction: Float get() = (right - left).coerceIn(0.05f, 1f)
    val heightFraction: Float get() = (bottom - top).coerceIn(0.05f, 1f)

    fun isFullFrame(epsilon: Float = 0.005f): Boolean =
        left <= epsilon && top <= epsilon && right >= 1f - epsilon && bottom >= 1f - epsilon

    fun normalized(): CropRect {
        val l = left.coerceIn(0f, 0.95f)
        val t = top.coerceIn(0f, 0.95f)
        val r = right.coerceIn(l + 0.05f, 1f)
        val b = bottom.coerceIn(t + 0.05f, 1f)
        return CropRect(l, t, r, b)
    }

    fun toPixelBounds(imgWidth: Int, imgHeight: Int): PixelCropBounds {
        val norm = normalized()
        val x = (norm.left * imgWidth).roundToInt().coerceIn(0, (imgWidth - 1).coerceAtLeast(0))
        val y = (norm.top * imgHeight).roundToInt().coerceIn(0, (imgHeight - 1).coerceAtLeast(0))
        val maxW = (imgWidth - x).coerceAtLeast(1)
        val maxH = (imgHeight - y).coerceAtLeast(1)
        val w = (norm.widthFraction * imgWidth).roundToInt().coerceIn(1, maxW)
        val h = (norm.heightFraction * imgHeight).roundToInt().coerceIn(1, maxH)
        return PixelCropBounds(x, y, w, h)
    }
}

data class PixelCropBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

object RedactionUtils {
    /**
     * Permanently blacks out normalized rectangular regions inside an ARGB pixel buffer.
     * Coordinates are expected in 0f..1f of the bitmap after crop/warp.
     */
    fun applyRedactionsToPixels(
        argb: IntArray,
        width: Int,
        height: Int,
        redactions: List<CropRect>,
        fillColor: Int = 0xFF000000.toInt(),
    ) {
        if (width <= 0 || height <= 0 || redactions.isEmpty()) return
        for (raw in redactions) {
            val rect = raw.normalized()
            val x0 = (rect.left * width).roundToInt().coerceIn(0, width - 1)
            val y0 = (rect.top * height).roundToInt().coerceIn(0, height - 1)
            val x1 = (rect.right * width).roundToInt().coerceIn(x0 + 1, width)
            val y1 = (rect.bottom * height).roundToInt().coerceIn(y0 + 1, height)
            for (y in y0 until y1) {
                val rowOffset = y * width
                for (x in x0 until x1) {
                    argb[rowOffset + x] = fillColor
                }
            }
        }
    }
}
