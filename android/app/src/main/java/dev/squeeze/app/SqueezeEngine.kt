package dev.squeeze.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class OutputTarget(val label: String) {
    AUTO("Auto"),
    JPG("JPG"),
    WEBP("WebP"),
    PNG("PNG"),
    PDF("PDF"),
}

enum class InputKind {
    IMAGE,
    PDF,
}

data class InputItem(
    val id: String,
    val sourceUri: Uri,
    val stagedFile: File,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String,
    val kind: InputKind,
    val isPasswordLocked: Boolean = false,
    val pdfPassword: String? = null,
    val rotationDegrees: Int = 0,
    val cropQuad: DocumentQuad = DocumentQuad(),
    val scanFilter: ScanFilter = ScanFilter.NONE,
    val redactions: List<CropRect> = emptyList(),
    val origin: InputOrigin = InputOrigin.GALLERY,
    val originDetail: String = "",
)

data class SqueezeConfig(
    val target: OutputTarget = OutputTarget.AUTO,
    val quality: Int = 75,
    val maxDim: Int? = 1920,
    val targetMaxBytes: Long? = null,
    val flattenPdf: Boolean = false,
    val pdfSplitMode: PdfSplitMode = PdfSplitMode.OFF,
    val searchablePdf: Boolean = false,
    val watermarkText: String = "",
    val pageRangeSpec: String = "",
    val customPdfName: String = "",
    val outputPdfPassword: String = "",
    val globalScanFilter: ScanFilter = ScanFilter.NONE,
    val keepExif: Boolean = false,
    val appendMinSuffix: Boolean = false,
) {
    val splitPdfPages: Boolean get() = pdfSplitMode == PdfSplitMode.PER_PAGE
}

data class SqueezeResultItem(
    val outputFile: File,
    val sourceFile: File? = null,
    val displayName: String,
    val mimeType: String,
    val inputBytes: Long,
    val outputBytes: Long,
    val note: String = "",
    val origin: InputOrigin = InputOrigin.GALLERY,
    val originDetail: String = "",
    val sourceNames: List<String> = emptyList(),
)

data class BatchSummary(
    val items: List<SqueezeResultItem>,
    val errors: List<String>,
    val totalInputBytes: Long,
    val totalOutputBytes: Long,
    val warnings: List<String> = emptyList(),
) {
    val savedBytes: Long
        get() = if (items.isEmpty()) 0L else totalInputBytes - totalOutputBytes
    val savedPct: Double
        get() = if (items.isEmpty() || totalInputBytes <= 0L) 0.0 else (savedBytes.toDouble() / totalInputBytes) * 100.0
}

object SqueezeEngine {
    private val SCALE_ATTEMPTS = floatArrayOf(1.0f, 0.85f, 0.7f, 0.55f, 0.4f)
    private val PRESERVED_EXIF_TAGS = arrayOf(
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF,
        ExifInterface.TAG_USER_COMMENT,
        ExifInterface.TAG_COPYRIGHT,
    )

    fun estimateOutputBytes(
        inputs: List<InputItem>,
        config: SqueezeConfig,
        context: Context? = null,
    ): Long? {
        if (inputs.isEmpty()) return null
        val firstImage = inputs.firstOrNull { it.kind == InputKind.IMAGE }
        if (firstImage != null) {
            return estimateFromFirstImage(firstImage, inputs, config)
        }
        val firstPdf = inputs.firstOrNull { it.kind == InputKind.PDF } ?: return null
        if (context == null || (firstPdf.isPasswordLocked && firstPdf.pdfPassword == null)) {
            return null
        }
        return estimateFromFirstPdf(context, firstPdf, inputs, config)
    }

    private fun estimateFromFirstImage(
        firstImage: InputItem,
        inputs: List<InputItem>,
        config: SqueezeConfig,
    ): Long? {
        val sourceTarget = inferImageTarget(firstImage)
        val effectiveTarget = when (config.target) {
            OutputTarget.AUTO -> sourceTarget
            OutputTarget.PDF -> OutputTarget.JPG
            else -> config.target
        }
        val filter = effectiveFilterFor(firstImage, config)
        val hasEdits = firstImage.rotationDegrees != 0 ||
            !firstImage.cropQuad.isFullFrame() ||
            filter != ScanFilter.NONE ||
            firstImage.redactions.isNotEmpty() ||
            config.watermarkText.isNotBlank()
        val converting = (effectiveTarget != sourceTarget || (effectiveTarget == OutputTarget.JPG && !isActuallyJpeg(firstImage))) &&
            config.target != OutputTarget.PDF

        val bmp = decodeTransformedBitmap(
            file = firstImage.stagedFile,
            maxDim = config.maxDim,
            userRotationDegrees = firstImage.rotationDegrees,
            cropQuad = firstImage.cropQuad,
            scanFilter = filter,
            redactions = firstImage.redactions,
        ) ?: return null

        val stamped = applyWatermarkToBitmapIfNeeded(bmp, config.watermarkText)
        return try {
            val (bytes, _) = encodeImageWithConfig(stamped, effectiveTarget, config)
            var singleEst = bytes.size.toLong()
            if (!converting && !hasEdits && config.target != OutputTarget.PDF && singleEst >= firstImage.sizeBytes) {
                singleEst = firstImage.sizeBytes
            }
            if (inputs.size == 1) {
                if (config.target == OutputTarget.PDF && config.targetMaxBytes != null) {
                    min(singleEst, config.targetMaxBytes)
                } else {
                    singleEst
                }
            } else {
                val ratio = singleEst.toDouble() / firstImage.sizeBytes.coerceAtLeast(1L).toDouble()
                val scaled = (inputs.sumOf { it.sizeBytes }.toDouble() * ratio)
                    .roundToInt()
                    .toLong()
                    .coerceAtLeast(singleEst)
                if (config.target == OutputTarget.PDF && config.targetMaxBytes != null) {
                    min(scaled, config.targetMaxBytes)
                } else {
                    scaled
                }
            }
        } finally {
            if (stamped !== bmp) stamped.recycle()
            bmp.recycle()
        }
    }

