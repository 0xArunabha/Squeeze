package dev.squeeze.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

object InputStaging {
    private const val INPUTS_DIR = "inputs"
    private val captureSeq = AtomicInteger(0)

    fun createCameraCaptureFile(context: Context): File {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val seq = captureSeq.incrementAndGet()
        return File(dir, "scan_${stamp}_$seq.jpg")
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
        val stagedFile = File(dir, "${UUID.randomUUID()}_${capturedFile.name}")
        capturedFile.copyTo(stagedFile, overwrite = true)
        runCatching { capturedFile.delete() }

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
            name = capturedFile.name,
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
    ): InputItem? {
        if (!sourceFile.exists() || sourceFile.length() == 0L) return null
        val lowerName = displayName.lowercase()
        val rawMime = mimeTypeHint.lowercase()
        val isPdf = rawMime == "application/pdf" || lowerName.endsWith(".pdf")
        val isImg = rawMime.startsWith("image/") || lowerName.endsWith(".jpg") ||
            lowerName.endsWith(".jpeg") || lowerName.endsWith(".png") ||
            lowerName.endsWith(".webp") || lowerName.endsWith(".heic") ||
            lowerName.endsWith(".heif") || lowerName.endsWith(".bmp")
        if (!isPdf && !isImg) return null

        val effectiveMime = when {
            rawMime.isNotBlank() -> rawMime
            isPdf -> "application/pdf"
            else -> "image/*"
        }
        val ensuredName = ensureExtension(displayName, isPdf, effectiveMime)
        val safeFileName = ensuredName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = File(context.cacheDir, INPUTS_DIR).apply { mkdirs() }
        val stagedFile = File(dir, "${UUID.randomUUID()}_$safeFileName")
        sourceFile.copyTo(stagedFile, overwrite = true)
        val needsPassword = if (isPdf) PdfBoxOptimizer.needsPassword(context, stagedFile) else false

        return InputItem(
            id = stagedFile.name,
            sourceUri = Uri.fromFile(stagedFile),
            stagedFile = stagedFile,
            name = ensuredName,
            sizeBytes = stagedFile.length(),
            mimeType = effectiveMime,
            kind = if (isPdf) InputKind.PDF else InputKind.IMAGE,
            isPasswordLocked = needsPassword,
            origin = origin,
            originDetail = originDetail,
        )
    }

    fun stageUri(
        context: Context,
        uri: Uri,
        origin: InputOrigin? = null,
    ): InputItem? {
        val resolver = context.contentResolver
        val rawMime = resolver.getType(uri).orEmpty().lowercase()
        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "file"

        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    displayName = cursor.getString(nameIdx)
                }
            }
        }

        val lowerName = displayName.lowercase()
        val isPdf = rawMime == "application/pdf" || lowerName.endsWith(".pdf")
        val isImg = rawMime.startsWith("image/") || lowerName.endsWith(".jpg") ||
            lowerName.endsWith(".jpeg") || lowerName.endsWith(".png") ||
            lowerName.endsWith(".webp") || lowerName.endsWith(".heic") ||
            lowerName.endsWith(".heif") || lowerName.endsWith(".bmp")

        if (!isPdf && !isImg) return null

        val kind = if (isPdf) InputKind.PDF else InputKind.IMAGE
        val effectiveMime = when {
            rawMime.isNotBlank() -> rawMime
            isPdf -> "application/pdf"
            else -> "image/*"
        }

        val ensuredName = ensureExtension(displayName, isPdf, effectiveMime)
        val safeFileName = ensuredName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = File(context.cacheDir, INPUTS_DIR).apply { mkdirs() }
        val stagedFile = File(dir, "${UUID.randomUUID()}_$safeFileName")

        val copied = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(stagedFile).use { output ->
                    input.copyTo(output)
                }
                true
            } ?: false
        }.getOrDefault(false)

        if (!copied || !stagedFile.exists() || stagedFile.length() == 0L) {
            stagedFile.delete()
            return null
        }

        val needsPassword = if (isPdf) PdfBoxOptimizer.needsPassword(context, stagedFile) else false
        val resolvedOrigin = origin ?: if (isPdf) InputOrigin.PDF_FILES else InputOrigin.GALLERY
        val detail = if (resolvedOrigin == InputOrigin.SHARED_APP) {
            inferSharedOriginDetail(uri)
        } else {
            resolvedOrigin.emptyBadge
        }

        return InputItem(
            id = stagedFile.name,
            sourceUri = uri,
            stagedFile = stagedFile,
            name = ensuredName,
            sizeBytes = stagedFile.length(),
            mimeType = effectiveMime,
            kind = kind,
            isPasswordLocked = needsPassword,
            origin = resolvedOrigin,
            originDetail = detail,
        )
    }

    fun inferSharedOriginDetail(uri: Uri): String {
        val auth = uri.authority.orEmpty().lowercase()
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

    fun pruneOldStagedFiles(context: Context, maxAgeMs: Long = 2 * 60 * 60 * 1000L) {
        for (sub in listOf(INPUTS_DIR, "tmp", "camera")) {
            val dir = File(context.cacheDir, sub)
            if (!dir.exists()) continue
            val cutoff = System.currentTimeMillis() - maxAgeMs
            dir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private fun ensureExtension(name: String, isPdf: Boolean, mime: String): String {
        if ('.' in name && !name.endsWith('.')) return name
        val ext = when {
            isPdf -> "pdf"
            mime.contains("png") -> "png"
            mime.contains("webp") -> "webp"
            else -> "jpg"
        }
        return "$name.$ext"
    }
}
