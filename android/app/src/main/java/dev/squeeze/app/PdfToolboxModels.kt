package dev.squeeze.app

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

enum class PdfToolKind(
    val title: String,
    val subtitle: String,
    val badge: String,
    val multiFile: Boolean = false,
) {
    ORGANIZE(
        title = "Organize Pages",
        subtitle = "Reorder, rotate, delete, or extract pages",
        badge = "Organize",
    ),
    MERGE(
        title = "Merge PDFs",
        subtitle = "Combine multiple PDFs and images in order",
        badge = "Merged PDF",
        multiFile = true,
    ),
    SPLIT(
        title = "Split PDF",
        subtitle = "Extract ranges, split every page, or cap chunks",
        badge = "Split PDF",
    ),
    PAGE_NUMBERS(
        title = "Page Numbers",
        subtitle = "Stamp clean page numbers on margins",
        badge = "Numbered",
    ),
    SIGNATURE(
        title = "Signature Stamp",
        subtitle = "Draw or pick a signature and place on pages",
        badge = "Signed PDF",
    ),
    WATERMARK(
        title = "Watermark",
        subtitle = "Add diagonal translucent vector watermark",
        badge = "Watermarked",
    ),
    PDF_TO_IMAGES(
        title = "PDF to Images",
        subtitle = "Export pages as JPG, PNG, or WebP",
        badge = "PDF Export",
    ),
    PROTECT(
        title = "Password Protect",
        subtitle = "Encrypt PDF with 128-bit password",
        badge = "Protected",
    ),
    UNLOCK(
        title = "Unlock PDF",
        subtitle = "Permanently remove password protection",
        badge = "Unlocked",
    ),
}

data class PdfPageEdit(
    val sourcePageIndex: Int,
    val extraRotationDegrees: Int = 0,
)

enum class PageNumberPosition(val label: String) {
    BOTTOM_CENTER("Bottom center"),
    BOTTOM_RIGHT("Bottom right"),
    BOTTOM_LEFT("Bottom left"),
    TOP_CENTER("Top center"),
    TOP_RIGHT("Top right"),
}

enum class PageNumberFormat(val label: String) {
    NUMBER_ONLY("1, 2, 3"),
    OF_TOTAL("1 / N"),
    PAGE_OF_TOTAL("Page 1 of N"),
}

data class PageNumberConfig(
    val position: PageNumberPosition = PageNumberPosition.BOTTOM_CENTER,
    val format: PageNumberFormat = PageNumberFormat.OF_TOTAL,
    val startNumber: Int = 1,
    val fontSizePt: Float = 10.5f,
    val marginPt: Float = 24f,
)

data class PdfSignatureStamp(
    val signaturePngFile: File,
    val normCenterX: Float,
    val normCenterYFromTop: Float,
    val normWidth: Float,
    val pageIndices: List<Int>? = null,
)

data class VisualBoxSpec(
    val vx: Float,
    val vy: Float,
    val widthPt: Float,
    val heightPt: Float,
)

sealed class PdfToolRequest {
    data class Organize(
        val input: InputItem,
        val edits: List<PdfPageEdit>,
        val pageNumbers: PageNumberConfig? = null,
        val watermarkText: String = "",
        val outputPassword: String = "",
        val outputName: String = "",
    ) : PdfToolRequest()

    data class Merge(
        val inputs: List<InputItem>,
        val outputName: String = "",
        val watermarkText: String = "",
        val outputPassword: String = "",
    ) : PdfToolRequest()

    data class Split(
        val input: InputItem,
        val mode: PdfSplitMode,
        val pageRangeSpec: String = "",
        val maxChunkBytes: Long = 2_000_000L,
        val watermarkText: String = "",
        val outputPassword: String = "",
    ) : PdfToolRequest()

    data class AddPageNumbers(
        val input: InputItem,
        val config: PageNumberConfig,
        val pageRangeSpec: String = "",
        val outputPassword: String = "",
    ) : PdfToolRequest()

    data class StampSignature(
        val input: InputItem,
        val stamp: PdfSignatureStamp,
        val outputPassword: String = "",
    ) : PdfToolRequest()

    data class Watermark(
        val input: InputItem,
        val watermarkText: String,
        val pageRangeSpec: String = "",
        val outputPassword: String = "",
    ) : PdfToolRequest()

    data class Protect(
        val input: InputItem,
        val outputPassword: String,
    ) : PdfToolRequest()

    data class Unlock(
        val input: InputItem,
    ) : PdfToolRequest()

    data class PdfToImages(
        val input: InputItem,
        val target: OutputTarget,
        val maxDim: Int?,
        val quality: Int,
        val pageRangeSpec: String = "",
    ) : PdfToolRequest()
}

object PdfGeometryHelper {
    fun normalizeRotation(deg: Int): Int = ((deg % 360) + 360) % 360

    fun visualDimensions(rawWidth: Float, rawHeight: Float, rotationDeg: Int): Pair<Float, Float> {
        val rot = normalizeRotation(rotationDeg)
        return if (rot == 90 || rot == 270) rawHeight to rawWidth else rawWidth to rawHeight
    }

    fun formatPageNumber(
        outputPageZeroIndex: Int,
        totalOutputPages: Int,
        config: PageNumberConfig,
    ): String {
        val current = config.startNumber + outputPageZeroIndex
        val total = config.startNumber - 1 + totalOutputPages
        return when (config.format) {
            PageNumberFormat.NUMBER_ONLY -> "$current"
            PageNumberFormat.OF_TOTAL -> "$current / $total"
            PageNumberFormat.PAGE_OF_TOTAL -> "Page $current of $total"
        }
    }