    private fun estimateFromFirstPdf(
        context: Context,
        firstPdf: InputItem,
        inputs: List<InputItem>,
        config: SqueezeConfig,
    ): Long? {
        var unlockedTemp: File? = null
        return try {
            val readableFile = if (firstPdf.pdfPassword != null) {
                PdfBoxOptimizer.createUnlockedTempPdf(context, firstPdf.stagedFile, firstPdf.pdfPassword)
                    .also { unlockedTemp = it }
            } else {
                firstPdf.stagedFile
            }
            val totalPages = ParcelFileDescriptor.open(readableFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { it.pageCount }
            }
            if (totalPages <= 0) return null
            val selectedPages = PageRangeParser.parse(config.pageRangeSpec, totalPages)
            val samplePageIdx = selectedPages.first()

            val estFirstPdf = if (config.flattenPdf || config.target !in listOf(OutputTarget.AUTO, OutputTarget.PDF)) {
                val imgTarget = if (config.target in listOf(OutputTarget.JPG, OutputTarget.WEBP, OutputTarget.PNG)) {
                    config.target
                } else {
                    OutputTarget.JPG
                }
                val pageBmp = ParcelFileDescriptor.open(readableFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        renderPdfPage(renderer, samplePageIdx, config.maxDim ?: 1600)
                    }
                }
                try {
                    val (encoded, _) = encodeImageWithConfig(pageBmp, imgTarget, config.copy(targetMaxBytes = null))
                    (encoded.size.toLong() + 1024L) * selectedPages.size
                } finally {
                    pageBmp.recycle()
                }
            } else {
                val singleSample = PdfBoxOptimizer.compressPdfPreservingText(
                    context = context,
                    srcFile = readableFile,
                    password = null,
                    outputPassword = null,
                    pageRangeSpec = "${samplePageIdx + 1}",
                    maxDim = config.maxDim,
                    quality = config.quality,
                    targetMaxBytes = null,
                )
                val perPagePayload = (singleSample.size.toLong() - 6_000L).coerceAtLeast(4_096L)
                val estimated = 8_000L + perPagePayload * selectedPages.size
                val originalEst = if (config.pageRangeSpec.isBlank() && inputs.size == 1 &&
                    firstPdf.pdfPassword == null && config.outputPdfPassword.isEmpty() && config.watermarkText.isBlank()
                ) {
                    min(estimated, firstPdf.sizeBytes)
                } else {
                    estimated
                }
                if (config.targetMaxBytes != null && config.pdfSplitMode != PdfSplitMode.UNDER_CAP) {
                    min(originalEst, config.targetMaxBytes)
                } else {
                    originalEst
                }
            }

            if (inputs.size == 1) {
                estFirstPdf
            } else {
                val otherInputTotal = inputs.drop(1).sumOf { it.sizeBytes }
                val ratio = estFirstPdf.toDouble() / firstPdf.sizeBytes.coerceAtLeast(1L).toDouble()
                val totalEst = estFirstPdf + (otherInputTotal * ratio).roundToInt().toLong()
                if (config.target == OutputTarget.PDF && config.targetMaxBytes != null) {
                    min(totalEst, config.targetMaxBytes)
                } else {
                    totalEst
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Error) {
            throw err
        } catch (_: Exception) {
            null
        } finally {
            unlockedTemp?.let { runCatching { it.delete() } }
        }
    }

    fun suggestNameFromFirstInput(context: Context, inputs: List<InputItem>): String {
        val first = inputs.firstOrNull() ?: return ""
        val bmp: Bitmap? = when (first.kind) {
            InputKind.IMAGE -> decodeTransformedBitmap(
                file = first.stagedFile,
                maxDim = 1400,
                userRotationDegrees = first.rotationDegrees,
                cropQuad = first.cropQuad,
                scanFilter = ScanFilter.DOC_COLOR,
                redactions = first.redactions,
            )

            InputKind.PDF -> {
                if (first.isPasswordLocked && first.pdfPassword == null) return ""
                var unlockedTemp: File? = null
                try {
                    val file = if (first.pdfPassword != null) {
                        PdfBoxOptimizer.createUnlockedTempPdf(context, first.stagedFile, first.pdfPassword)
                            .also { unlockedTemp = it }
                    } else {
                        first.stagedFile
                    }
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            if (renderer.pageCount > 0) renderPdfPage(renderer, 0, 1400) else null
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Error) {
                    throw err
                } catch (_: Exception) {
                    null
                } finally {
                    unlockedTemp?.let { runCatching { it.delete() } }
                }
            }
        }
        return if (bmp != null) {
            try {
                val ocr = OcrProcessor.recognizeBitmapBlocking(bmp)
                OcrProcessor.suggestDocumentTitle(ocr.fullText)
            } finally {
                bmp.recycle()
            }
        } else {
            ""
        }
    }

    fun processBatch(
        context: Context,
        inputs: List<InputItem>,
        config: SqueezeConfig,
        isCancelled: () -> Boolean = { false },
        onProgress: (completed: Int, total: Int, label: String) -> Unit,
    ): BatchSummary {
        if (isCancelled()) throw CancellationException("Batch cancelled")
        val runId = "run_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val outDir = File(context.cacheDir, "outputs/$runId").apply { mkdirs() }

        val results = mutableListOf<SqueezeResultItem>()
        val errors = mutableListOf<String>()
        val ocrWarnings = mutableListOf<String>()
        val ocrSession = if (config.searchablePdf) OcrProcessor.openSession() else null

        try {
            if (config.target == OutputTarget.PDF) {
                onProgress(0, inputs.size, "Building PDF...")
                try {
                    if (isCancelled()) throw CancellationException("Batch cancelled")
                    val rawStem = config.customPdfName.trim().removeSuffix(".pdf").ifBlank {
                        if (inputs.size == 1) {
                            applyMinSuffix(
                                safeStemFromName(inputs.first().name, "document"),
                                config.appendMinSuffix,
                            )
                        } else {
                            "squeezed_bundle"
                        }
                    }
                    val safeStem = safeStemFromName(rawStem, "squeezed_bundle")
                    val totalIn = inputs.sumOf { it.sizeBytes }
                    if (config.pdfSplitMode == PdfSplitMode.UNDER_CAP) {
                        val maxCap = config.targetMaxBytes ?: 2_000_000L
                        val tmpMerged = uniqueFile(outDir, "_merge_tmp_${System.currentTimeMillis()}.pdf")
                        try {
                            val intermediateConfig = config.copy(
                                targetMaxBytes = null,
                                outputPdfPassword = "",
                                watermarkText = "",
                            )
                            buildCombinedPdf(
                                context = context,
                                inputs = inputs,
                                dest = tmpMerged,
                                config = intermediateConfig,
                                ocrSession = ocrSession,
                                warnings = ocrWarnings,
                                isCancelled = isCancelled,
                            )
                            val splitItems = PdfBoxOptimizer.splitPdfUnderBudget(
                                context = context,
                                srcFile = tmpMerged,
                                password = null,
                                outputPassword = config.outputPdfPassword.takeIf { it.isNotEmpty() },
                                stem = safeStem,
                                pageRangeSpec = "",
                                maxDim = config.maxDim,
                                quality = config.quality,
                                maxChunkBytes = maxCap,
                                watermarkText = config.watermarkText,
                                alreadyOptimized = true,
                                outDir = outDir,
                                isCancelled = isCancelled,
                            ).mapIndexed { idx, part ->
                                part.copy(inputBytes = if (idx == 0) totalIn else 0L)
                            }
                            results.addAll(splitItems)
                        } finally {
                            runCatching { tmpMerged.delete() }
                        }
                    } else {
                        val outFile = uniqueFile(outDir, "$safeStem.pdf")
                        val result = buildCombinedPdf(
                            context = context,
                            inputs = inputs,
                            dest = outFile,
                            config = config,
                            ocrSession = ocrSession,
                            warnings = ocrWarnings,
                            isCancelled = isCancelled,
                        )
                        results.add(result)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Error) {
                    throw err
                } catch (ex: Exception) {
                    errors.add("PDF merge: ${ex.message ?: ex.javaClass.simpleName}")
                }
                val batchOrigin = InputOriginResolver.resolveOrigin(inputs)
                val batchDetail = InputOriginResolver.resolveDetail(inputs, batchOrigin)
                val sourceNames = inputs.map { it.name }
                for (i in results.indices) {
                    results[i] = results[i].copy(
                        origin = batchOrigin,
                        originDetail = batchDetail,
                        sourceNames = sourceNames,
                    )
                }
                onProgress(inputs.size, inputs.size, "Done")
            } else {
                inputs.forEachIndexed { index, item ->
                    if (isCancelled()) throw CancellationException("Batch cancelled")
                    onProgress(index, inputs.size, item.name)
                    try {
                        val itemDetail = item.originDetail.ifBlank { item.origin.emptyBadge }
                        val produced = when (item.kind) {
                            InputKind.IMAGE -> listOf(processImageItem(item, outDir, config, isCancelled))
                            InputKind.PDF -> processPdfItem(
                                context = context,
                                item = item,
                                outDir = outDir,
                                config = config,
                                ocrSession = ocrSession,
                                warnings = ocrWarnings,
                                isCancelled = isCancelled,
                            )
                        }
                        produced.forEach { out ->
                            results.add(
                                out.copy(
                                    origin = item.origin,
                                    originDetail = itemDetail,
                                    sourceNames = listOf(item.name),
                                ),
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (err: Error) {
                        throw err
                    } catch (ex: Exception) {
                        errors.add("${item.name}: ${ex.message ?: ex.javaClass.simpleName}")
                    }
                }
                onProgress(inputs.size, inputs.size, "Done")
            }
        } catch (ce: CancellationException) {
            runCatching { outDir.deleteRecursively() }
            throw ce
        } finally {
            ocrSession?.close()
        }

        val effectiveInputBytes = if (results.isEmpty()) {
            inputs.sumOf { it.sizeBytes }
        } else {
            results.sumOf { it.inputBytes }
        }

        return BatchSummary(
            items = results,
            errors = errors,
            totalInputBytes = effectiveInputBytes,
            totalOutputBytes = results.sumOf { it.outputBytes },
            warnings = ocrWarnings.distinct(),
        )
    }

    private fun effectiveFilterFor(item: InputItem, config: SqueezeConfig): ScanFilter =
        if (item.scanFilter != ScanFilter.NONE) item.scanFilter else config.globalScanFilter

    private fun processImageItem(
        item: InputItem,
        outDir: File,
        config: SqueezeConfig,
        isCancelled: () -> Boolean = { false },
    ): SqueezeResultItem {
        if (isCancelled()) throw CancellationException("Batch cancelled")
        val sourceTarget = inferImageTarget(item)
        val target = if (config.target == OutputTarget.AUTO) sourceTarget else config.target
        val converting = target != sourceTarget || (target == OutputTarget.JPG && !isActuallyJpeg(item))
        val filter = effectiveFilterFor(item, config)
        val hasEdits = item.rotationDegrees != 0 ||
            !item.cropQuad.isFullFrame() ||
            filter != ScanFilter.NONE ||
            item.redactions.isNotEmpty() ||
            config.watermarkText.isNotBlank()
        val ext = extensionFor(target)
        val mime = mimeFor(target)
        val stem = applyMinSuffix(safeStemFromName(item.name, "image"), config.appendMinSuffix)
        val dest = uniqueFile(outDir, "$stem.$ext")

        val trueInputSize = item.stagedFile.length()
        val decoded = decodeTransformedBitmap(
            file = item.stagedFile,
            maxDim = config.maxDim,
            userRotationDegrees = item.rotationDegrees,
            cropQuad = item.cropQuad,
            scanFilter = filter,
            redactions = item.redactions,
        ) ?: error("Could not decode image")

        val watermarked = applyWatermarkToBitmapIfNeeded(decoded, config.watermarkText)
        try {
            val (encodedBytes, note) = encodeImageWithConfig(watermarked, target, config, isCancelled)
            if (!converting && !hasEdits && encodedBytes.size.toLong() >= trueInputSize) {
                item.stagedFile.copyTo(dest, overwrite = true)
                return SqueezeResultItem(
                    outputFile = dest,
                    sourceFile = item.stagedFile,
                    displayName = dest.name,
                    mimeType = item.mimeType,
                    inputBytes = trueInputSize,
                    outputBytes = trueInputSize,
                    note = "kept original",
                )
            }
            dest.writeBytes(encodedBytes)
            if (config.keepExif && (target == OutputTarget.JPG || target == OutputTarget.WEBP)) {
                copySafeExif(item.stagedFile, dest)
            }
            val finalSize = dest.length()
            val finalNote = when {
                filter != ScanFilter.NONE -> "${filter.label}, $note"
                hasEdits -> "edited, $note"
                else -> note
            }
            return SqueezeResultItem(
                outputFile = dest,
                sourceFile = if (item.rotationDegrees == 0 && item.cropQuad.isFullFrame() && item.redactions.isEmpty()) item.stagedFile else null,
                displayName = dest.name,
                mimeType = mime,
                inputBytes = trueInputSize,
                outputBytes = finalSize,
                note = finalNote,
            )
        } finally {
            if (watermarked !== decoded) watermarked.recycle()
            decoded.recycle()
        }
    }

    private fun copySafeExif(srcFile: File, destFile: File) {
        runCatching {
            val srcExif = ExifInterface(srcFile)
            val dstExif = ExifInterface(destFile)
            for (tag in PRESERVED_EXIF_TAGS) {
                val value = srcExif.getAttribute(tag)
                if (value != null) {
                    dstExif.setAttribute(tag, value)
                }
            }
            dstExif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            dstExif.saveAttributes()
        }
    }

    private fun processPdfItem(
        context: Context,
        item: InputItem,
        outDir: File,
        config: SqueezeConfig,
        ocrSession: OcrSession? = null,
        warnings: MutableList<String>? = null,
        isCancelled: () -> Boolean = { false },
    ): List<SqueezeResultItem> {
        if (isCancelled()) throw CancellationException("Batch cancelled")
        val stem = applyMinSuffix(safeStemFromName(item.name, "document"), config.appendMinSuffix)
        val outPwd = config.outputPdfPassword.takeIf { it.isNotEmpty() }
        if (config.target == OutputTarget.AUTO) {
            if (config.pdfSplitMode == PdfSplitMode.PER_PAGE && !config.flattenPdf) {
                return PdfBoxOptimizer.splitPdf(
                    context = context,
                    srcFile = item.stagedFile,
                    password = item.pdfPassword,
                    outputPassword = outPwd,
                    stem = stem,
                    pageRangeSpec = config.pageRangeSpec,
                    maxDim = config.maxDim,
                    quality = config.quality,
                    watermarkText = config.watermarkText,
                    outDir = outDir,
                    isCancelled = isCancelled,
                )
            }
            if (config.pdfSplitMode == PdfSplitMode.UNDER_CAP && !config.flattenPdf) {
                return PdfBoxOptimizer.splitPdfUnderBudget(
                    context = context,
                    srcFile = item.stagedFile,
                    password = item.pdfPassword,
                    outputPassword = outPwd,
                    stem = stem,
                    pageRangeSpec = config.pageRangeSpec,
                    maxDim = config.maxDim,
                    quality = config.quality,
                    maxChunkBytes = config.targetMaxBytes ?: 2_000_000L,
                    watermarkText = config.watermarkText,
                    outDir = outDir,
                    isCancelled = isCancelled,
                )
            }
            val dest = uniqueFile(outDir, "$stem.pdf")
            return listOf(
                buildCombinedPdf(
                    context = context,
                    inputs = listOf(item),
                    dest = dest,
                    config = config,
                    ocrSession = ocrSession,
                    warnings = warnings,
                    isCancelled = isCancelled,
                ),
            )
        }

        // Export selected PDF pages to chosen image format (JPG / WebP / PNG)
        val ext = extensionFor(config.target)
        val mime = mimeFor(config.target)
        val results = mutableListOf<SqueezeResultItem>()
        val unlockedTemp = if (item.pdfPassword != null) {
            PdfBoxOptimizer.createUnlockedTempPdf(context, item.stagedFile, item.pdfPassword)
        } else {
            null
        }
        val renderFile = unlockedTemp ?: item.stagedFile

        try {
            ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val total = renderer.pageCount
                    val selected = PageRangeParser.parse(config.pageRangeSpec, total)
                    val pad = max(3, total.toString().length)
                    selected.forEachIndexed { pos, pageIdx ->
                        if (isCancelled()) throw CancellationException("Batch cancelled")
                        val rendered = renderPdfPage(renderer, pageIdx, config.maxDim ?: 1600)
                        val filtered = if (config.globalScanFilter != ScanFilter.NONE) {
                            DocumentScanner.applyScanFilter(rendered, config.globalScanFilter).also {
                                if (it !== rendered) rendered.recycle()
                            }
                        } else {
                            rendered
                        }
                        val bitmap = applyWatermarkToBitmapIfNeeded(filtered, config.watermarkText).also {
                            if (it !== filtered) filtered.recycle()
                        }
                        try {
                            val pageName = "${stem}_p${(pageIdx + 1).toString().padStart(pad, '0')}.$ext"
                            val dest = uniqueFile(outDir, pageName)
                            val (bytes, note) = encodeImageWithConfig(bitmap, config.target, config, isCancelled)
                            dest.writeBytes(bytes)
                            results.add(
                                SqueezeResultItem(
                                    outputFile = dest,
                                    sourceFile = null,
                                    displayName = dest.name,
                                    mimeType = mime,
                                    inputBytes = if (pos == 0) item.sizeBytes else 0L,
                                    outputBytes = bytes.size.toLong(),
                                    note = "page ${pageIdx + 1}/$total, $note",
                                ),
                            )
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        } finally {
            unlockedTemp?.delete()
        }
        return results
    }

    private fun buildCombinedPdf(
        context: Context,
        inputs: List<InputItem>,
        dest: File,
        config: SqueezeConfig,
        ocrSession: OcrSession? = null,
        warnings: MutableList<String>? = null,
        isCancelled: () -> Boolean = { false },
    ): SqueezeResultItem {
        if (isCancelled()) throw CancellationException("Batch cancelled")
        val singlePdf = inputs.size == 1 && inputs.first().kind == InputKind.PDF
        val totalInputBytes = inputs.sumOf { it.sizeBytes }
        val hasPageFilter = config.pageRangeSpec.isNotBlank()
        val wasLocked = singlePdf && inputs.first().pdfPassword != null
        val outPwd = config.outputPdfPassword.takeIf { it.isNotEmpty() }
        val hasWatermark = config.watermarkText.isNotBlank()

        val finalBytes: ByteArray
        val note: String

        if (!config.flattenPdf && inputs.any { it.kind == InputKind.PDF }) {
            finalBytes = if (singlePdf) {
                val first = inputs.first()
                PdfBoxOptimizer.compressPdfPreservingText(
                    context = context,
                    srcFile = first.stagedFile,
                    password = first.pdfPassword,
                    outputPassword = outPwd,
                    pageRangeSpec = config.pageRangeSpec,
                    maxDim = config.maxDim,
                    quality = config.quality,
                    targetMaxBytes = config.targetMaxBytes,
                    searchablePdf = config.searchablePdf,
                    watermarkText = config.watermarkText,
                    ocrSession = ocrSession,
                    warnings = warnings,
                    isCancelled = isCancelled,
                )
            } else {
                PdfBoxOptimizer.mergePreservingPdfText(
                    context = context,
                    inputs = inputs,
                    outputPassword = outPwd,
                    pageRangeSpec = config.pageRangeSpec,
                    maxDim = config.maxDim,
                    quality = config.quality,
                    targetMaxBytes = config.targetMaxBytes,
                    searchablePdf = config.searchablePdf,
                    watermarkText = config.watermarkText,
                    ocrSession = ocrSession,
                    warnings = warnings,
                    isCancelled = isCancelled,
                    decodeImageForPdf = { item, maxDim ->
                        if (isCancelled()) throw CancellationException("Batch cancelled")
                        decodeTransformedBitmap(
                            item.stagedFile,
                            maxDim,
                            item.rotationDegrees,
                            item.cropQuad,
                            effectiveFilterFor(item, config),
                            item.redactions,
                        ) ?: error("Could not decode ${item.name}")
                    },
                )
            }
            note = buildString {
                if (wasLocked) append("unlocked, ")
                if (outPwd != null) append("protected, ")
                if (config.searchablePdf) append("OCR, ")
                if (hasWatermark) append("watermarked, ")
                append("text-safe, q=${config.quality}")
            }
        } else {
            val (rawRasterPdf, rasterNote) = buildFlattenedPdfWithBudget(
                context = context,
                inputs = inputs,
                config = config,
                ocrSession = ocrSession,
                warnings = warnings,
                isCancelled = isCancelled,
            )
            finalBytes = if (outPwd != null) {
                PdfBoxOptimizer.protectPdfBytes(context, rawRasterPdf, outPwd)
            } else {
                rawRasterPdf
            }
            note = buildString {
                if (outPwd != null) append("protected, ")
                if (config.searchablePdf) append("OCR, ")
                if (hasWatermark) append("watermarked, ")
                append(rasterNote)
            }
        }

        if (singlePdf && !hasPageFilter && !wasLocked && outPwd == null && !hasWatermark &&
            !config.searchablePdf && finalBytes.size.toLong() >= totalInputBytes
        ) {
            inputs.first().stagedFile.copyTo(dest, overwrite = true)
            return SqueezeResultItem(
                outputFile = dest,
                sourceFile = inputs.first().stagedFile,
                displayName = dest.name,
                mimeType = "application/pdf",
                inputBytes = totalInputBytes,
                outputBytes = totalInputBytes,
                note = "kept original",
            )
        }

        dest.writeBytes(finalBytes)
        return SqueezeResultItem(
            outputFile = dest,
            sourceFile = if (singlePdf && !wasLocked && outPwd == null) inputs.first().stagedFile else null,
            displayName = dest.name,
            mimeType = "application/pdf",
            inputBytes = totalInputBytes,
            outputBytes = finalBytes.size.toLong(),
            note = note,
        )
    }

    private fun buildFlattenedPdfWithBudget(
        context: Context,
        inputs: List<InputItem>,
        config: SqueezeConfig,
        ocrSession: OcrSession? = null,
        warnings: MutableList<String>? = null,
        isCancelled: () -> Boolean = { false },
    ): Pair<ByteArray, String> {
        if (isCancelled()) throw CancellationException("Batch cancelled")
        val baseDim = config.maxDim ?: 1600
        val budget = config.targetMaxBytes

        // Run OCR once on full-resolution/baseDim pages so quality search never repeats ML Kit calls
        val ocrWordsPerPage: List<List<OcrWordBox>>? = if (config.searchablePdf) {
            val ocrBitmaps = prepareRasterBitmaps(context, inputs, config, baseDim, isCancelled)
            try {
                ocrBitmaps.mapIndexed { idx, bmp ->
                    if (isCancelled()) throw CancellationException("Batch cancelled")
                    val ocr = OcrProcessor.recognizeBitmapBlocking(bmp, ocrSession, isCancelled)
                    if (ocr.failed) {
                        warnings?.add("OCR skipped on page ${idx + 1}")
                    }
                    ocr.words
                }
            } finally {
                ocrBitmaps.forEach { it.recycle() }
            }
        } else {
            null
        }

        if (budget == null) {
            val bytes = renderInputsToJpegPdfBytes(
                context = context,
                inputs = inputs,
                config = config,
                maxDim = baseDim,
                quality = config.quality,
                ocrWordsPerPage = ocrWordsPerPage,
                isCancelled = isCancelled,
            )
            return bytes to "max ${baseDim}px, q=${config.quality}"
        }

        val dimSteps = listOf(baseDim, 1400, 1100, 850, 640, 480)
            .filter { it <= baseDim || it == baseDim }
            .ifEmpty { listOf(baseDim) }
            .distinct()
        var bestBytes = ByteArray(0)
        var bestNote = ""

        for (dimCap in dimSteps) {
            if (isCancelled()) throw CancellationException("Batch cancelled")
            val pageBitmaps = prepareRasterBitmaps(context, inputs, config, dimCap, isCancelled)
            try {
                fun encodeDoc(q: Int): ByteArray {
                    if (isCancelled()) throw CancellationException("Batch cancelled")
                    val jpegPages = pageBitmaps.mapIndexed { idx, bmp ->
                        if (isCancelled()) throw CancellationException("Batch cancelled")
                        encodePageAsJpeg(bmp, q, ocrWordsPerPage?.getOrNull(idx).orEmpty())
                    }
                    return PdfJpegWriter.write(jpegPages, watermarkText = config.watermarkText)
                }

                // Quick probe at minQ to skip binary search when resolution itself exceeds cap
                val maxQ = config.quality.coerceIn(25, 95)
                val highPayload = encodeDoc(maxQ)
                if (bestBytes.isEmpty() || highPayload.size < bestBytes.size) {
                    bestBytes = highPayload
                    bestNote = "max ${dimCap}px, q=$maxQ"
                }
                if (highPayload.size <= budget) {
                    return highPayload to "max ${dimCap}px, q=$maxQ"
                }

                val lowPayload = encodeDoc(22)
                if (lowPayload.size < bestBytes.size) {
                    bestBytes = lowPayload
                    bestNote = "max ${dimCap}px, q=22"
                }
                if (lowPayload.size > budget && dimCap != dimSteps.last()) {
                    continue
                }

                val fit = SizeUtils.fitQualityWithinBudget(
                    maxBytes = budget,
                    minQ = 22,
                    maxQ = (maxQ - 1).coerceAtLeast(22),
                    encode = ::encodeDoc,
                    isCancelled = isCancelled,
                )
                if (fit.payload.size < bestBytes.size) {
                    bestBytes = fit.payload
                    bestNote = "max ${dimCap}px, q=${fit.quality}"
                }
                if (fit.fitted) {
                    return fit.payload to "max ${dimCap}px, q=${fit.quality}"
                }
            } finally {
                pageBitmaps.forEach { it.recycle() }
            }
        }
        return bestBytes to "$bestNote (best effort)"
    }

    private fun prepareRasterBitmaps(
        context: Context,
        inputs: List<InputItem>,
        config: SqueezeConfig,
        maxDim: Int,
        isCancelled: () -> Boolean = { false },
    ): List<Bitmap> {
        val bitmaps = mutableListOf<Bitmap>()
        val tempFiles = mutableListOf<File>()
        try {
            for (item in inputs) {
                if (isCancelled()) throw CancellationException("Batch cancelled")
                when (item.kind) {
                    InputKind.IMAGE -> {
                        val raw = decodeTransformedBitmap(
                            item.stagedFile,
                            maxDim,
                            item.rotationDegrees,
                            item.cropQuad,
                            effectiveFilterFor(item, config),
                            item.redactions,
                        ) ?: error("Could not decode ${item.name}")
                        val scaled = scaleBitmapIfNeeded(raw, maxDim, 1.0f)
                        if (scaled !== raw) raw.recycle()
                        bitmaps.add(scaled)
                    }

                    InputKind.PDF -> {
                        val renderFile = if (item.pdfPassword != null) {
                            PdfBoxOptimizer.createUnlockedTempPdf(context, item.stagedFile, item.pdfPassword)
                                .also(tempFiles::add)
                        } else {
                            item.stagedFile
                        }
                        ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                            PdfRenderer(pfd).use { renderer ->
                                val selected = PageRangeParser.parse(config.pageRangeSpec, renderer.pageCount)
                                for (idx in selected) {
                                    if (isCancelled()) throw CancellationException("Batch cancelled")
                                    val rendered = renderPdfPage(renderer, idx, maxDim)
                                    val filtered = if (config.globalScanFilter != ScanFilter.NONE) {
                                        DocumentScanner.applyScanFilter(rendered, config.globalScanFilter).also {
                                            if (it !== rendered) rendered.recycle()
                                        }
                                    } else {
                                        rendered
                                    }
                                    bitmaps.add(filtered)
                                }
                            }
                        }
                    }
                }
            }
            return bitmaps
        } catch (t: Throwable) {
            bitmaps.forEach { it.recycle() }
            throw t
        } finally {
            tempFiles.forEach { runCatching { it.delete() } }
        }
    }

    private fun renderInputsToJpegPdfBytes(
        context: Context,
        inputs: List<InputItem>,
        config: SqueezeConfig,
        maxDim: Int,
        quality: Int,
        ocrWordsPerPage: List<List<OcrWordBox>>? = null,
        isCancelled: () -> Boolean = { false },
    ): ByteArray {
        val pageBitmaps = prepareRasterBitmaps(context, inputs, config, maxDim, isCancelled)
        return try {
            val jpegPages = pageBitmaps.mapIndexed { idx, bmp ->
                if (isCancelled()) throw CancellationException("Batch cancelled")
                encodePageAsJpeg(bmp, quality, ocrWordsPerPage?.getOrNull(idx).orEmpty())
            }
            PdfJpegWriter.write(jpegPages, watermarkText = config.watermarkText)
        } finally {
            pageBitmaps.forEach { it.recycle() }
        }
    }

    private fun encodePageAsJpeg(
        bitmap: Bitmap,
        quality: Int,
        ocrWords: List<OcrWordBox> = emptyList(),
    ): PdfJpegPage {
        val flattened = flattenOnWhiteIfAlpha(bitmap)
        try {
            val buf = ByteArrayOutputStream()
            flattened.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 95), buf)
            return PdfJpegPage(
                jpegBytes = buf.toByteArray(),
                pixelWidth = flattened.width,
                pixelHeight = flattened.height,
                ocrWords = ocrWords,
            )
        } finally {
            if (flattened !== bitmap) flattened.recycle()
        }
    }

    private fun renderPdfPage(renderer: PdfRenderer, pageIndex: Int, maxDim: Int): Bitmap {
        renderer.openPage(pageIndex).use { page ->
            val longestPt = max(page.width, page.height).coerceAtLeast(1)
            val scale = (maxDim.toFloat() / longestPt.toFloat()).coerceIn(0.5f, 3.0f)
            val targetW = max(1, (page.width * scale).roundToInt())
            val targetH = max(1, (page.height * scale).roundToInt())
            val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bitmap
        }
    }

    private fun encodeImageWithConfig(
        src: Bitmap,
        target: OutputTarget,
        config: SqueezeConfig,
        isCancelled: () -> Boolean = { false },
    ): Pair<ByteArray, String> {
        if (isCancelled()) throw CancellationException("Batch cancelled")
        val budget = config.targetMaxBytes
        if (budget == null) {
            val scaled = scaleBitmapIfNeeded(src, config.maxDim, 1.0f)
            try {
                val bytes = compressBitmap(scaled, target, config.quality)
                val note = if (target == OutputTarget.PNG && config.quality < 95) {
                    "${PngQuantizer.maxColorsForQuality(config.quality)} colors"
                } else {
                    "q=${config.quality}"
                }
                return bytes to note
            } finally {
                if (scaled !== src) scaled.recycle()
            }
        }

        var fallbackBytes = ByteArray(0)
        var fallbackNote = ""
        for (scale in SCALE_ATTEMPTS) {
            if (isCancelled()) throw CancellationException("Batch cancelled")
            val scaled = scaleBitmapIfNeeded(src, config.maxDim, scale)
            try {
                val fit = SizeUtils.fitQualityWithinBudget(
                    maxBytes = budget,
                    minQ = 20,
                    maxQ = config.quality.coerceIn(25, 95),
                    encode = { q -> compressBitmap(scaled, target, q) },
                    isCancelled = isCancelled,
                )
                fallbackBytes = fit.payload
                fallbackNote = if (scale == 1.0f) {
                    "q=${fit.quality}"
                } else {
                    "q=${fit.quality}, ${(scale * 100).roundToInt()}%"
                }
                if (fit.fitted) {
                    return fallbackBytes to fallbackNote
                }
            } finally {
                if (scaled !== src) scaled.recycle()
            }
        }
        return fallbackBytes to "$fallbackNote (best effort)"
    }

    private fun scaleBitmapIfNeeded(src: Bitmap, maxDim: Int?, scaleFactor: Float): Bitmap {
        val (targetW, targetH) = SizeUtils.computeScaledDimensions(
            src.width,
            src.height,
            maxDim,
            scaleFactor,
        )
        if (targetW == src.width && targetH == src.height) return src
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    private fun applyRedactionsToBitmap(src: Bitmap, redactions: List<CropRect>): Bitmap {
        if (redactions.isEmpty()) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        for (raw in redactions) {
            val rect = raw.normalized()
            canvas.drawRect(
                RectF(
                    rect.left * out.width,
                    rect.top * out.height,
                    rect.right * out.width,
                    rect.bottom * out.height,
                ),
                paint,
            )
        }
        return out
    }

    private fun applyWatermarkToBitmapIfNeeded(src: Bitmap, watermarkText: String): Bitmap {
        val clean = OcrProcessor.sanitizePdfLatinText(watermarkText.trim())
        if (clean.isEmpty()) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val diag = hypot(out.width.toDouble(), out.height.toDouble()).toFloat()
        val rawSize = (min(out.width, out.height) * 0.068f).coerceIn(18f, 160f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(68, 45, 45, 45)
            textSize = rawSize
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
        }
        val textWidth = paint.measureText(clean).coerceAtLeast(1f)
        if (textWidth > diag * 0.72f) {
            paint.textSize = paint.textSize * ((diag * 0.72f) / textWidth)
        }
        canvas.save()
        canvas.translate(out.width * 0.5f, out.height * 0.5f)
        canvas.rotate(-35f)
        canvas.drawText(clean, 0f, -(paint.descent() + paint.ascent()) * 0.5f, paint)
        canvas.restore()
        return out
    }

    private fun flattenOnWhiteIfAlpha(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        return Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bitmap, 0f, 0f, null)
        }
    }

    private fun compressBitmap(bitmap: Bitmap, target: OutputTarget, quality: Int): ByteArray {
        val buf = ByteArrayOutputStream()
        when (target) {
            OutputTarget.JPG, OutputTarget.AUTO -> {
                val flattened = flattenOnWhiteIfAlpha(bitmap)
                try {
                    flattened.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(1, 100), buf)
                } finally {
                    if (flattened !== bitmap) flattened.recycle()
                }
            }

            OutputTarget.PNG -> {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, buf)
                val losslessBytes = buf.toByteArray()
                if (quality >= 95) return losslessBytes
                val quantizedBytes = PngQuantizer.quantizeBitmap(bitmap, quality)
                return if (quantizedBytes.size < losslessBytes.size) quantizedBytes else losslessBytes
            }

            OutputTarget.WEBP -> {
                val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (quality >= 100) Bitmap.CompressFormat.WEBP_LOSSLESS
                    else Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(fmt, quality.coerceIn(1, 100), buf)
            }

            OutputTarget.PDF -> error("Use buildCombinedPdf for PDF output")
        }
        return buf.toByteArray()
    }

    fun decodeTransformedBitmap(
        file: File,
        maxDim: Int?,
        userRotationDegrees: Int = 0,
        cropQuad: DocumentQuad = DocumentQuad(),
        scanFilter: ScanFilter = ScanFilter.NONE,
        redactions: List<CropRect> = emptyList(),
    ): Bitmap? {
        val orientation = runCatching {
            ExifInterface(file).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val effectiveDecodeMax = if (cropQuad.isFullFrame()) maxDim else null
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = SizeUtils.calculateInSampleSize(bounds.outWidth, bounds.outHeight, effectiveDecodeMax)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
        }
        val cleanUserRot = ((userRotationDegrees % 360) + 360) % 360
        if (cleanUserRot != 0) {
            matrix.postRotate(cleanUserRot.toFloat())
        }

        val oriented = if (!matrix.isIdentity) {
            val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
            if (rotated !== raw) raw.recycle()
            rotated
        } else {
            raw
        }

        val redacted = applyRedactionsToBitmap(oriented, redactions)
        if (redacted !== oriented) oriented.recycle()

        val warped = if (cropQuad.isFullFrame()) {
            redacted
        } else {
            val wBmp = DocumentScanner.warpQuad(redacted, cropQuad)
            if (wBmp !== redacted) redacted.recycle()
            wBmp
        }

        val scaled = scaleBitmapIfNeeded(warped, maxDim, 1.0f)
        if (scaled !== warped) warped.recycle()

        if (scanFilter == ScanFilter.NONE) return scaled
        val filtered = DocumentScanner.applyScanFilter(scaled, scanFilter)
        if (filtered !== scaled) scaled.recycle()
        return filtered
    }

    private fun applyMinSuffix(stem: String, enabled: Boolean): String {
        if (!enabled || stem.endsWith("_min")) return stem
        return "${stem}_min"
    }

    private fun safeStemFromName(name: String, fallback: String): String =
        InputStaging.sanitizeFileName(name.substringBeforeLast('.', name), fallback)
            .substringBeforeLast('.', "")
            .ifBlank { InputStaging.sanitizeFileName(name, fallback).substringBeforeLast('.') }
            .ifBlank { fallback }

    private fun isActuallyJpeg(item: InputItem): Boolean {
        val lower = item.name.lowercase()
        val mime = item.mimeType.lowercase()
        return mime == "image/jpeg" || mime == "image/jpg" ||
            lower.endsWith(".jpg") || lower.endsWith(".jpeg")
    }

    internal fun isConvertingToTarget(item: InputItem, target: OutputTarget): Boolean {
        val resolved = if (target == OutputTarget.AUTO) inferImageTarget(item) else target
        return resolved != inferImageTarget(item) || (resolved == OutputTarget.JPG && !isActuallyJpeg(item))
    }

    private fun inferImageTarget(item: InputItem): OutputTarget {
        val lower = item.name.lowercase()
        return when {
            item.mimeType.contains("png") || lower.endsWith(".png") -> OutputTarget.PNG
            item.mimeType.contains("webp") || lower.endsWith(".webp") -> OutputTarget.WEBP
            else -> OutputTarget.JPG
        }
    }

    private fun extensionFor(target: OutputTarget): String = when (target) {
        OutputTarget.JPG, OutputTarget.AUTO -> "jpg"
        OutputTarget.WEBP -> "webp"
        OutputTarget.PNG -> "png"
        OutputTarget.PDF -> "pdf"
    }

    private fun mimeFor(target: OutputTarget): String = when (target) {
        OutputTarget.JPG, OutputTarget.AUTO -> "image/jpeg"
        OutputTarget.WEBP -> "image/webp"
        OutputTarget.PNG -> "image/png"
        OutputTarget.PDF -> "application/pdf"
    }

    internal fun uniqueFile(dir: File, filename: String): File {
        val baseDir = dir.canonicalFile
        val cleanName = InputStaging.sanitizeFileName(filename, "output")
        val initial = File(baseDir, cleanName).canonicalFile
        require(initial.toPath().startsWith(baseDir.toPath())) {
            "Output path escapes target directory: $filename"
        }
        if (!initial.exists()) return initial
        val stem = cleanName.substringBeforeLast('.')
        val ext = cleanName.substringAfterLast('.', "")
        var counter = 2
        while (true) {
            val nextName = if (ext.isEmpty()) "${stem}_$counter" else "${stem}_$counter.$ext"
            val next = File(baseDir, nextName).canonicalFile
            require(next.toPath().startsWith(baseDir.toPath())) {
                "Output path escapes target directory: $nextName"
            }
            if (!next.exists()) return next
            counter++
        }
    }

    fun buildShareIntent(context: Context, results: List<SqueezeResultItem>): Intent {
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList(
            results.map { FileProvider.getUriForFile(context, authority, it.outputFile) },
        )
        val commonMime = results.map { it.mimeType }.distinct().let { types ->
            when {
                types.size == 1 -> types.first()
                types.all { it.startsWith("image/") } -> "image/*"
                else -> "*/*"
            }
        }

        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = commonMime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = commonMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun buildShareFilesIntent(context: Context, files: List<File>): Intent {
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList(files.map { FileProvider.getUriForFile(context, authority, it) })
        val mimes = files.map { file ->
            when {
                file.name.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
                file.name.endsWith(".png", ignoreCase = true) -> "image/png"
                file.name.endsWith(".webp", ignoreCase = true) -> "image/webp"
                file.name.endsWith(".zip", ignoreCase = true) -> "application/zip"
                else -> "image/jpeg"
            }
        }.distinct()
        val commonMime = when {
            mimes.size == 1 -> mimes.first()
            mimes.all { it.startsWith("image/") } -> "image/*"
            else -> "*/*"
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = commonMime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = commonMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        return intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun buildShareSingleFileIntent(context: Context, file: File, mimeType: String): Intent {
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildViewIntent(context: Context, item: SqueezeResultItem): Intent {
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, item.outputFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun saveToDownloads(context: Context, results: List<SqueezeResultItem>): Int {
        var saved = 0
        for (item in results) {
            if (saveFileToDownloads(context, item.outputFile, item.displayName, item.mimeType)) {
                saved++
            }
        }
        return saved
    }

    fun saveFileToDownloads(
        context: Context,
        file: File,
        displayName: String,
        mimeType: String,
    ): Boolean {
        if (!file.exists()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Squeeze")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val destUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(destUri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(destUri, values, null, null)
            return true
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Squeeze",
            ).apply { mkdirs() }
            val dest = uniqueFile(downloadsDir, displayName)
            FileOutputStream(dest).use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            return true
        }
    }

    fun runPdfTool(
        context: Context,
        toolKind: PdfToolKind,
        request: PdfToolRequest,
        isCancelled: () -> Boolean = { false },
        onProgress: (completed: Int, total: Int, label: String) -> Unit = { _, _, _ -> },
    ): BatchSummary {
        if (isCancelled()) throw CancellationException("Batch cancelled")
        val runId = "run_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val outDir = File(context.cacheDir, "outputs/$runId").apply { mkdirs() }

        val toolInputs = when (request) {
            is PdfToolRequest.Organize -> listOf(request.input)
            is PdfToolRequest.Merge -> request.inputs
            is PdfToolRequest.Split -> listOf(request.input)
            is PdfToolRequest.AddPageNumbers -> listOf(request.input)
            is PdfToolRequest.StampSignature -> listOf(request.input)
            is PdfToolRequest.Watermark -> listOf(request.input)
            is PdfToolRequest.Protect -> listOf(request.input)
            is PdfToolRequest.Unlock -> listOf(request.input)
            is PdfToolRequest.PdfToImages -> listOf(request.input)
        }
        val totalIn = toolInputs.sumOf { it.sizeBytes }
        val results = mutableListOf<SqueezeResultItem>()
        val errors = mutableListOf<String>()

        onProgress(0, toolInputs.size.coerceAtLeast(1), toolKind.title)
        try {
            when (request) {
                is PdfToolRequest.Organize -> {
                    val stem = safeStemFromName(
                        request.outputName.ifBlank { "${request.input.name.substringBeforeLast('.')}_organized" },
                        "organized",
                    )
                    val outFile = uniqueFile(outDir, "$stem.pdf")
                    PdfBoxOptimizer.organizePdf(
                        context = context,
                        srcFile = request.input.stagedFile,
                        password = request.input.pdfPassword,
                        outputPassword = request.outputPassword.takeIf { it.isNotEmpty() },
                        edits = request.edits,
                        watermarkText = request.watermarkText,
                        pageNumbers = request.pageNumbers,
                        outFile = outFile,
                        isCancelled = isCancelled,
                    )
                    val rotatedCount = request.edits.count { PdfGeometryHelper.normalizeRotation(it.extraRotationDegrees) != 0 }
                    val note = buildString {
                        append("${request.edits.size} pages")
                        if (rotatedCount > 0) append(", $rotatedCount rotated")
                        if (request.pageNumbers != null) append(", numbered")
                        if (request.watermarkText.isNotBlank()) append(", watermarked")
                        if (request.outputPassword.isNotEmpty()) append(", protected")
                    }
                    results.add(
                        SqueezeResultItem(
                            outputFile = outFile,
                            displayName = outFile.name,
                            mimeType = "application/pdf",
                            inputBytes = totalIn,
                            outputBytes = outFile.length(),
                            note = note,
                        ),
                    )
                }

                is PdfToolRequest.Merge -> {
                    val stem = safeStemFromName(
                        request.outputName.ifBlank { "merged_${request.inputs.size}_files" },
                        "merged_bundle",
                    )
                    val outFile = uniqueFile(outDir, "$stem.pdf")
                    val bytes = PdfBoxOptimizer.mergePreservingPdfText(
                        context = context,
                        inputs = request.inputs,
                        outputPassword = request.outputPassword.takeIf { it.isNotEmpty() },
                        pageRangeSpec = "",
                        maxDim = null,
                        quality = 92,
                        targetMaxBytes = null,
                        searchablePdf = false,
                        watermarkText = request.watermarkText,
                        compressImages = false,
                        isCancelled = isCancelled,
                    ) { item, maxDim ->
                        if (isCancelled()) throw CancellationException("Batch cancelled")
                        decodeTransformedBitmap(
                            file = item.stagedFile,
                            maxDim = maxDim,
                            userRotationDegrees = item.rotationDegrees,
                            cropQuad = item.cropQuad,
                            scanFilter = item.scanFilter,
                            redactions = item.redactions,
                        ) ?: error("Could not decode ${item.name}")
                    }
                    outFile.writeBytes(bytes)
                    results.add(
                        SqueezeResultItem(
                            outputFile = outFile,
                            displayName = outFile.name,
                            mimeType = "application/pdf",
                            inputBytes = totalIn,
                            outputBytes = outFile.length(),
                            note = buildString {
                                append("merged ${request.inputs.size} items")
                                if (request.watermarkText.isNotBlank()) append(", watermarked")
                                if (request.outputPassword.isNotEmpty()) append(", protected")
                            },
                        ),
                    )
                }

                is PdfToolRequest.Split -> {
                    val stem = safeStemFromName(request.input.name, "document")
                    val outPwd = request.outputPassword.takeIf { it.isNotEmpty() }
                    when (request.mode) {
                        PdfSplitMode.PER_PAGE -> {
                            results.addAll(
                                PdfBoxOptimizer.splitPdf(
                                    context = context,
                                    srcFile = request.input.stagedFile,
                                    password = request.input.pdfPassword,
                                    outputPassword = outPwd,
                                    stem = stem,
                                    pageRangeSpec = request.pageRangeSpec,
                                    maxDim = null,
                                    quality = 90,
                                    watermarkText = request.watermarkText,
                                    outDir = outDir,
                                    preserveOriginalQuality = true,
                                    isCancelled = isCancelled,
                                ),
                            )
                        }

                        PdfSplitMode.UNDER_CAP -> {
                            results.addAll(
                                PdfBoxOptimizer.splitPdfUnderBudget(
                                    context = context,
                                    srcFile = request.input.stagedFile,
                                    password = request.input.pdfPassword,
                                    outputPassword = outPwd,
                                    stem = stem,
                                    pageRangeSpec = request.pageRangeSpec,
                                    maxDim = null,
                                    quality = 90,
                                    maxChunkBytes = request.maxChunkBytes,
                                    watermarkText = request.watermarkText,
                                    outDir = outDir,
                                    preserveOriginalQuality = true,
                                    isCancelled = isCancelled,
                                ),
                            )
                        }

                        PdfSplitMode.OFF -> {
                            val totalPages = PdfBoxOptimizer.countPages(
                                context,
                                request.input.stagedFile,
                                request.input.pdfPassword,
                            )
                            val edits = PageRangeParser.parse(request.pageRangeSpec, totalPages)
                                .map { PdfPageEdit(it) }
                            val outFile = uniqueFile(outDir, "${stem}_extract.pdf")
                            PdfBoxOptimizer.organizePdf(
                                context = context,
                                srcFile = request.input.stagedFile,
                                password = request.input.pdfPassword,
                                outputPassword = outPwd,
                                edits = edits,
                                watermarkText = request.watermarkText,
                                outFile = outFile,
                                isCancelled = isCancelled,
                            )
                            results.add(
                                SqueezeResultItem(
                                    outputFile = outFile,
                                    displayName = outFile.name,
                                    mimeType = "application/pdf",
                                    inputBytes = totalIn,
                                    outputBytes = outFile.length(),
                                    note = "extracted ${edits.size} pages",
                                ),
                            )
                        }
                    }
                }

                is PdfToolRequest.AddPageNumbers -> {
                    val stem = safeStemFromName(request.input.name, "document")
                    val outFile = uniqueFile(outDir, "${stem}_numbered.pdf")
                    PdfBoxOptimizer.addPageNumbersPdf(
                        context = context,
                        srcFile = request.input.stagedFile,
                        password = request.input.pdfPassword,
                        outputPassword = request.outputPassword.takeIf { it.isNotEmpty() },
                        config = request.config,
                        pageRangeSpec = request.pageRangeSpec,
                        outFile = outFile,
                        isCancelled = isCancelled,
                    )
                    results.add(
                        SqueezeResultItem(
                            outputFile = outFile,
                            displayName = outFile.name,
                            mimeType = "application/pdf",
                            inputBytes = totalIn,
                            outputBytes = outFile.length(),
                            note = "${request.config.position.label}, ${request.config.format.label}",
                        ),
                    )
                }

                is PdfToolRequest.StampSignature -> {
                    val stem = safeStemFromName(request.input.name, "document")
                    val outFile = uniqueFile(outDir, "${stem}_signed.pdf")
                    PdfBoxOptimizer.stampSignaturePdf(
                        context = context,
                        srcFile = request.input.stagedFile,
                        password = request.input.pdfPassword,
                        outputPassword = request.outputPassword.takeIf { it.isNotEmpty() },
                        stamp = request.stamp,
                        outFile = outFile,
                        isCancelled = isCancelled,
                    )
                    val targetNote = request.stamp.pageIndices?.let { "${it.size} page(s)" } ?: "all pages"
                    results.add(
                        SqueezeResultItem(
                            outputFile = outFile,
                            displayName = outFile.name,
                            mimeType = "application/pdf",
                            inputBytes = totalIn,
                            outputBytes = outFile.length(),
                            note = "signed ($targetNote)",
                        ),
                    )
                }

                is PdfToolRequest.Watermark -> {
                    val stem = safeStemFromName(request.input.name, "document")
                    val outFile = uniqueFile(outDir, "${stem}_watermarked.pdf")
                    PdfBoxOptimizer.watermarkPdf(
                        context = context,
                        srcFile = request.input.stagedFile,
                        password = request.input.pdfPassword,
                        outputPassword = request.outputPassword.takeIf { it.isNotEmpty() },
                        watermarkText = request.watermarkText,
                        pageRangeSpec = request.pageRangeSpec,
                        outFile = outFile,
                        isCancelled = isCancelled,
                    )
                    results.add(
                        SqueezeResultItem(
                            outputFile = outFile,
                            displayName = outFile.name,
                            mimeType = "application/pdf",
                            inputBytes = totalIn,
                            outputBytes = outFile.length(),
                            note = "watermark: ${request.watermarkText.trim().take(24)}",
                        ),
                    )
                }

                is PdfToolRequest.Protect -> {
                    val stem = safeStemFromName(request.input.name, "document")
                    val outFile = uniqueFile(outDir, "${stem}_protected.pdf")
                    PdfBoxOptimizer.protectPdf(
                        context = context,
                        srcFile = request.input.stagedFile,
                        sourcePassword = request.input.pdfPassword,
                        outputPassword = request.outputPassword,
                        outFile = outFile,
                    )
                    results.add(
                        SqueezeResultItem(
                            outputFile = outFile,
                            displayName = outFile.name,
                            mimeType = "application/pdf",
                            inputBytes = totalIn,
                            outputBytes = outFile.length(),
                            note = "128-bit password protected",
                        ),
                    )
                }

                is PdfToolRequest.Unlock -> {
                    val pwd = request.input.pdfPassword ?: error("Enter the PDF password first")
                    val stem = safeStemFromName(request.input.name, "document")
                    val outFile = uniqueFile(outDir, "${stem}_unlocked.pdf")
                    PdfBoxOptimizer.unlockPdf(
                        context = context,
                        srcFile = request.input.stagedFile,
                        password = pwd,
                        outFile = outFile,
                    )
                    results.add(
                        SqueezeResultItem(
                            outputFile = outFile,
                            displayName = outFile.name,
                            mimeType = "application/pdf",
                            inputBytes = totalIn,
                            outputBytes = outFile.length(),
                            note = "password removed",
                        ),
                    )
                }

                is PdfToolRequest.PdfToImages -> {
                    val cfg = SqueezeConfig(
                        target = request.target,
                        quality = request.quality,
                        maxDim = request.maxDim,
                        pageRangeSpec = request.pageRangeSpec,
                        appendMinSuffix = false,
                    )
                    results.addAll(
                        processPdfItem(
                            context = context,
                            item = request.input,
                            outDir = outDir,
                            config = cfg,
                            isCancelled = isCancelled,
                        ),
                    )
                }
            }
        } catch (ce: CancellationException) {
            runCatching { outDir.deleteRecursively() }
            throw ce
        } catch (err: Error) {
            throw err
        } catch (ex: Exception) {
            errors.add("${toolKind.title}: ${ex.message ?: ex.javaClass.simpleName}")
        }

        val origin = InputOriginResolver.resolveOrigin(toolInputs)
        val sourceNames = toolInputs.map { it.name }
        for (i in results.indices) {
            results[i] = results[i].copy(
                origin = origin,
                originDetail = toolKind.badge,
                sourceNames = sourceNames,
            )
        }
        onProgress(toolInputs.size.coerceAtLeast(1), toolInputs.size.coerceAtLeast(1), "Done")

        val effIn = if (results.isEmpty()) totalIn else results.sumOf { it.inputBytes }
        return BatchSummary(
            items = results,
            errors = errors,
            totalInputBytes = effIn,
            totalOutputBytes = results.sumOf { it.outputBytes },
        )
    }
}
