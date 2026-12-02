package dev.squeeze.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CancellationException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Non-destructive PDF optimizer backed by pdfbox-android.
 * Preserves vector text, fonts, and links while downsampling/recompressing embedded images,
 * unlocking/encrypting PDFs, binary-fitting byte budgets, splitting under size caps,
 * stamping diagonal watermarks, and embedding invisible OCR layers on image-only pages.
 */
object PdfBoxOptimizer {
    @Volatile
    private var initialized = false

    fun ensureInit(context: Context) {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    initialized = true
                }
            }
        }
    }

    fun needsOcrFallback(extractedPageText: String, minAlphaNumChars: Int = 12): Boolean =
        extractedPageText.count { it.isLetterOrDigit() } < minAlphaNumChars

    fun needsPassword(context: Context, file: File): Boolean {
        ensureInit(context)
        return try {
            PDDocument.load(file).use { false }
        } catch (_: InvalidPasswordException) {
            true
        } catch (_: Exception) {
            false
        }
    }

    fun verifyPassword(context: Context, file: File, password: String): Boolean {
        ensureInit(context)
        return try {
            PDDocument.load(file, password).use { true }
        } catch (_: InvalidPasswordException) {
            false
        }
    }

    fun countPages(context: Context, file: File, password: String?): Int {
        ensureInit(context)
        return loadPdf(file, password).use { it.numberOfPages }
    }

    fun createUnlockedTempPdf(context: Context, srcFile: File, password: String): File {
        ensureInit(context)
        val tmpDir = File(context.cacheDir, "tmp").apply { mkdirs() }
        val tmpFile = File(tmpDir, "unlocked_${UUID.randomUUID()}.pdf")
        PDDocument.load(srcFile, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(tmpFile)
        }
        return tmpFile
    }

    fun protectPdfBytes(context: Context, srcBytes: ByteArray, outputPassword: String): ByteArray {
        if (outputPassword.isEmpty()) return srcBytes
        ensureInit(context)
        PDDocument.load(srcBytes).use { doc ->
            applyOutputProtection(doc, outputPassword)
            val out = ByteArrayOutputStream()
            doc.save(out)
            return out.toByteArray()
        }
    }

    private fun applyOutputProtection(doc: PDDocument, outputPassword: String?) {
        if (outputPassword.isNullOrEmpty()) return
        val policy = StandardProtectionPolicy(outputPassword, outputPassword, AccessPermission()).apply {
            encryptionKeyLength = 128
        }
        doc.protect(policy)
    }

    private fun loadPdf(file: File, password: String?): PDDocument =
        if (password != null) PDDocument.load(file, password) else PDDocument.load(file)

    private fun detectScannedPagesOcrOnce(
        context: Context,
        srcFile: File,
        password: String?,
        selectedIndices: List<Int>,
        ocrSession: OcrSession? = null,
        warnings: MutableList<String>? = null,
        isCancelled: () -> Boolean = { false },
    ): Map<Int, List<OcrWordBox>> {
        if (selectedIndices.isEmpty()) return emptyMap()
        if (isCancelled()) throw CancellationException("Cancelled by user")
        val result = HashMap<Int, List<OcrWordBox>>()
        var unlockedTemp: File? = null
        try {
            val readable = if (password != null) {
                createUnlockedTempPdf(context, srcFile, password).also { unlockedTemp = it }
            } else {
                srcFile
            }
            loadPdf(srcFile, password).use { srcDoc ->
                val stripper = PDFTextStripper()
                val indicesNeedingOcr = selectedIndices.filter { idx ->
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    stripper.startPage = idx + 1
                    stripper.endPage = idx + 1
                    val existingText = runCatching { stripper.getText(srcDoc) }.getOrDefault("")
                    needsOcrFallback(existingText)
                }
                if (indicesNeedingOcr.isEmpty()) return emptyMap()

                ParcelFileDescriptor.open(readable, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        for (idx in indicesNeedingOcr) {
                            if (isCancelled()) throw CancellationException("Cancelled by user")
                            if (idx !in 0 until renderer.pageCount) continue
                            val bmp = renderer.openPage(idx).use { page ->
                                val longest = max(page.width, page.height).coerceAtLeast(1)
                                val scale = (1400f / longest).coerceIn(0.6f, 2.5f)
                                val w = max(1, (page.width * scale).roundToInt())
                                val h = max(1, (page.height * scale).roundToInt())
                                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
                                    out.eraseColor(Color.WHITE)
                                    page.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                }
                            }
                            try {
                                val ocr = OcrProcessor.recognizeBitmapBlocking(bmp, ocrSession, isCancelled)
                                if (ocr.failed) {
                                    warnings?.add("OCR skipped on page ${idx + 1}")
                                } else if (ocr.words.isNotEmpty()) {
                                    result[idx] = ocr.words
                                }
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Error) {
            throw err
        } catch (_: Exception) {
            warnings?.add("OCR skipped on PDF page(s)")
        } finally {
            unlockedTemp?.let { runCatching { it.delete() } }
        }
        return result
    }

    fun compressPdfPreservingText(
        context: Context,
        srcFile: File,
        password: String?,
        outputPassword: String?,
        pageRangeSpec: String,
        maxDim: Int?,
        quality: Int,
        targetMaxBytes: Long?,
        searchablePdf: Boolean = false,
        watermarkText: String = "",
        ocrSession: OcrSession? = null,
        warnings: MutableList<String>? = null,
        isCancelled: () -> Boolean = { false },
    ): ByteArray {
        ensureInit(context)
        if (isCancelled()) throw CancellationException("Cancelled by user")
        val baseDim = maxDim ?: 1600
        val ownedSession = if (searchablePdf && ocrSession == null) OcrProcessor.openSession() else null
        val activeSession = ocrSession ?: ownedSession
        val cachedOcr: Map<Int, List<OcrWordBox>> = try {
            if (searchablePdf) {
                val selected = loadPdf(srcFile, password).use { doc ->
                    PageRangeParser.parse(pageRangeSpec, doc.numberOfPages)
                }
                detectScannedPagesOcrOnce(
                    context = context,
                    srcFile = srcFile,
                    password = password,
                    selectedIndices = selected,
                    ocrSession = activeSession,
                    warnings = warnings,
                    isCancelled = isCancelled,
                )
            } else {
                emptyMap()
            }
        } finally {
            ownedSession?.close()
        }

        if (isCancelled()) throw CancellationException("Cancelled by user")
        if (targetMaxBytes == null) {
            return runSinglePass(
                srcFile = srcFile,
                password = password,
                outputPassword = outputPassword,
                pageRangeSpec = pageRangeSpec,
                maxDim = baseDim,
                quality = quality,
                watermarkText = watermarkText,
                ocrWordsBySourceIndex = cachedOcr,
                isCancelled = isCancelled,
            )
        }

        val dimSteps = listOf(baseDim, 1400, 1100, 850, 640, 480)
            .filter { it <= baseDim || it == baseDim }
            .ifEmpty { listOf(baseDim) }
            .distinct()

        var bestBytes: ByteArray? = null
        val maxQ = quality.coerceIn(25, 95)

        for (dimCap in dimSteps) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            val highCandidate = runSinglePass(
                srcFile, password, outputPassword, pageRangeSpec, dimCap, maxQ, watermarkText, cachedOcr, isCancelled,
            )
            if (bestBytes == null || highCandidate.size < bestBytes.size) {
                bestBytes = highCandidate
            }
            if (highCandidate.size <= targetMaxBytes) {
                return highCandidate
            }

            val lowCandidate = runSinglePass(
                srcFile, password, outputPassword, pageRangeSpec, dimCap, 22, watermarkText, cachedOcr, isCancelled,
            )
            if (lowCandidate.size < bestBytes.size) {
                bestBytes = lowCandidate
            }
            if (lowCandidate.size > targetMaxBytes) {
                continue
            }

            val fit = SizeUtils.fitQualityWithinBudget(
                maxBytes = targetMaxBytes,
                minQ = 22,
                maxQ = (maxQ - 1).coerceAtLeast(22),
                isCancelled = isCancelled,
            ) { q ->
                runSinglePass(srcFile, password, outputPassword, pageRangeSpec, dimCap, q, watermarkText, cachedOcr, isCancelled)
            }
            if (fit.payload.size < bestBytes.size) {
                bestBytes = fit.payload
            }
            if (fit.fitted) {
                return fit.payload
            }
        }
        return bestBytes ?: srcFile.readBytes()
    }

    private fun runSinglePass(
        srcFile: File,
        password: String?,
        outputPassword: String?,
        pageRangeSpec: String,
        maxDim: Int,
        quality: Int,
        watermarkText: String = "",
        ocrWordsBySourceIndex: Map<Int, List<OcrWordBox>> = emptyMap(),
        isCancelled: () -> Boolean = { false },
    ): ByteArray {
        if (isCancelled()) throw CancellationException("Cancelled by user")
        loadPdf(srcFile, password).use { srcDoc ->
            val selectedIndices = PageRangeParser.parse(pageRangeSpec, srcDoc.numberOfPages)
            PDDocument().use { outDoc ->
                selectedIndices.forEach { srcIdx ->
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    val imported = outDoc.importPage(srcDoc.getPage(srcIdx))
                    val words = ocrWordsBySourceIndex[srcIdx].orEmpty()
                    if (words.isNotEmpty()) {
                        val box = imported.cropBox ?: imported.mediaBox
                        if (box != null) {
                            PDPageContentStream(
                                outDoc,
                                imported,
                                PDPageContentStream.AppendMode.APPEND,
                                true,
                                true,
                            ).use { cs ->
                                drawInvisibleOcrWords(cs, PDType1Font.HELVETICA, words, box.width, box.height, box.lowerLeftX, box.lowerLeftY)
                            }
                        }
                    }
                }
                optimizeDocumentImages(outDoc, maxDim, quality, isCancelled)
                if (watermarkText.isNotBlank()) {
                    stampWatermarkOnDocument(outDoc, watermarkText)
                }
                applyOutputProtection(outDoc, outputPassword)
                val out = ByteArrayOutputStream()
                outDoc.save(out)
                return out.toByteArray()
            }
        }
    }

    fun splitPdf(
        context: Context,
        srcFile: File,
        password: String?,
        outputPassword: String?,
        stem: String,
        pageRangeSpec: String,
        maxDim: Int?,
        quality: Int,
        watermarkText: String = "",
        outDir: File,
        preserveOriginalQuality: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): List<SqueezeResultItem> {
        ensureInit(context)
        val results = mutableListOf<SqueezeResultItem>()
        val origBytes = srcFile.length()

        loadPdf(srcFile, password).use { srcDoc ->
            val total = srcDoc.numberOfPages
            val selected = PageRangeParser.parse(pageRangeSpec, total)
            val pad = maxOf(3, total.toString().length)

            selected.forEachIndexed { pos, pageIdx ->
                if (isCancelled()) throw CancellationException("Cancelled by user")
                val outFile = SqueezeEngine.uniqueFile(
                    outDir,
                    "${stem}_p${String.format(Locale.US, "%0${pad}d", pageIdx + 1)}.pdf",
                )
                PDDocument().use { singleDoc ->
                    singleDoc.importPage(srcDoc.getPage(pageIdx))
                    if (!preserveOriginalQuality) {
                        optimizeDocumentImages(singleDoc, maxDim ?: 1600, quality, isCancelled)
                    }
                    if (watermarkText.isNotBlank()) {
                        stampWatermarkOnDocument(singleDoc, watermarkText)
                    }
                    applyOutputProtection(singleDoc, outputPassword)
                    singleDoc.save(outFile)
                }
                results.add(
                    SqueezeResultItem(
                        outputFile = outFile,
                        displayName = outFile.name,
                        mimeType = "application/pdf",
                        inputBytes = if (pos == 0) origBytes else 0L,
                        outputBytes = outFile.length(),
                        note = "page ${pageIdx + 1}/$total",
                    ),
                )
            }
        }
        return results
    }

    fun splitPdfUnderBudget(
        context: Context,
        srcFile: File,
        password: String?,
        outputPassword: String?,
        stem: String,
        pageRangeSpec: String,
        maxDim: Int?,
        quality: Int,
        maxChunkBytes: Long,
        watermarkText: String = "",
        alreadyOptimized: Boolean = false,
        outDir: File,
        preserveOriginalQuality: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): List<SqueezeResultItem> {
        ensureInit(context)
        val effectiveDim = maxDim ?: 1600
        val optimizeImages = !alreadyOptimized && !preserveOriginalQuality
        val origBytes = srcFile.length()
        val produced = mutableListOf<Triple<List<Int>, ByteArray, String>>()

        loadPdf(srcFile, password).use { srcDoc ->
            val total = srcDoc.numberOfPages
            val selected = PageRangeParser.parse(pageRangeSpec, total)

            val pageEstimates = selected.map { pageIdx ->
                if (isCancelled()) throw CancellationException("Cancelled by user")
                PDDocument().use { single ->
                    single.importPage(srcDoc.getPage(pageIdx))
                    if (optimizeImages) {
                        optimizeDocumentImages(single, effectiveDim, quality, isCancelled)
                    }
                    val baos = ByteArrayOutputStream()
                    single.save(baos)
                    baos.size().toLong()
                }
            }

            val plannedGroups = PdfChunkPlanner.planChunks(
                pageByteEstimates = pageEstimates,
                maxBytes = maxChunkBytes,
                containerOverheadBytes = 14_000L,
            ).map { group -> group.map { selected[it] } }

            val queue = ArrayDeque<MutableList<Int>>()
            plannedGroups.forEach { queue.addLast(it.toMutableList()) }

            while (queue.isNotEmpty()) {
                if (isCancelled()) throw CancellationException("Cancelled by user")
                val batch = queue.removeFirst()
                if (batch.isEmpty()) continue
                var bytes = buildIndicesPdf(
                    srcDoc = srcDoc,
                    indices = batch,
                    maxDim = effectiveDim,
                    quality = quality,
                    outputPassword = outputPassword,
                    watermarkText = watermarkText,
                    optimizeImages = optimizeImages,
                    isCancelled = isCancelled,
                )
                while (bytes.size > maxChunkBytes && batch.size > 1) {
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    val spilled = batch.removeAt(batch.lastIndex)
                    val nextBatch = queue.firstOrNull()
                    if (nextBatch != null) {
                        nextBatch.add(0, spilled)
                    } else {
                        queue.addFirst(mutableListOf(spilled))
                    }
                    bytes = buildIndicesPdf(
                        srcDoc = srcDoc,
                        indices = batch,
                        maxDim = effectiveDim,
                        quality = quality,
                        outputPassword = outputPassword,
                        watermarkText = watermarkText,
                        optimizeImages = optimizeImages,
                        isCancelled = isCancelled,
                    )
                }
                if (bytes.size > maxChunkBytes && batch.size == 1) {
                    bytes = compressPdfPreservingText(
                        context = context,
                        srcFile = srcFile,
                        password = password,
                        outputPassword = outputPassword,
                        pageRangeSpec = "${batch.first() + 1}",
                        maxDim = effectiveDim,
                        quality = quality,
                        targetMaxBytes = maxChunkBytes,
                        watermarkText = watermarkText,
                        isCancelled = isCancelled,
                    )
                }

                val firstPageNum = batch.first() + 1
                val lastPageNum = batch.last() + 1
                val rangeLabel = if (firstPageNum == lastPageNum) {
                    "page $firstPageNum"
                } else {
                    "pages $firstPageNum-$lastPageNum"
                }
                produced.add(Triple(batch.toList(), bytes, "$rangeLabel <= ${SizeUtils.formatSize(maxChunkBytes)}"))
            }
        }

        val totalParts = produced.size
        return produced.mapIndexed { idx, (_, bytes, note) ->
            if (isCancelled()) throw CancellationException("Cancelled by user")
            val partName = PdfChunkPlanner.formatPartFileName(stem, idx + 1, totalParts)
            val outFile = SqueezeEngine.uniqueFile(outDir, partName)
            outFile.writeBytes(bytes)
            SqueezeResultItem(
                outputFile = outFile,
                displayName = outFile.name,
                mimeType = "application/pdf",
                inputBytes = if (idx == 0) origBytes else 0L,
                outputBytes = outFile.length(),
                note = note,
            )
        }
    }

    private fun buildIndicesPdf(
        srcDoc: PDDocument,
        indices: List<Int>,
        maxDim: Int,
        quality: Int,
        outputPassword: String?,
        watermarkText: String,
        optimizeImages: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): ByteArray {
        PDDocument().use { outDoc ->
            for (idx in indices) {
                if (isCancelled()) throw CancellationException("Cancelled by user")
                outDoc.importPage(srcDoc.getPage(idx))
            }
            if (optimizeImages) {
                optimizeDocumentImages(outDoc, maxDim, quality, isCancelled)
            }
            if (watermarkText.isNotBlank()) {
                stampWatermarkOnDocument(outDoc, watermarkText)
            }
            applyOutputProtection(outDoc, outputPassword)
            val out = ByteArrayOutputStream()
            outDoc.save(out)
            return out.toByteArray()
        }
    }

    fun mergePreservingPdfText(
        context: Context,
        inputs: List<InputItem>,
        outputPassword: String?,
        pageRangeSpec: String,
        maxDim: Int?,
        quality: Int,
        targetMaxBytes: Long?,
        searchablePdf: Boolean = false,
        watermarkText: String = "",
        ocrSession: OcrSession? = null,
        warnings: MutableList<String>? = null,
        compressImages: Boolean = true,
        isCancelled: () -> Boolean = { false },
        decodeImageForPdf: (InputItem, Int?) -> Bitmap,
    ): ByteArray {
        ensureInit(context)
        if (isCancelled()) throw CancellationException("Cancelled by user")
        val baseDim = maxDim ?: 1600
        val ownedSession = if (searchablePdf && ocrSession == null) OcrProcessor.openSession() else null
        val activeSession = ocrSession ?: ownedSession

        // Cache smart OCR results once for both image inputs and non-flattened image-only PDF pages
        val cachedPdfOcr = HashMap<String, Map<Int, List<OcrWordBox>>>()
        val cachedImageOcr = HashMap<String, List<OcrWordBox>>()
        try {
            if (searchablePdf) {
                var logicalPage = 1
                for (item in inputs) {
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    when (item.kind) {
                        InputKind.PDF -> {
                            val selected = loadPdf(item.stagedFile, item.pdfPassword).use { doc ->
                                PageRangeParser.parse(pageRangeSpec, doc.numberOfPages)
                            }
                            cachedPdfOcr[item.id] = detectScannedPagesOcrOnce(
                                context = context,
                                srcFile = item.stagedFile,
                                password = item.pdfPassword,
                                selectedIndices = selected,
                                ocrSession = activeSession,
                                warnings = warnings,
                                isCancelled = isCancelled,
                            )
                            logicalPage += selected.size
                        }

                        InputKind.IMAGE -> {
                            val bmp = decodeImageForPdf(item, baseDim)
                            try {
                                val ocr = OcrProcessor.recognizeBitmapBlocking(bmp, activeSession, isCancelled)
                                if (ocr.failed) {
                                    warnings?.add("OCR skipped on page $logicalPage (${item.name})")
                                } else {
                                    cachedImageOcr[item.id] = ocr.words
                                }
                            } finally {
                                bmp.recycle()
                            }
                            logicalPage++
                        }
                    }
                }
            }
        } finally {
            ownedSession?.close()
        }

        if (isCancelled()) throw CancellationException("Cancelled by user")
        if (targetMaxBytes == null) {
            return buildMixedPdfPass(
                inputs, outputPassword, pageRangeSpec, if (compressImages) baseDim else Int.MAX_VALUE, quality,
                watermarkText, cachedPdfOcr, cachedImageOcr, compressImages, isCancelled, decodeImageForPdf,
            )
        }

        val dimSteps = listOf(baseDim, 1400, 1100, 850, 640, 480)
            .filter { it <= baseDim || it == baseDim }
            .ifEmpty { listOf(baseDim) }
            .distinct()

        var bestBytes: ByteArray? = null
        val maxQ = quality.coerceIn(25, 95)

        for (dimCap in dimSteps) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            val highCandidate = buildMixedPdfPass(
                inputs, outputPassword, pageRangeSpec, dimCap, maxQ,
                watermarkText, cachedPdfOcr, cachedImageOcr, compressImages, isCancelled, decodeImageForPdf,
            )
            if (bestBytes == null || highCandidate.size < bestBytes.size) {
                bestBytes = highCandidate
            }
            if (highCandidate.size <= targetMaxBytes) {
                return highCandidate
            }

            val lowCandidate = buildMixedPdfPass(
                inputs, outputPassword, pageRangeSpec, dimCap, 22,
                watermarkText, cachedPdfOcr, cachedImageOcr, compressImages, isCancelled, decodeImageForPdf,
            )
            if (lowCandidate.size < bestBytes.size) {
                bestBytes = lowCandidate
            }
            if (lowCandidate.size > targetMaxBytes) {
                continue
            }

            val fit = SizeUtils.fitQualityWithinBudget(
                maxBytes = targetMaxBytes,
                minQ = 22,
                maxQ = (maxQ - 1).coerceAtLeast(22),
                isCancelled = isCancelled,
            ) { q ->
                buildMixedPdfPass(
                    inputs, outputPassword, pageRangeSpec, dimCap, q,
                    watermarkText, cachedPdfOcr, cachedImageOcr, compressImages, isCancelled, decodeImageForPdf,
                )
            }
            if (fit.payload.size < bestBytes.size) {
                bestBytes = fit.payload
            }
            if (fit.fitted) {
                return fit.payload
            }
        }
        return bestBytes ?: error("Failed to merge PDFs")
    }

    private fun buildMixedPdfPass(
        inputs: List<InputItem>,
        outputPassword: String?,
        pageRangeSpec: String,
        maxDim: Int,
        quality: Int,
        watermarkText: String,
        cachedPdfOcr: Map<String, Map<Int, List<OcrWordBox>>>,
        cachedImageOcr: Map<String, List<OcrWordBox>>,
        compressImages: Boolean = true,
        isCancelled: () -> Boolean = { false },
        decodeImageForPdf: (InputItem, Int?) -> Bitmap,
    ): ByteArray {
        val openedSrcDocs = mutableListOf<PDDocument>()
        return PDDocument().use { outDoc ->
            try {
                for (item in inputs) {
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    when (item.kind) {
                        InputKind.PDF -> {
                            val srcDoc = loadPdf(item.stagedFile, item.pdfPassword)
                            openedSrcDocs.add(srcDoc)
                            val indices = PageRangeParser.parse(pageRangeSpec, srcDoc.numberOfPages)
                            val pageMap = cachedPdfOcr[item.id].orEmpty()
                            for (idx in indices) {
                                if (isCancelled()) throw CancellationException("Cancelled by user")
                                val imported = outDoc.importPage(srcDoc.getPage(idx))
                                val words = pageMap[idx].orEmpty()
                                if (words.isNotEmpty()) {
                                    val box = imported.cropBox ?: imported.mediaBox
                                    if (box != null) {
                                        PDPageContentStream(
                                            outDoc,
                                            imported,
                                            PDPageContentStream.AppendMode.APPEND,
                                            true,
                                            true,
                                        ).use { cs ->
                                            drawInvisibleOcrWords(
                                                cs, PDType1Font.HELVETICA, words,
                                                box.width, box.height, box.lowerLeftX, box.lowerLeftY,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        InputKind.IMAGE -> {
                            val reqDim = if (compressImages) maxDim else null
                            val bmp = decodeImageForPdf(item, reqDim)
                            try {
                                val (tw, th) = SizeUtils.computeScaledDimensions(bmp.width, bmp.height, reqDim)
                                val scaled = if (tw == bmp.width && th == bmp.height) {
                                    bmp
                                } else {
                                    Bitmap.createScaledBitmap(bmp, tw, th, true)
                                }
                                try {
                                    val ocrWords = cachedImageOcr[item.id].orEmpty()
                                    val jpgQ = if (compressImages) quality.coerceIn(20, 95) else 94
                                    val jpegBuf = ByteArrayOutputStream()
                                    scaled.compress(Bitmap.CompressFormat.JPEG, jpgQ, jpegBuf)
                                    val jpegBytes = jpegBuf.toByteArray()
                                    val pdImg = JPEGFactory.createFromByteArray(outDoc, jpegBytes)
                                    val ptW: Float
                                    val ptH: Float
                                    if (scaled.width >= scaled.height) {
                                        ptW = 792f
                                        ptH = 792f * (scaled.height.toFloat() / scaled.width.toFloat())
                                    } else {
                                        ptW = 595f
                                        ptH = 595f * (scaled.height.toFloat() / scaled.width.toFloat())
                                    }
                                    val page = PDPage(PDRectangle(ptW, ptH))
                                    outDoc.addPage(page)
                                    PDPageContentStream(outDoc, page).use { cs ->
                                        cs.drawImage(pdImg, 0f, 0f, ptW, ptH)
                                        if (ocrWords.isNotEmpty()) {
                                            drawInvisibleOcrWords(cs, PDType1Font.HELVETICA, ocrWords, ptW, ptH)
                                        }
                                    }
                                } finally {
                                    if (scaled !== bmp) scaled.recycle()
                                }
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
                if (compressImages) {
                    optimizeDocumentImages(outDoc, maxDim, quality, isCancelled)
                }
                if (watermarkText.isNotBlank()) {
                    stampWatermarkOnDocument(outDoc, watermarkText)
                }
                applyOutputProtection(outDoc, outputPassword)
                val out = ByteArrayOutputStream()
                outDoc.save(out)
                out.toByteArray()
            } finally {
                openedSrcDocs.forEach { runCatching { it.close() } }
            }
        }
    }

    private fun drawInvisibleOcrWords(
        cs: PDPageContentStream,
        font: PDType1Font,
        words: List<OcrWordBox>,
        ptW: Float,
        ptH: Float,
        originX: Float = 0f,
        originY: Float = 0f,
    ) {
        for (word in words) {
            val safe = OcrProcessor.sanitizePdfLatinText(word.text)
            if (safe.isEmpty()) continue
            val x = originX + word.leftNorm * ptW
            val boxW = ((word.rightNorm - word.leftNorm) * ptW).coerceAtLeast(4f)
            val boxH = ((word.bottomNorm - word.topNorm) * ptH).coerceAtLeast(5f)
            val fontSize = (boxH * 0.85f).coerceIn(5f, 72f)
            val baselineY = originY + (ptH - word.bottomNorm * ptH + boxH * 0.12f).coerceIn(2f, ptH - 2f)
            val approxW = (safe.length.coerceAtLeast(1) * 0.52f * fontSize).coerceAtLeast(1f)
            val hScale = (boxW / approxW).coerceIn(0.3f, 2.6f)

            cs.beginText()
            cs.setRenderingMode(RenderingMode.NEITHER)
            cs.setFont(font, fontSize)
            cs.setTextMatrix(Matrix(hScale, 0f, 0f, 1f, x, baselineY))
            cs.showText(safe)
            cs.endText()
        }
    }

    fun organizePdf(
        context: Context,
        srcFile: File,
        password: String?,
        outputPassword: String? = null,
        edits: List<PdfPageEdit>,
        watermarkText: String = "",
        pageNumbers: PageNumberConfig? = null,
        outFile: File,
        isCancelled: () -> Boolean = { false },
    ): File {
        ensureInit(context)
        require(edits.isNotEmpty()) { "Select at least 1 page" }
        outFile.parentFile?.mkdirs()
        loadPdf(srcFile, password).use { srcDoc ->
            val total = srcDoc.numberOfPages
            PDDocument().use { outDoc ->
                for (edit in edits) {
                    if (isCancelled()) throw CancellationException("Cancelled by user")
                    require(edit.sourcePageIndex in 0 until total) {
                        "Page ${edit.sourcePageIndex + 1} out of bounds for $total-page PDF"
                    }
                    val srcPage = srcDoc.getPage(edit.sourcePageIndex)
                    val imported = outDoc.importPage(srcPage)
                    if (edit.extraRotationDegrees != 0) {
                        imported.rotation = PdfGeometryHelper.normalizeRotation(
                            srcPage.rotation + edit.extraRotationDegrees,
                        )
                    }
                }
                if (pageNumbers != null) {
                    stampPageNumbersOnDocument(outDoc, pageNumbers, isCancelled = isCancelled)
                }
                if (watermarkText.isNotBlank()) {
                    stampWatermarkOnDocument(outDoc, watermarkText)
                }
                applyOutputProtection(outDoc, outputPassword)
                outDoc.save(outFile)
            }
        }
        return outFile
    }

    fun unlockPdf(
        context: Context,
        srcFile: File,
        password: String,
        outFile: File,
    ): File {
        ensureInit(context)
        outFile.parentFile?.mkdirs()
        PDDocument.load(srcFile, password).use { doc ->
            doc.isAllSecurityToBeRemoved = true
            doc.save(outFile)
        }
        return outFile
    }

    fun protectPdf(
        context: Context,
        srcFile: File,
        sourcePassword: String?,
        outputPassword: String,
        outFile: File,
    ): File {
        ensureInit(context)
        require(outputPassword.isNotEmpty()) { "Password must not be empty" }
        outFile.parentFile?.mkdirs()
        loadPdf(srcFile, sourcePassword).use { doc ->
            if (sourcePassword != null) {
                doc.isAllSecurityToBeRemoved = true
            }
            applyOutputProtection(doc, outputPassword)
            doc.save(outFile)
        }
        return outFile
    }

    fun addPageNumbersPdf(
        context: Context,
        srcFile: File,
        password: String?,
        outputPassword: String? = null,
        config: PageNumberConfig,
        pageRangeSpec: String = "",
        outFile: File,
        isCancelled: () -> Boolean = { false },
    ): File {
        ensureInit(context)
        outFile.parentFile?.mkdirs()
        loadPdf(srcFile, password).use { doc ->
            if (password != null) doc.isAllSecurityToBeRemoved = true
            val total = doc.numberOfPages
            val targets = PageRangeParser.parse(pageRangeSpec, total).toSet()
            stampPageNumbersOnDocument(doc, config, targetIndices = targets, isCancelled = isCancelled)
            applyOutputProtection(doc, outputPassword)
            doc.save(outFile)
        }
        return outFile
    }

    fun stampSignaturePdf(
        context: Context,
        srcFile: File,
        password: String?,
        outputPassword: String? = null,
        stamp: PdfSignatureStamp,
        outFile: File,
        isCancelled: () -> Boolean = { false },
    ): File {
        ensureInit(context)
        require(stamp.signaturePngFile.exists()) { "Signature file missing" }
        outFile.parentFile?.mkdirs()
        loadPdf(srcFile, password).use { doc ->
            if (password != null) doc.isAllSecurityToBeRemoved = true
            stampSignatureOnDocument(doc, stamp, isCancelled)
            applyOutputProtection(doc, outputPassword)
            doc.save(outFile)
        }
        return outFile
    }

    fun watermarkPdf(
        context: Context,
        srcFile: File,
        password: String?,
        outputPassword: String? = null,
        watermarkText: String,
        pageRangeSpec: String = "",
        outFile: File,
        isCancelled: () -> Boolean = { false },
    ): File {
        ensureInit(context)
        require(watermarkText.isNotBlank()) { "Watermark text must not be blank" }
        outFile.parentFile?.mkdirs()
        loadPdf(srcFile, password).use { doc ->
            if (password != null) doc.isAllSecurityToBeRemoved = true
            val targets = if (pageRangeSpec.isBlank()) {
                null
            } else {
                PageRangeParser.parse(pageRangeSpec, doc.numberOfPages).toSet()
            }
            stampWatermarkOnDocument(doc, watermarkText, targetIndices = targets, isCancelled = isCancelled)
            applyOutputProtection(doc, outputPassword)
            doc.save(outFile)
        }
        return outFile
    }

    private fun toMatrix(p: FloatArray): Matrix =
        Matrix(p[0], p[1], p[2], p[3], p[4], p[5])

    private fun stampWatermarkOnDocument(
        doc: PDDocument,
        rawWatermark: String,
        targetIndices: Set<Int>? = null,
        isCancelled: () -> Boolean = { false },
    ) {
        val clean = OcrProcessor.sanitizePdfLatinText(rawWatermark.trim())
        if (clean.isEmpty()) return
        val font = PDType1Font.HELVETICA_BOLD
        val gs = PDExtendedGraphicsState().apply {
            nonStrokingAlphaConstant = 0.22f
            strokingAlphaConstant = 0.22f
        }
        val visCos = kotlin.math.cos(Math.toRadians(35.0)).toFloat()
        val visSin = kotlin.math.sin(Math.toRadians(35.0)).toFloat()

        for (pageIdx in 0 until doc.numberOfPages) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            if (targetIndices != null && pageIdx !in targetIndices) continue
            val page = doc.getPage(pageIdx)
            val box = page.cropBox ?: page.mediaBox ?: continue
            val (visW, visH) = PdfGeometryHelper.visualDimensions(box.width, box.height, page.rotation)
            val ptW = visW.coerceAtLeast(100f)
            val ptH = visH.coerceAtLeast(100f)
            val diag = hypot(ptW.toDouble(), ptH.toDouble()).toFloat()
            val rawFontSize = (min(ptW, ptH) * 0.068f).coerceIn(18f, 48f)
            val maxFit = (diag * 0.72f) / (clean.length.coerceAtLeast(1) * 0.54f)
            val fontSize = min(rawFontSize, maxFit).coerceAtLeast(12f)
            val wmWidth = clean.length * 0.54f * fontSize
            val vx = ptW * 0.5f - (wmWidth * 0.5f) * visCos
            val vy = ptH * 0.5f - (wmWidth * 0.5f) * visSin
            val (tx, ty, angleRad) = PdfGeometryHelper.buildVisualTextOriginAndAngle(
                boxMinX = box.lowerLeftX,
                boxMinY = box.lowerLeftY,
                boxMaxX = box.upperRightX,
                boxMaxY = box.upperRightY,
                rotationDeg = page.rotation,
                vx = vx,
                vy = vy,
                extraAngleDeg = 35.0,
            )

            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.saveGraphicsState()
                cs.setGraphicsStateParameters(gs)
                cs.setNonStrokingColor(0.22f, 0.22f, 0.22f)
                cs.beginText()
                cs.setRenderingMode(RenderingMode.FILL)
                cs.setFont(font, fontSize)
                cs.setTextMatrix(Matrix.getRotateInstance(angleRad, tx, ty))
                cs.showText(clean)
                cs.endText()
                cs.restoreGraphicsState()
            }
        }
    }

    private fun stampPageNumbersOnDocument(
        doc: PDDocument,
        config: PageNumberConfig,
        targetIndices: Set<Int>? = null,
        isCancelled: () -> Boolean = { false },
    ) {
        val font = PDType1Font.HELVETICA
        val totalPages = doc.numberOfPages
        val fontSize = config.fontSizePt.coerceIn(7f, 24f)
        for (pageIdx in 0 until totalPages) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            if (targetIndices != null && pageIdx !in targetIndices) continue
            val page = doc.getPage(pageIdx)
            val box = page.cropBox ?: page.mediaBox ?: continue
            val (visW, visH) = PdfGeometryHelper.visualDimensions(box.width, box.height, page.rotation)
            val label = PdfGeometryHelper.formatPageNumber(pageIdx, totalPages, config)
            val textWidthPt = runCatching { font.getStringWidth(label) / 1000f * fontSize }
                .getOrElse { label.length * 0.52f * fontSize }
            val (vx, vy) = PdfGeometryHelper.computePageNumberVisualPosition(visW, visH, textWidthPt, config)
            val (tx, ty, angleRad) = PdfGeometryHelper.buildVisualTextOriginAndAngle(
                boxMinX = box.lowerLeftX,
                boxMinY = box.lowerLeftY,
                boxMaxX = box.upperRightX,
                boxMaxY = box.upperRightY,
                rotationDeg = page.rotation,
                vx = vx,
                vy = vy,
                extraAngleDeg = 0.0,
            )

            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.saveGraphicsState()
                cs.setNonStrokingColor(0.18f, 0.18f, 0.18f)
                cs.beginText()
                cs.setRenderingMode(RenderingMode.FILL)
                cs.setFont(font, fontSize)
                cs.setTextMatrix(Matrix.getRotateInstance(angleRad, tx, ty))
                cs.showText(label)
                cs.endText()
                cs.restoreGraphicsState()
            }
        }
    }

    private fun stampSignatureOnDocument(
        doc: PDDocument,
        stamp: PdfSignatureStamp,
        isCancelled: () -> Boolean = { false },
    ) {
        val rawBmp = BitmapFactory.decodeFile(stamp.signaturePngFile.absolutePath)
            ?: error("Could not decode signature image")
        val (tw, th) = SizeUtils.computeScaledDimensions(rawBmp.width, rawBmp.height, 900)
        val scaledBmp = if (tw == rawBmp.width && th == rawBmp.height) {
            rawBmp
        } else {
            Bitmap.createScaledBitmap(rawBmp, tw, th, true)
        }
        val targetSet = stamp.pageIndices?.toSet()
        try {
            val pdImg = LosslessFactory.createFromImage(doc, scaledBmp)
            for (pageIdx in 0 until doc.numberOfPages) {
                if (isCancelled()) throw CancellationException("Cancelled by user")
                if (targetSet != null && pageIdx !in targetSet) continue
                val page = doc.getPage(pageIdx)
                val box = page.cropBox ?: page.mediaBox ?: continue
                val (visW, visH) = PdfGeometryHelper.visualDimensions(box.width, box.height, page.rotation)
                val rect = PdfGeometryHelper.computeSignatureVisualRect(
                    visW = visW,
                    visH = visH,
                    imgWidthPx = scaledBmp.width,
                    imgHeightPx = scaledBmp.height,
                    normCenterX = stamp.normCenterX,
                    normCenterYFromTop = stamp.normCenterYFromTop,
                    normWidth = stamp.normWidth,
                )
                val matrixParams = PdfGeometryHelper.buildVisualImageTransformParams(
                    boxMinX = box.lowerLeftX,
                    boxMinY = box.lowerLeftY,
                    boxMaxX = box.upperRightX,
                    boxMaxY = box.upperRightY,
                    rotationDeg = page.rotation,
                    vx = rect.vx,
                    vy = rect.vy,
                    wPt = rect.widthPt,
                    hPt = rect.heightPt,
                )
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.drawImage(pdImg, toMatrix(matrixParams))
                    cs.restoreGraphicsState()
                }
            }
        } finally {
            if (scaledBmp !== rawBmp) scaledBmp.recycle()
            rawBmp.recycle()
        }
    }

    private fun optimizeDocumentImages(
        doc: PDDocument,
        maxDim: Int,
        quality: Int,
        isCancelled: () -> Boolean = { false },
    ) {
        val seen = HashSet<COSBase>()
        for (page in doc.pages) {
            if (isCancelled()) throw CancellationException("Cancelled by user")
            val resources = page.resources ?: continue
            val names = resources.xObjectNames?.toList().orEmpty()
            for (name in names) {
                if (isCancelled()) throw CancellationException("Cancelled by user")
                if (!resources.isImageXObject(name)) continue
                val xObj = runCatching { resources.getXObject(name) }.getOrNull() as? PDImageXObject ?: continue
                if (!seen.add(xObj.cosObject)) continue
                if (xObj.isStencil || xObj.cosObject.containsKey(COSName.SMASK)) continue
                if (xObj.width < 32 || xObj.height < 32) continue

                val origEncodedLen = xObj.cosObject.length
                val bmp = runCatching { xObj.image }.getOrNull() ?: continue
                try {
                    if (bmp.hasAlpha() && hasRealTransparency(bmp)) continue
                    val (tw, th) = SizeUtils.computeScaledDimensions(bmp.width, bmp.height, maxDim)
                    val resized = if (tw == bmp.width && th == bmp.height) {
                        bmp
                    } else {
                        Bitmap.createScaledBitmap(bmp, tw, th, true)
                    }
                    try {
                        val buf = ByteArrayOutputStream()
                        resized.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 95), buf)
                        val jpegBytes = buf.toByteArray()
                        if (origEncodedLen > 0L && jpegBytes.size.toLong() >= origEncodedLen) {
                            continue
                        }
                        val replacement = JPEGFactory.createFromByteArray(doc, jpegBytes)
                        resources.put(name, replacement)
                    } finally {
                        if (resized !== bmp) resized.recycle()
                    }
                } finally {
                    bmp.recycle()
                }
            }
        }
    }

    private fun hasRealTransparency(bmp: Bitmap): Boolean {
        val stepX = max(1, bmp.width / 32)
        val stepY = max(1, bmp.height / 32)
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                if (((bmp.getPixel(x, y) ushr 24) and 0xFF) < 250) return true
                x += stepX
            }
            y += stepY
        }
        return false
    }
}
