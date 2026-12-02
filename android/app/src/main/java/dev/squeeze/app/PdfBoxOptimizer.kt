package dev.squeeze.app

import android.content.Context
import android.graphics.Bitmap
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
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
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
        } catch (_: Throwable) {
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
    ): Map<Int, List<OcrWordBox>> {
        if (selectedIndices.isEmpty()) return emptyMap()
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
                    stripper.startPage = idx + 1
                    stripper.endPage = idx + 1
                    val existingText = runCatching { stripper.getText(srcDoc) }.getOrDefault("")
                    needsOcrFallback(existingText)
                }
                if (indicesNeedingOcr.isEmpty()) return emptyMap()

                ParcelFileDescriptor.open(readable, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        for (idx in indicesNeedingOcr) {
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
                                val ocr = OcrProcessor.recognizeBitmapBlocking(bmp)
                                if (ocr.words.isNotEmpty()) {
                                    result[idx] = ocr.words
                                }
                            } finally {
                                bmp.recycle()
                            }
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Non-fatal: continue optimization even if renderer cannot open page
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
    ): ByteArray {
        ensureInit(context)
        val baseDim = maxDim ?: 1600
        val cachedOcr: Map<Int, List<OcrWordBox>> = if (searchablePdf) {
            val selected = loadPdf(srcFile, password).use { doc ->
                PageRangeParser.parse(pageRangeSpec, doc.numberOfPages)
            }
            detectScannedPagesOcrOnce(context, srcFile, password, selected)
        } else {
            emptyMap()
        }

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
            )
        }

        val dimSteps = listOf(baseDim, 1400, 1100, 850, 640, 480)
            .filter { it <= baseDim || it == baseDim }
            .ifEmpty { listOf(baseDim) }
            .distinct()

        var bestBytes: ByteArray? = null
        val maxQ = quality.coerceIn(25, 95)

        for (dimCap in dimSteps) {
            val highCandidate = runSinglePass(
                srcFile, password, outputPassword, pageRangeSpec, dimCap, maxQ, watermarkText, cachedOcr,
            )
            if (bestBytes == null || highCandidate.size < bestBytes.size) {
                bestBytes = highCandidate
            }
            if (highCandidate.size <= targetMaxBytes) {
                return highCandidate
            }

            val lowCandidate = runSinglePass(
                srcFile, password, outputPassword, pageRangeSpec, dimCap, 22, watermarkText, cachedOcr,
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
            ) { q ->
                runSinglePass(srcFile, password, outputPassword, pageRangeSpec, dimCap, q, watermarkText, cachedOcr)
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
    ): ByteArray {
        loadPdf(srcFile, password).use { srcDoc ->
            val selectedIndices = PageRangeParser.parse(pageRangeSpec, srcDoc.numberOfPages)
            PDDocument().use { outDoc ->
                selectedIndices.forEach { srcIdx ->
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
                optimizeDocumentImages(outDoc, maxDim, quality)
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
    ): List<SqueezeResultItem> {
        ensureInit(context)
        val results = mutableListOf<SqueezeResultItem>()
        val origBytes = srcFile.length()

        loadPdf(srcFile, password).use { srcDoc ->
            val total = srcDoc.numberOfPages
            val selected = PageRangeParser.parse(pageRangeSpec, total)
            val pad = maxOf(3, total.toString().length)

            selected.forEachIndexed { pos, pageIdx ->
                val outFile = File(
                    outDir,
                    "${stem}_p${String.format(Locale.US, "%0${pad}d", pageIdx + 1)}.pdf",
                )
                PDDocument().use { singleDoc ->
                    singleDoc.importPage(srcDoc.getPage(pageIdx))
                    optimizeDocumentImages(singleDoc, maxDim ?: 1600, quality)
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
    ): List<SqueezeResultItem> {
        ensureInit(context)
        val effectiveDim = maxDim ?: 1600
        val origBytes = srcFile.length()
        val produced = mutableListOf<Triple<List<Int>, ByteArray, String>>()

        loadPdf(srcFile, password).use { srcDoc ->
            val total = srcDoc.numberOfPages
            val selected = PageRangeParser.parse(pageRangeSpec, total)

            val pageEstimates = selected.map { pageIdx ->
                PDDocument().use { single ->
                    single.importPage(srcDoc.getPage(pageIdx))
                    if (!alreadyOptimized) {
                        optimizeDocumentImages(single, effectiveDim, quality)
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
                val batch = queue.removeFirst()
                if (batch.isEmpty()) continue
                var bytes = buildIndicesPdf(
                    srcDoc = srcDoc,
                    indices = batch,
                    maxDim = effectiveDim,
                    quality = quality,
                    outputPassword = outputPassword,
                    watermarkText = watermarkText,
                    optimizeImages = !alreadyOptimized,
                )
                while (bytes.size > maxChunkBytes && batch.size > 1) {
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
                        optimizeImages = !alreadyOptimized,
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
            val partName = PdfChunkPlanner.formatPartFileName(stem, idx + 1, totalParts)
            val outFile = File(outDir, partName)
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
    ): ByteArray {
        PDDocument().use { outDoc ->
            for (idx in indices) {
                outDoc.importPage(srcDoc.getPage(idx))
            }
            if (optimizeImages) {
                optimizeDocumentImages(outDoc, maxDim, quality)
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
        decodeImageForPdf: (InputItem, Int?) -> Bitmap,
    ): ByteArray {
        ensureInit(context)
        val baseDim = maxDim ?: 1600

        // Cache smart OCR results once for both image inputs and non-flattened image-only PDF pages
        val cachedPdfOcr = HashMap<String, Map<Int, List<OcrWordBox>>>()
        val cachedImageOcr = HashMap<String, List<OcrWordBox>>()
        if (searchablePdf) {
            for (item in inputs) {
                when (item.kind) {
                    InputKind.PDF -> {
                        val selected = loadPdf(item.stagedFile, item.pdfPassword).use { doc ->
                            PageRangeParser.parse(pageRangeSpec, doc.numberOfPages)
                        }
                        cachedPdfOcr[item.id] = detectScannedPagesOcrOnce(context, item.stagedFile, item.pdfPassword, selected)
                    }

                    InputKind.IMAGE -> {
                        val bmp = decodeImageForPdf(item, baseDim)
                        try {
                            cachedImageOcr[item.id] = OcrProcessor.recognizeBitmapBlocking(bmp).words
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }

        if (targetMaxBytes == null) {
            return buildMixedPdfPass(
                inputs, outputPassword, pageRangeSpec, baseDim, quality,
                watermarkText, cachedPdfOcr, cachedImageOcr, decodeImageForPdf,
            )
        }

        val dimSteps = listOf(baseDim, 1400, 1100, 850, 640, 480)
            .filter { it <= baseDim || it == baseDim }
            .ifEmpty { listOf(baseDim) }
            .distinct()

        var bestBytes: ByteArray? = null
        val maxQ = quality.coerceIn(25, 95)

        for (dimCap in dimSteps) {
            val highCandidate = buildMixedPdfPass(
                inputs, outputPassword, pageRangeSpec, dimCap, maxQ,
                watermarkText, cachedPdfOcr, cachedImageOcr, decodeImageForPdf,
            )
            if (bestBytes == null || highCandidate.size < bestBytes.size) {
                bestBytes = highCandidate
            }
            if (highCandidate.size <= targetMaxBytes) {
                return highCandidate
            }

            val lowCandidate = buildMixedPdfPass(
                inputs, outputPassword, pageRangeSpec, dimCap, 22,
                watermarkText, cachedPdfOcr, cachedImageOcr, decodeImageForPdf,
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
            ) { q ->
                buildMixedPdfPass(
                    inputs, outputPassword, pageRangeSpec, dimCap, q,
                    watermarkText, cachedPdfOcr, cachedImageOcr, decodeImageForPdf,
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
        decodeImageForPdf: (InputItem, Int?) -> Bitmap,
    ): ByteArray {
        val openedSrcDocs = mutableListOf<PDDocument>()
        return PDDocument().use { outDoc ->
            try {
                for (item in inputs) {
                    when (item.kind) {
                        InputKind.PDF -> {
                            val srcDoc = loadPdf(item.stagedFile, item.pdfPassword)
                            openedSrcDocs.add(srcDoc)
                            val indices = PageRangeParser.parse(pageRangeSpec, srcDoc.numberOfPages)
                            val pageMap = cachedPdfOcr[item.id].orEmpty()
                            for (idx in indices) {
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
                            val bmp = decodeImageForPdf(item, maxDim)
                            try {
                                val (tw, th) = SizeUtils.computeScaledDimensions(bmp.width, bmp.height, maxDim)
                                val scaled = if (tw == bmp.width && th == bmp.height) {
                                    bmp
                                } else {
                                    Bitmap.createScaledBitmap(bmp, tw, th, true)
                                }
                                try {
                                    val ocrWords = cachedImageOcr[item.id].orEmpty()
                                    val jpegBuf = ByteArrayOutputStream()
                                    scaled.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(20, 95), jpegBuf)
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
                optimizeDocumentImages(outDoc, maxDim, quality)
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

    private fun stampWatermarkOnDocument(doc: PDDocument, rawWatermark: String) {
        val clean = OcrProcessor.sanitizePdfLatinText(rawWatermark.trim())
        if (clean.isEmpty()) return
        val font = PDType1Font.HELVETICA_BOLD
        val gs = PDExtendedGraphicsState().apply {
            nonStrokingAlphaConstant = 0.22f
            strokingAlphaConstant = 0.22f
        }
        val rad = Math.toRadians(35.0)
        val cos = kotlin.math.cos(rad).toFloat()
        val sin = kotlin.math.sin(rad).toFloat()

        for (page in doc.pages) {
            val box = page.cropBox ?: page.mediaBox ?: continue
            val ptW = box.width.coerceAtLeast(100f)
            val ptH = box.height.coerceAtLeast(100f)
            val diag = hypot(ptW.toDouble(), ptH.toDouble()).toFloat()
            val rawFontSize = (min(ptW, ptH) * 0.068f).coerceIn(18f, 48f)
            val maxFit = (diag * 0.72f) / (clean.length.coerceAtLeast(1) * 0.54f)
            val fontSize = min(rawFontSize, maxFit).coerceAtLeast(12f)
            val wmWidth = clean.length * 0.54f * fontSize
            val tx = box.lowerLeftX + ptW * 0.5f - (wmWidth * 0.5f) * cos
            val ty = box.lowerLeftY + ptH * 0.5f - (wmWidth * 0.5f) * sin

            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                cs.saveGraphicsState()
                cs.setGraphicsStateParameters(gs)
                cs.setNonStrokingColor(0.22f, 0.22f, 0.22f)
                cs.beginText()
                cs.setRenderingMode(RenderingMode.FILL)
                cs.setFont(font, fontSize)
                cs.setTextMatrix(Matrix.getRotateInstance(rad, tx, ty))
                cs.showText(clean)
                cs.endText()
                cs.restoreGraphicsState()
            }
        }
    }

    private fun optimizeDocumentImages(doc: PDDocument, maxDim: Int, quality: Int) {
        val seen = HashSet<COSBase>()
        for (page in doc.pages) {
            val resources = page.resources ?: continue
            val names = resources.xObjectNames?.toList().orEmpty()
            for (name in names) {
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
