package dev.squeeze.app

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class TransferDestination(val label: String) {
    DOWNLOADS("Downloads/Squeeze"),
    CUSTOM_FOLDER("Custom folder"),
    COMPRESS_QUEUE("Compress queue"),
}

enum class NetworkLinkKind(val label: String, val priority: Int) {
    USB_TETHER("USB Tether", 5),
    HOTSPOT("Hotspot", 4),
    WIFI("Wi-Fi", 3),
    LAN("Local LAN", 2),
}

data class NetworkEndpointInfo(
    val ip: String,
    val interfaceName: String,
    val kind: NetworkLinkKind,
)

data class ReceivedTransferEntry(
    val id: String,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val mimeType: String,
    val sha256: String,
    val destinationLabel: String,
    val destinationUri: String? = null,
    val localFile: File? = null,
    val receivedAtMs: Long = System.currentTimeMillis(),
)

data class PullableFileEntry(
    val id: String,
    val name: String,
    val relativePath: String,
    val sizeBytes: Long,
    val mimeType: String,
    val source: String,
    val sha256: String?,
    val openStream: () -> InputStream?,
)

object TransferStorage {
    const val IO_BUFFER_BYTES = 262_144 // 256 KB buffer for fast Wi-Fi/USB streaming
    private const val VERIFY_BUFFER_BYTES = 524_288
    private const val FREE_SPACE_HEADROOM_BYTES = 16L * 1024L * 1024L
    private val safDirCreateLock = Any()
    private val safFolderCache = ConcurrentHashMap<String, Uri>()

