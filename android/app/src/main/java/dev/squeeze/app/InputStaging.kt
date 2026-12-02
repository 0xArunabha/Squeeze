package dev.squeeze.app

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

sealed class StageResult {
    data class Accepted(val item: InputItem) : StageResult()
    data class Rejected(val fileName: String, val reason: String) : StageResult()
}

object InputStaging {
    private const val INPUTS_DIR = "inputs"
    private const val MIN_FREE_SPACE_BYTES = 16L * 1024L * 1024L
    private val captureSeq = AtomicInteger(0)

    private val SUPPORTED_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp")

    fun createCameraCaptureFile(context: Context): File {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val seq = captureSeq.incrementAndGet()
        return File(dir, "scan_${stamp}_$seq.jpg")
    }

    fun sanitizeFileName(rawName: String, fallbackPrefix: String = "file"): String {
        val base = rawName.substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .trimStart('.')
        val cleaned = base
            .replace("\u0000", "")
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}._ -]"), "_")
            .replace(Regex("[\\u0001-\\u001F\\u007F]"), "_")
            .replace(Regex("_{2,}"), "_")
            .trim('_', ' ', '.')
            .take(120)
            .trim('_', ' ', '.')
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            "${fallbackPrefix}_${System.currentTimeMillis()}"
        } else {
            cleaned
        }
    }

    fun sanitizeDisplayName(rawName: String, isPdf: Boolean, mime: String): String {
        val safe = sanitizeFileName(rawName)
        return ensureExtension(safe, isPdf, mime)
    }

    fun stageCapturedImage(
        context: Context,
        capturedFile: File,
        autoDetectQuad: Boolean = true,
        presetQuad: DocumentQuad? = null,
        presetFilter: ScanFilter = ScanFilter.NONE,
    ): InputItem? {
        if (!capturedFile.exists() || capturedFile.length() == 0L) return null
        val dir = File(context.cacheDir, INPUTS_DIR).apply { mkdirs() }
        val safeName = sanitizeFileName(capturedFile.name, "scan")
        val stagedFile = File(dir, "${UUID.randomUUID()}_$safeName")
        if (!capturedFile.renameTo(stagedFile)) {
            capturedFile.copyTo(stagedFile, overwrite = true)
            runCatching { capturedFile.delete() }
        }

        val detectedQuad = presetQuad ?: if (autoDetectQuad) {
            runCatching {
                SqueezeEngine.decodeTransformedBitmap(stagedFile, maxDim = 600)?.let { bmp ->
                    try {
                        val res = DocumentScanner.detectDocumentWithConfidence(bmp)
                        if (res.detected) res.quad else DocumentQuad()
                    } finally {
                        bmp.recycle()
                    }
                }
            }.getOrNull() ?: DocumentQuad()
        } else {
            DocumentQuad()
        }

        return InputItem(
            id = stagedFile.name,
            sourceUri = Uri.fromFile(stagedFile),
            stagedFile = stagedFile,
            name = safeName,
            sizeBytes = stagedFile.length(),
            mimeType = "image/jpeg",
            kind = InputKind.IMAGE,
            cropQuad = detectedQuad,
            scanFilter = presetFilter,
            origin = InputOrigin.SCANNER,
            originDetail = InputOrigin.SCANNER.emptyBadge,
        )
    }

    fun stageLocalFile(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeTypeHint: String = "",
        origin: InputOrigin = InputOrigin.LAN_DROP,
        originDetail: String = origin.emptyBadge,
        moveSource: Boolean = false,
    ): InputItem? = (stageLocalFileDetailed(
        context = context,
        sourceFile = sourceFile,
        displayName = displayName,
        mimeTypeHint = mimeTypeHint,
        origin = origin,
        originDetail = originDetail,
        moveSource = moveSource,
    ) as? StageResult.Accepted)?.item

    fun stageLocalFileDetailed(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeTypeHint: String = "",
        origin: InputOrigin = InputOrigin.LAN_DROP,
        originDetail: String = origin.emptyBadge,
        moveSource: Boolean = true,
    ): StageResult {
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            return StageResult.Rejected(displayName, "Empty or missing file")
        }
        val classification = classifyType(displayName, mimeTypeHint)
        if (classification.rejectionReason != null) {
            return StageResult.Rejected(sanitizeFileName(displayName), classification.rejectionReason)
        }

        val ensuredName = sanitizeDisplayName(displayName, classification.isPdf, classification.effectiveMime)
        val dir = File(context.cacheDir, INPUTS_DIR).apply { mkdirs() }
        val stagedFile = File(dir, "${UUID.randomUUID()}_$ensuredName")

        if (moveSource) {
            if (!sourceFile.renameTo(stagedFile)) {
                val freeBytes = availableCacheBytes(context)
                if (sourceFile.length() > freeBytes - MIN_FREE_SPACE_BYTES) {
                    return StageResult.Rejected(ensuredName, "Not enough free storage space")
                }
                sourceFile.copyTo(stagedFile, overwrite = true)
                runCatching { sourceFile.delete() }
            }
        } else {
            val freeBytes = availableCacheBytes(context)
            if (sourceFile.length() > freeBytes - MIN_FREE_SPACE_BYTES) {
                return StageResult.Rejected(ensuredName, "Not enough free storage space")
            }
            sourceFile.copyTo(stagedFile, overwrite = true)
        }

        val validation = validateStagedContent(context, stagedFile, classification.isPdf, classification.effectiveMime)
        if (validation.rejectionReason != null) {
            runCatching { stagedFile.delete() }
            return StageResult.Rejected(ensuredName, validation.rejectionReason)
        }

        return StageResult.Accepted(
            InputItem(
                id = stagedFile.name,
                sourceUri = Uri.fromFile(stagedFile),
                stagedFile = stagedFile,
                name = ensureExtension(sanitizeFileName(displayName), classification.isPdf, validation.verifiedMime),
                sizeBytes = stagedFile.length(),
                mimeType = validation.verifiedMime,
                kind = if (classification.isPdf) InputKind.PDF else InputKind.IMAGE,
                isPasswordLocked = validation.needsPassword,
                origin = origin,
                originDetail = originDetail,
            ),
        )
    }

    fun stageUri(
        context: Context,
        uri: Uri,
        origin: InputOrigin? = null,
    ): InputItem? = (stageUriDetailed(context, uri, origin) as? StageResult.Accepted)?.item

    fun stageUriDetailed(
        context: Context,
        uri: Uri,
        origin: InputOrigin? = null,
    ): StageResult {
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri).orEmpty().lowercase(Locale.US)
        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var declaredSize = -1L

        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        declaredSize = cursor.getLong(sizeIdx)
                    }
                }
            }
        }

        val classification = classifyType(displayName, rawMime)
        if (classification.rejectionReason != null) {
            return StageResult.Rejected(sanitizeFileName(displayName), classification.rejectionReason)
        }

        val ensuredName = sanitizeDisplayName(displayName, classification.isPdf, classification.effectiveMime)
        val availBytes = availableCacheBytes(context)
        if (availBytes <= MIN_FREE_SPACE_BYTES ||
            (declaredSize > 0L && declaredSize > availBytes - MIN_FREE_SPACE_BYTES)
        ) {
            return StageResult.Rejected(ensuredName, "Not enough free storage space")
        }

        val dir = File(context.cacheDir, INPUTS_DIR).apply { mkdirs() }
        val stagedFile = File(dir, "${UUID.randomUUID()}_$ensuredName")

        var diskFull = false
        val copied = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                val maxCopyBytes = (availBytes - MIN_FREE_SPACE_BYTES).coerceAtLeast(0L)
                var copiedBytes = 0L
                val buf = ByteArray(16_384)
                FileOutputStream(stagedFile).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        copiedBytes += n
                        if (copiedBytes > maxCopyBytes) {
                            diskFull = true
                            return@use false
                        }
                        output.write(buf, 0, n)
                    }
                }
                !diskFull
            } ?: false
        }.getOrDefault(false)

        if (!copied || !stagedFile.exists() || stagedFile.length() == 0L) {
            runCatching { stagedFile.delete() }
            val reason = if (diskFull) "Not enough free storage space" else "Could not read file"
            return StageResult.Rejected(ensuredName, reason)
        }

        val validation = validateStagedContent(context, stagedFile, classification.isPdf, classification.effectiveMime)
        if (validation.rejectionReason != null) {
            runCatching { stagedFile.delete() }
            return StageResult.Rejected(ensuredName, validation.rejectionReason)
        }

        val resolvedOrigin = origin ?: if (classification.isPdf) InputOrigin.PDF_FILES else InputOrigin.GALLERY
        val detail = if (resolvedOrigin == InputOrigin.SHARED_APP) {
            inferSharedOriginDetail(uri)
        } else {
            resolvedOrigin.emptyBadge
        }

        val finalName = ensureExtension(sanitizeFileName(displayName), classification.isPdf, validation.verifiedMime)
        return StageResult.Accepted(
            InputItem(
                id = stagedFile.name,
                sourceUri = uri,
                stagedFile = stagedFile,
                name = finalName,
                sizeBytes = stagedFile.length(),
                mimeType = validation.verifiedMime,
                kind = if (classification.isPdf) InputKind.PDF else InputKind.IMAGE,
                isPasswordLocked = validation.needsPassword,
                origin = resolvedOrigin,
                originDetail = detail,
            ),
        )
    }

    private data class TypeClassification(
        val isPdf: Boolean,
        val effectiveMime: String,
        val rejectionReason: String? = null,
    )

    private fun classifyType(displayName: String, rawMimeHint: String): TypeClassification {
        val lowerName = displayName.lowercase(Locale.US)
        val rawMime = rawMimeHint.lowercase(Locale.US).substringBefore(';').trim()
        val ext = lowerName.substringAfterLast('.', "")

        if (rawMime == "image/gif" || ext == "gif") {
            return TypeClassification(false, rawMime, "Animated GIFs are not supported")
        }
        if (rawMime == "image/svg+xml" || ext == "svg") {
            return TypeClassification(false, rawMime, "SVG vector images are not supported")
        }

        val isPdf = rawMime == "application/pdf" || ext == "pdf"
        if (isPdf) {
            return TypeClassification(isPdf = true, effectiveMime = "application/pdf")
        }

        val isSupportedImgMime = rawMime.startsWith("image/") &&
            rawMime != "image/gif" && rawMime != "image/svg+xml"
        val isSupportedImgExt = ext in SUPPORTED_IMAGE_EXTENSIONS
        if (isSupportedImgMime || isSupportedImgExt) {
            val mime = if (rawMime.isNotBlank()) rawMime else mimeForExtension(ext)
            return TypeClassification(isPdf = false, effectiveMime = mime)
        }

        return TypeClassification(false, rawMime, "Unsupported file format")
    }

    private data class ContentValidation(
        val verifiedMime: String,
        val needsPassword: Boolean = false,
        val rejectionReason: String? = null,
    )

    private fun validateStagedContent(
        context: Context,
        stagedFile: File,
        isPdf: Boolean,
        hintMime: String,
    ): ContentValidation {
        if (isPdf) {
            val hasPdfHeader = runCatching {
                stagedFile.inputStream().use { ins ->
                    val buf = ByteArray(1024)
                    val len = ins.read(buf)
                    if (len <= 0) return@use false
                    String(buf, 0, len, Charsets.US_ASCII).contains("%PDF-")
                }
            }.getOrDefault(false)
            if (!hasPdfHeader) {
                return ContentValidation(hintMime, rejectionReason = "Not a valid PDF file")
            }
            val needsPwd = PdfBoxOptimizer.needsPassword(context, stagedFile)
            return ContentValidation("application/pdf", needsPassword = needsPwd)
        }

        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(stagedFile.absolutePath, opts)
        val decodedMime = opts.outMimeType?.lowercase(Locale.US)
        if (decodedMime == "image/gif") {
            return ContentValidation(decodedMime, rejectionReason = "Animated GIFs are not supported")
        }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            return ContentValidation(hintMime, rejectionReason = "Image format cannot be decoded")
        }
        return ContentValidation(verifiedMime = decodedMime ?: hintMime)
    }

    private fun availableCacheBytes(context: Context): Long = runCatching {
        val stats = StatFs(context.cacheDir.absolutePath)
        stats.availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    fun inferSharedOriginDetail(uri: Uri): String {
        val auth = uri.authority.orEmpty().lowercase(Locale.US)
        return when {
            "whatsapp" in auth -> "WhatsApp"
            "telegram" in auth -> "Telegram"
            "docs" in auth || "drive" in auth -> "Google Drive"
            "photos" in auth || "media" in auth -> "Photos"
            "downloads" in auth -> "Downloads"
            "gmail" in auth || "mail" in auth -> "Mail"
            "externalstorage" in auth -> "Files"
            else -> "Shared App"
        }
    }

    fun deleteStagedFile(item: InputItem) {
        runCatching { item.stagedFile.delete() }
    }

    fun clearAll(context: Context) {
        for (sub in listOf(INPUTS_DIR, "outputs", "tmp", "camera")) {
            runCatching { File(context.cacheDir, sub).deleteRecursively() }
        }
    }

    fun computeCacheBytes(context: Context): Long {
        val dirs = listOf(INPUTS_DIR, "outputs", "tmp", "camera").map { File(context.cacheDir, it) }
        return dirs.sumOf { dirSize(it) }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun pruneOldStagedFiles(
        context: Context,
        maxAgeMs: Long = 2 * 60 * 60 * 1000L,
        protectedPaths: Set<String> = emptySet(),
    ) {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        for (sub in listOf(INPUTS_DIR, "tmp", "camera")) {
            val dir = File(context.cacheDir, sub)
            if (!dir.exists()) continue
            dir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff && file.absolutePath !in protectedPaths) {
                    runCatching { file.delete() }
                }
            }
        }
        val outputsDir = File(context.cacheDir, "outputs")
        if (outputsDir.exists()) {
            outputsDir.listFiles()?.forEach { entry ->
                val isProtected = entry.walkTopDown().any { it.absolutePath in protectedPaths }
                if (!isProtected && entry.lastModified() < cutoff) {
                    runCatching { entry.deleteRecursively() }
                }
            }
        }
    }

    private fun mimeForExtension(ext: String): String = when (ext) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        "heic", "heif" -> "image/heic"
        "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    private fun ensureExtension(name: String, isPdf: Boolean, mime: String): String {
        if ('.' in name && !name.endsWith('.')) return name
        val ext = when {
            isPdf -> "pdf"
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            mime.contains("heic") -> "heic"
            mime.contains("heif") -> "heif"
            mime.contains("bmp") -> "bmp"
            else -> "jpg"
        }
        return "$name.$ext"
    }
}