    fun computePageNumberVisualPosition(
        visW: Float,
        visH: Float,
        textWidthPt: Float,
        config: PageNumberConfig,
    ): Pair<Float, Float> {
        val marginX = config.marginPt.coerceIn(10f, max(10f, visW * 0.25f))
        val marginY = config.marginPt.coerceIn(10f, max(10f, visH * 0.25f))
        val vy = when (config.position) {
            PageNumberPosition.TOP_CENTER, PageNumberPosition.TOP_RIGHT ->
                (visH - marginY - config.fontSizePt * 0.85f).coerceAtLeast(4f)
            else -> marginY
        }
        val vx = when (config.position) {
            PageNumberPosition.BOTTOM_LEFT -> marginX
            PageNumberPosition.BOTTOM_RIGHT, PageNumberPosition.TOP_RIGHT ->
                (visW - marginX - textWidthPt).coerceAtLeast(4f)
            else -> ((visW - textWidthPt) * 0.5f).coerceAtLeast(4f)
        }
        return vx to vy
    }

    fun computeSignatureVisualRect(
        visW: Float,
        visH: Float,
        imgWidthPx: Int,
        imgHeightPx: Int,
        normCenterX: Float,
        normCenterYFromTop: Float,
        normWidth: Float,
    ): VisualBoxSpec {
        val clampedNormW = normWidth.coerceIn(0.08f, 0.78f)
        val widthPt = (visW * clampedNormW).coerceAtLeast(18f)
        val aspect = imgHeightPx.coerceAtLeast(1).toFloat() / imgWidthPx.coerceAtLeast(1).toFloat()
        val rawHeightPt = (widthPt * aspect).coerceAtLeast(12f)
        val maxHeightPt = (visH * 0.65f).coerceAtLeast(12f)
        val heightPt = rawHeightPt.coerceAtMost(maxHeightPt)
        val clampedScaleW = if (rawHeightPt > maxHeightPt) (maxHeightPt / aspect).coerceAtLeast(18f) else widthPt

        val centerVx = (normCenterX.coerceIn(0f, 1f) * visW)
            .coerceIn(clampedScaleW * 0.5f, (visW - clampedScaleW * 0.5f).coerceAtLeast(clampedScaleW * 0.5f))
        val centerVyFromBottom = ((1f - normCenterYFromTop.coerceIn(0f, 1f)) * visH)
            .coerceIn(heightPt * 0.5f, (visH - heightPt * 0.5f).coerceAtLeast(heightPt * 0.5f))

        return VisualBoxSpec(
            vx = (centerVx - clampedScaleW * 0.5f).coerceIn(0f, (visW - clampedScaleW).coerceAtLeast(0f)),
            vy = (centerVyFromBottom - heightPt * 0.5f).coerceIn(0f, (visH - heightPt).coerceAtLeast(0f)),
            widthPt = clampedScaleW,
            heightPt = heightPt,
        )
    }

    /**
     * Maps visual box (vx, vy, wPt, hPt) measured from visual bottom-left into PDFBox Matrix(a,b,c,d,tx,ty)
     * accounting for page rotation (0, 90, 180, 270 clockwise display).
     */
    fun buildVisualImageTransformParams(
        boxMinX: Float,
        boxMinY: Float,
        boxMaxX: Float,
        boxMaxY: Float,
        rotationDeg: Int,
        vx: Float,
        vy: Float,
        wPt: Float,
        hPt: Float,
    ): FloatArray {
        return when (normalizeRotation(rotationDeg)) {
            90 -> floatArrayOf(0f, wPt, -hPt, 0f, boxMaxX - vy, boxMinY + vx)
            180 -> floatArrayOf(-wPt, 0f, 0f, -hPt, boxMaxX - vx, boxMaxY - vy)
            270 -> floatArrayOf(0f, -wPt, hPt, 0f, boxMinX + vy, boxMaxY - vx)
            else -> floatArrayOf(wPt, 0f, 0f, hPt, boxMinX + vx, boxMinY + vy)
        }
    }

    fun buildVisualTextOriginAndAngle(
        boxMinX: Float,
        boxMinY: Float,
        boxMaxX: Float,
        boxMaxY: Float,
        rotationDeg: Int,
        vx: Float,
        vy: Float,
        extraAngleDeg: Double = 0.0,
    ): Triple<Float, Float, Double> {
        val rot = normalizeRotation(rotationDeg)
        val (tx, ty) = when (rot) {
            90 -> (boxMaxX - vy) to (boxMinY + vx)
            180 -> (boxMaxX - vx) to (boxMaxY - vy)
            270 -> (boxMinX + vy) to (boxMaxY - vx)
            else -> (boxMinX + vx) to (boxMinY + vy)
        }
        val rad = Math.toRadians(rot.toDouble() + extraAngleDeg)
        return Triple(tx, ty, rad)
    }
}

object SignatureStore {
    private const val DIR_NAME = "signatures"
    private const val MAX_SAVED = 6

    fun listSavedSignatures(context: Context): List<File> {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists()) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".png", ignoreCase = true) && f.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
    }

    fun saveSignatureBitmap(context: Context, bitmap: Bitmap): File {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        val file = File(dir, "sig_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val all = listSavedSignatures(context)
        if (all.size > MAX_SAVED) {
            all.drop(MAX_SAVED).forEach { runCatching { it.delete() } }
        }
        return file
    }

    fun deleteSignature(file: File) {
        runCatching { file.delete() }
    }
}