    fun findAllNetworkEndpoints(): List<NetworkEndpointInfo> {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        val found = mutableListOf<NetworkEndpointInfo>()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            val ifaceName = iface.name.lowercase(Locale.US)
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            if (isDisallowedInterface(ifaceName)) continue
            val kind = classifyInterface(ifaceName)
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    val ip = addr.hostAddress ?: continue
                    found.add(NetworkEndpointInfo(ip = ip, interfaceName = iface.name, kind = kind))
                }
            }
        }
        return found
            .sortedWith(
                compareByDescending<NetworkEndpointInfo> { it.kind.priority }
                    .thenByDescending { it.ip.startsWith("192.168.") },
            )
            .distinctBy { it.ip }
    }

    fun isDisallowedInterface(ifaceName: String): Boolean {
        val lower = ifaceName.lowercase(Locale.US)
        return lower.startsWith("tun") ||
            lower.startsWith("ppp") ||
            lower.startsWith("dummy") ||
            lower.startsWith("rmnet") ||
            lower.startsWith("ccmni") ||
            lower.startsWith("pdp")
    }

    fun classifyInterface(ifaceName: String): NetworkLinkKind {
        val lower = ifaceName.lowercase(Locale.US)
        return when {
            lower.startsWith("rndis") || lower.startsWith("usb") || lower.startsWith("ncm") ->
                NetworkLinkKind.USB_TETHER
            lower.startsWith("ap") ||
                lower.startsWith("swlan") ||
                lower.startsWith("softap") ||
                lower.startsWith("uap") ||
                lower == "wlan1" ||
                lower == "wlan2" ->
                NetworkLinkKind.HOTSPOT
            lower.startsWith("wlan") ->
                NetworkLinkKind.WIFI
            else ->
                NetworkLinkKind.LAN
        }
    }

    fun sanitizeRelativePath(rawRelativePath: String?): String {
        if (rawRelativePath.isNullOrBlank()) return ""
        val parts = rawRelativePath.replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." || it.contains(':') }) return ""
        val safeDirs = parts.dropLast(1)
            .take(6)
            .map { InputStaging.sanitizeFileName(it, "dir") }
            .filter { it.isNotBlank() && it != "." && it != ".." }
        return safeDirs.joinToString("/")
    }

    fun hasSufficientStorage(context: Context, destination: TransferDestination, requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        val path = when (destination) {
            TransferDestination.COMPRESS_QUEUE -> context.cacheDir.absolutePath
            else -> (context.getExternalFilesDir(null) ?: context.filesDir).absolutePath
        }
        val avail = runCatching { StatFs(path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        return avail > requiredBytes + FREE_SPACE_HEADROOM_BYTES
    }

    fun inferMimeType(fileName: String, rawHint: String?): String {
        val cleanHint = rawHint?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        if (cleanHint.isNotBlank() && cleanHint != "application/octet-stream") {
            return cleanHint
        }
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "zip" -> "application/zip"
            "txt" -> "text/plain"
            "json" -> "application/json"
            else -> "application/octet-stream"
        }
    }

    sealed class DirectTargetHandle {
        data class MediaStorePending(
            val uri: Uri,
            val relativeDownloadsPath: String,
        ) : DirectTargetHandle()

        data class LocalFileTarget(
            val finalFile: File,
            val stagingFile: File,
        ) : DirectTargetHandle()

        data class SafDocumentTarget(
            val docUri: Uri,
        ) : DirectTargetHandle()

        data class CachePartForStreamCopy(
            val partFile: File,
            val destination: TransferDestination,
            val customTreeUri: Uri?,
        ) : DirectTargetHandle()
    }

    data class StreamWriteOutcome(
        val success: Boolean,
        val bytesWritten: Long,
        val sha256Hex: String,
        val receivedEntry: ReceivedTransferEntry? = null,
        val tempFileForQueue: File? = null,
        val errorMessage: String? = null,
    )

    /**
     * Streams a single HTTP/1.1 request body directly into its final storage destination
     * (MediaStore Downloads, custom SAF tree folder, or Squeeze queue file) with a 256 KB buffer,
     * skipping temporary second copies completely when writing to Downloads or Custom Folder.
     */
    fun streamUploadDirectly(
        context: Context,
        destination: TransferDestination,
        customTreeUri: Uri?,
        displayName: String,
        relativePath: String?,
        mimeTypeHint: String,
        expectedBytes: Long,
        input: InputStream,
        expectedSha256: String? = null,
        onQueueFileReady: (File, String, String) -> Boolean,
    ): StreamWriteOutcome {
        val safeName = InputStaging.sanitizeFileName(displayName, "file")
        val mime = inferMimeType(safeName, mimeTypeHint)
        val safeSubdir = sanitizeRelativePath(relativePath)

        val effectiveDest = if (destination == TransferDestination.CUSTOM_FOLDER && customTreeUri == null) {
            TransferDestination.DOWNLOADS
        } else {
            destination
        }

        if (effectiveDest == TransferDestination.COMPRESS_QUEUE) {
            val tmpDir = File(context.cacheDir, "tmp").apply { mkdirs() }
            val tempFile = File(tmpDir, "lan_${UUID.randomUUID()}_$safeName")
            val copyRes = copyStreamExactly(input, FileOutputStream(tempFile), expectedBytes)
            if (!copyRes.first) {
                runCatching { tempFile.delete() }
                return StreamWriteOutcome(false, 0L, "", errorMessage = "Incomplete upload stream")
            }
            if (!expectedSha256.isNullOrBlank() && !copyRes.second.equals(expectedSha256, ignoreCase = true)) {
                runCatching { tempFile.delete() }
                return StreamWriteOutcome(false, expectedBytes, copyRes.second, errorMessage = "SHA-256 mismatch")
            }
            val queued = onQueueFileReady(tempFile, safeName, mime)
            runCatching { if (tempFile.exists()) tempFile.delete() }
            return if (queued) {
                StreamWriteOutcome(
                    success = true,
                    bytesWritten = expectedBytes,
                    sha256Hex = copyRes.second,
                    receivedEntry = ReceivedTransferEntry(
                        id = "xfer_${UUID.randomUUID()}",
                        name = safeName,
                        relativePath = safeSubdir,
                        sizeBytes = expectedBytes,
                        mimeType = mime,
                        sha256 = copyRes.second,
                        destinationLabel = TransferDestination.COMPRESS_QUEUE.label,
                    ),
                )
            } else {
                StreamWriteOutcome(false, expectedBytes, copyRes.second, errorMessage = "Unsupported or unreadable file ($safeName)")
            }
        }

        if (effectiveDest == TransferDestination.CUSTOM_FOLDER && customTreeUri != null) {
            val docUri = createSafDocument(context, customTreeUri, safeSubdir, safeName, mime)
                ?: return StreamWriteOutcome(false, 0L, "", errorMessage = "Cannot write to selected folder")
            val copyRes = runCatching {
                context.contentResolver.openOutputStream(docUri)?.use { out ->
                    copyStreamExactly(input, out, expectedBytes)
                }
            }.getOrNull()
            if (copyRes == null || !copyRes.first) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
                return StreamWriteOutcome(false, 0L, "", errorMessage = "Incomplete upload stream")
            }
            if (!expectedSha256.isNullOrBlank() && !copyRes.second.equals(expectedSha256, ignoreCase = true)) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
                return StreamWriteOutcome(false, expectedBytes, copyRes.second, errorMessage = "SHA-256 mismatch")
            }
            return StreamWriteOutcome(
                success = true,
                bytesWritten = expectedBytes,
                sha256Hex = copyRes.second,
                receivedEntry = ReceivedTransferEntry(
                    id = "xfer_${UUID.randomUUID()}",
                    name = safeName,
                    relativePath = safeSubdir,
                    sizeBytes = expectedBytes,
                    mimeType = mime,
                    sha256 = copyRes.second,
                    destinationLabel = "Custom folder",
                    destinationUri = docUri.toString(),
                ),
            )
        }

        // DOWNLOADS (MediaStore Q+ direct stream, or legacy Downloads/Squeeze file)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relDownloads = buildDownloadsRelPath(safeSubdir)
            val uri = insertPendingMediaStoreDownload(context, safeName, mime, relDownloads)
                ?: return StreamWriteOutcome(false, 0L, "", errorMessage = "Unable to allocate Downloads file")
            val copyRes = runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    copyStreamExactly(input, out, expectedBytes)
                }
            }.getOrNull()
            if (copyRes == null || !copyRes.first) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                return StreamWriteOutcome(false, 0L, "", errorMessage = "Incomplete upload stream")
            }
            if (!expectedSha256.isNullOrBlank() && !copyRes.second.equals(expectedSha256, ignoreCase = true)) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                return StreamWriteOutcome(false, expectedBytes, copyRes.second, errorMessage = "SHA-256 mismatch")
            }
            finalizeMediaStoreDownload(context, uri)
            StreamWriteOutcome(
                success = true,
                bytesWritten = expectedBytes,
                sha256Hex = copyRes.second,
                receivedEntry = ReceivedTransferEntry(
                    id = "xfer_${UUID.randomUUID()}",
                    name = safeName,
                    relativePath = safeSubdir,
                    sizeBytes = expectedBytes,
                    mimeType = mime,
                    sha256 = copyRes.second,
                    destinationLabel = relDownloads,
                    destinationUri = uri.toString(),
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            val baseDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                if (safeSubdir.isBlank()) "Squeeze" else "Squeeze/$safeSubdir",
            ).apply { mkdirs() }
            val destFile = SqueezeEngine.uniqueFile(baseDir, safeName)
            val partFile = File(baseDir, ".part_${UUID.randomUUID()}_$safeName")
            val copyRes = copyStreamExactly(input, FileOutputStream(partFile), expectedBytes)
            if (!copyRes.first) {
                runCatching { partFile.delete() }
                return StreamWriteOutcome(false, 0L, "", errorMessage = "Incomplete upload stream")
            }
            if (!expectedSha256.isNullOrBlank() && !copyRes.second.equals(expectedSha256, ignoreCase = true)) {
                runCatching { partFile.delete() }
                return StreamWriteOutcome(false, expectedBytes, copyRes.second, errorMessage = "SHA-256 mismatch")
            }
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                runCatching { partFile.delete() }
            }
            StreamWriteOutcome(
                success = true,
                bytesWritten = expectedBytes,
                sha256Hex = copyRes.second,
                receivedEntry = ReceivedTransferEntry(
                    id = "xfer_${UUID.randomUUID()}",
                    name = destFile.name,
                    relativePath = safeSubdir,
                    sizeBytes = destFile.length(),
                    mimeType = mime,
                    sha256 = copyRes.second,
                    destinationLabel = "Downloads/Squeeze",
                    localFile = destFile,
                ),
            )
        }
    }

    fun buildDownloadsRelPath(safeSubdir: String): String = if (safeSubdir.isBlank()) {
        "${Environment.DIRECTORY_DOWNLOADS}/Squeeze"
    } else {
        "${Environment.DIRECTORY_DOWNLOADS}/Squeeze/$safeSubdir"
    }

    fun insertPendingMediaStoreDownload(
        context: Context,
        displayName: String,
        mimeType: String,
        relDownloadsPath: String,
    ): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relDownloadsPath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return runCatching {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()
    }

    fun finalizeMediaStoreDownload(context: Context, uri: Uri) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val values = ContentValues().apply {
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        runCatching {
            context.contentResolver.update(uri, values, null, null)
        }
    }

    fun createSafDocument(
        context: Context,
        treeUri: Uri,
        safeSubdir: String,
        displayName: String,
        mimeType: String,
    ): Uri? {
        val resolver = context.contentResolver
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        var parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)

        if (safeSubdir.isNotBlank()) {
            for (segment in safeSubdir.split('/').filter { it.isNotBlank() }) {
                val cacheKey = "${treeUri}::$parentDocUri::$segment"
                parentDocUri = safFolderCache[cacheKey] ?: synchronized(safDirCreateLock) {
                    safFolderCache[cacheKey] ?: run {
                        val existing = findChildDocument(context, treeUri, parentDocUri, segment)
                        val created = existing ?: runCatching {
                            DocumentsContract.createDocument(
                                resolver,
                                parentDocUri,
                                DocumentsContract.Document.MIME_TYPE_DIR,
                                segment,
                            )
                        }.getOrNull()
                        if (created != null) {
                            safFolderCache[cacheKey] = created
                        }
                        created
                    }
                } ?: return null
            }
        }

        return runCatching {
            DocumentsContract.createDocument(resolver, parentDocUri, mimeType, displayName)
        }.getOrNull()
    }

    private fun findChildDocument(
        context: Context,
        treeUri: Uri,
        parentDocUri: Uri,
        targetName: String,
    ): Uri? {
        val resolver = context.contentResolver
        val parentDocId = runCatching { DocumentsContract.getDocumentId(parentDocUri) }.getOrNull() ?: return null
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        return runCatching {
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                    if (name == targetName && mime == DocumentsContract.Document.MIME_TYPE_DIR && idIdx >= 0) {
                        val childId = cursor.getString(idIdx)
                        return@use DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    }
                }
                null
            }
        }.getOrNull()
    }

    fun openRwChannelForUri(context: Context, uri: Uri): Pair<ParcelFileDescriptor, FileChannel>? {
        val pfd = runCatching { context.contentResolver.openFileDescriptor(uri, "rw") }.getOrNull()
            ?: return null
        return runCatching {
            val fos = FileOutputStream(pfd.fileDescriptor)
            pfd to fos.channel
        }.onFailure {
            runCatching { pfd.close() }
        }.getOrNull()
    }

    fun computeSha256(file: File): String = FileInputStream(file).use { computeSha256(it) }

    fun computeSha256ForUri(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { computeSha256(it) }
    }.getOrNull()

    fun computeSha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(VERIFY_BUFFER_BYTES)
        val buffered = BufferedInputStream(input, VERIFY_BUFFER_BYTES)
        while (true) {
            val n = buffered.read(buf)
            if (n <= 0) break
            digest.update(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun copyUriWithLargeBuffer(context: Context, src: File, destUri: Uri): Boolean = runCatching {
        context.contentResolver.openOutputStream(destUri)?.use { out ->
            val bos = BufferedOutputStream(out, IO_BUFFER_BYTES)
            FileInputStream(src).use { ins ->
                val buf = ByteArray(IO_BUFFER_BYTES)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    bos.write(buf, 0, n)
                }
            }
            bos.flush()
            true
        } ?: false
    }.getOrDefault(false)

    private fun copyStreamExactly(
        input: InputStream,
        rawOut: OutputStream,
        expectedBytes: Long,
    ): Pair<Boolean, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(IO_BUFFER_BYTES)
        var remaining = expectedBytes
        BufferedOutputStream(rawOut, IO_BUFFER_BYTES).use { out ->
            while (remaining > 0L) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read <= 0) return false to ""
                digest.update(buffer, 0, read)
                out.write(buffer, 0, read)
                remaining -= read
            }
            out.flush()
        }
        val hex = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
        return (remaining == 0L) to hex
    }
}
