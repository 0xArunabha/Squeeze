package dev.squeeze.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class ChunkSessionInitResult(
    val sessionId: String,
    val chunkSize: Int,
    val totalChunks: Int,
    val completedChunks: List<Int>,
    val resumed: Boolean,
    val fileName: String,
    val relativePath: String,
    val destination: TransferDestination,
)

data class ChunkWriteResult(
    val ok: Boolean,
    val statusCode: Int,
    val message: String,
    val completedCount: Int = 0,
    val totalChunks: Int = 0,
)

enum class CommitState {
    IDLE,
    COMMITTING,
    COMMITTED,
    FAILED,
}

data class SessionStatusResult(
    val found: Boolean,
    val sessionId: String,
    val state: CommitState,
    val totalChunks: Int = 0,
    val completedChunks: List<Int> = emptyList(),
    val commitResult: SessionCommitResult? = null,
)

data class SessionCommitResult(
    val ok: Boolean,
    val statusCode: Int,
    val message: String,
    val state: CommitState = if (ok) CommitState.COMMITTED else CommitState.FAILED,
    val missingChunks: List<Int> = emptyList(),
    val receivedEntry: ReceivedTransferEntry? = null,
    val sha256Hex: String = "",
)

/**
 * Manages chunked, parallel, resumable transfer sessions persisted on disk so dropped Wi-Fi/hotspot
 * links can resume without restarting from byte 0. Supports direct random-access writes into
 * pending MediaStore Downloads / writable SAF descriptors, falling back to cache .part only when
 * the target provider does not support seekable random access.
 */
class ChunkedTransferManager(
    private val context: Context,
) {
    private enum class StorageKind {
        MEDIA_STORE_DIRECT,
        SAF_DIRECT,
        LOCAL_FINAL_PART,
        CACHE_PART_STREAM,
    }

    private class ActiveSession(
        val sessionId: String,
        val fingerprint: String,
        val fileName: String,
        val relativePath: String,
        val mimeType: String,
        val totalSize: Long,
        val chunkSize: Int,
        val totalChunks: Int,
        val expectedSha256: String,
        val destination: TransferDestination,
        val customTreeUriString: String,
        val storageKind: StorageKind,
        val targetUriString: String,
        val partFilePath: String,
        val finalFilePath: String,
        val relDownloadsPath: String,
        val receivedBits: BooleanArray,
        val createdAtMs: Long,
        @Volatile var updatedAtMs: Long,
        @Volatile var committed: Boolean = false,
        @Volatile var commitState: CommitState = CommitState.IDLE,
        @Volatile var cachedCommitResult: SessionCommitResult? = null,
        val ioLock: Any = Any(),
        val channelLock: Any = Any(),
    ) {
        val isComplete: Boolean
            get() = synchronized(ioLock) { receivedBits.all { it } }

        val finalized = AtomicBoolean(false)
    }

    private data class CompletedCommitCache(
        val result: SessionCommitResult,
        val completedAtMs: Long,
    )

    private val sessionsDir = File(context.filesDir, "transfer_sessions").apply { mkdirs() }
    private val cachePartsDir = File(context.cacheDir, "lan_parts").apply { mkdirs() }
    private val sessions = ConcurrentHashMap<String, ActiveSession>()
    private val completedCommits = ConcurrentHashMap<String, CompletedCommitCache>()
    private val openRwHandles = ConcurrentHashMap<String, Pair<android.os.ParcelFileDescriptor?, FileChannel>>()
    private val sessionCreateLock = Any()

    init {
        loadPersistedSessions()
    }

    fun pruneExpired(maxAgeMs: Long = DEFAULT_SESSION_TTL_MS) {
        val now = System.currentTimeMillis()
        completedCommits.entries.removeIf { (_, v) -> now - v.completedAtMs > COMPLETED_CACHE_TTL_MS }
        sessions.values.toList().forEach { session ->
            if (!session.committed && now - session.updatedAtMs > maxAgeMs) {
                abandonSession(session.sessionId)
            }
        }
        cachePartsDir.listFiles()?.forEach { file ->
            if (file.isFile && now - file.lastModified() > maxAgeMs &&
                sessions.values.none { it.partFilePath == file.absolutePath }
            ) {
                runCatching { file.delete() }
            }
        }
    }

    fun initOrResumeSession(
        rawFileName: String,
        rawRelativePath: String?,
        rawMimeType: String,
        totalSize: Long,
        requestedChunkSize: Int?,
        expectedSha256: String?,
        clientFingerprint: String? = null,
        destination: TransferDestination,
        customTreeUri: Uri?,
    ): Pair<Int, Any> {
        if (totalSize <= 0L) {
            return 400 to "totalSize must be positive"
        }
        val cleanName = InputStaging.sanitizeFileName(rawFileName, "file")
        val cleanRel = TransferStorage.sanitizeRelativePath(rawRelativePath)
        val mime = TransferStorage.inferMimeType(cleanName, rawMimeType)
        val effectiveDest = if (destination == TransferDestination.CUSTOM_FOLDER && customTreeUri == null) {
            TransferDestination.DOWNLOADS
        } else {
            destination
        }
        val normalizedSha = expectedSha256.orEmpty().trim().lowercase(Locale.US)
        if (normalizedSha.isNotEmpty() && !normalizedSha.matches(Regex("[0-9a-f]{64}"))) {
            return 400 to "sha256 must be 64 lowercase hex characters"
        }
        val normClientFp = clientFingerprint.orEmpty().trim().take(160)
        val hasContentIdentity = normalizedSha.isNotEmpty() || normClientFp.isNotEmpty()

        val chunkSize = (requestedChunkSize ?: DEFAULT_CHUNK_SIZE).coerceIn(MIN_CHUNK_SIZE, MAX_CHUNK_SIZE)
        val totalChunksLong = (totalSize + chunkSize - 1L) / chunkSize
        if (totalChunksLong <= 0L || totalChunksLong > 1_000_000L) {
            return 400 to "Unsupported chunk count ($totalChunksLong)"
        }
        val totalChunks = totalChunksLong.toInt()

        val treeStr = customTreeUri?.toString().orEmpty()
        val fingerprint = if (hasContentIdentity) {
            "$cleanName|$cleanRel|$totalSize|$chunkSize|$normalizedSha|$normClientFp|${effectiveDest.name}|$treeStr"
        } else {
            "noresume_${UUID.randomUUID()}"
        }

        synchronized(sessionCreateLock) {
            // Only attempt resume when caller supplied a content/file fingerprint so different files never mix
            val existing = if (hasContentIdentity) {
                sessions.values.firstOrNull { s ->
                    !s.committed && s.fingerprint == fingerprint && verifyBackingTargetExists(s)
                }
            } else {
                null
            }
            if (existing != null) {
                existing.updatedAtMs = System.currentTimeMillis()
                persistMetadata(existing)
                return 200 to ChunkSessionInitResult(
                    sessionId = existing.sessionId,
                    chunkSize = existing.chunkSize,
                    totalChunks = existing.totalChunks,
                    completedChunks = synchronized(existing.ioLock) {
                        existing.receivedBits.indices.filter { existing.receivedBits[it] }
                    },
                    resumed = true,
                    fileName = existing.fileName,
                    relativePath = existing.relativePath,
                    destination = existing.destination,
                )
            }

            if (!TransferStorage.hasSufficientStorage(context, effectiveDest, totalSize)) {
                return 507 to "Not enough free storage space for ${SizeUtils.formatSize(totalSize)}"
            }

            val sessionId = UUID.randomUUID().toString().replace("-", "")
            val allocated = allocateBackingTarget(
                sessionId = sessionId,
                cleanName = cleanName,
                cleanRel = cleanRel,
                mime = mime,
                destination = effectiveDest,
                customTreeUri = customTreeUri,
            ) ?: return 500 to "Unable to allocate storage target for $cleanName"

            val now = System.currentTimeMillis()
            val session = ActiveSession(
                sessionId = sessionId,
                fingerprint = fingerprint,
                fileName = cleanName,
                relativePath = cleanRel,
                mimeType = mime,
                totalSize = totalSize,
                chunkSize = chunkSize,
                totalChunks = totalChunks,
                expectedSha256 = normalizedSha,
                destination = effectiveDest,
                customTreeUriString = treeStr,
                storageKind = allocated.storageKind,
                targetUriString = allocated.targetUriString,
                partFilePath = allocated.partFilePath,
                finalFilePath = allocated.finalFilePath,
                relDownloadsPath = allocated.relDownloadsPath,
                receivedBits = BooleanArray(totalChunks),
                createdAtMs = now,
                updatedAtMs = now,
            )
            sessions[sessionId] = session
            persistMetadata(session)
            return 201 to ChunkSessionInitResult(
                sessionId = sessionId,
                chunkSize = chunkSize,
                totalChunks = totalChunks,
                completedChunks = emptyList(),
                resumed = false,
                fileName = cleanName,
                relativePath = cleanRel,
                destination = effectiveDest,
            )
        }
    }

    fun writeChunk(
        sessionId: String,
        chunkIndex: Int,
        declaredLength: Long,
        expectedChunkSha256: String?,
        input: InputStream,
    ): ChunkWriteResult {
        val session = sessions[sessionId]
            ?: return ChunkWriteResult(false, 404, "Upload session not found")
        if (session.committed) {
            return ChunkWriteResult(false, 409, "Upload session already committed")
        }
        if (chunkIndex < 0 || chunkIndex >= session.totalChunks) {
            return ChunkWriteResult(false, 400, "Chunk index $chunkIndex out of range 0..${session.totalChunks - 1}")
        }

        val chunkOffset = chunkIndex.toLong() * session.chunkSize.toLong()
        val expectedBytes = minOf(session.chunkSize.toLong(), session.totalSize - chunkOffset)
        if (declaredLength >= 0L && declaredLength != expectedBytes) {
            return ChunkWriteResult(
                false,
                400,
                "Expected $expectedBytes bytes for chunk $chunkIndex, got Content-Length $declaredLength",
            )
        }

        val normChunkSha = expectedChunkSha256.orEmpty().trim().lowercase(Locale.US)
        if (normChunkSha.isNotEmpty() && !normChunkSha.matches(Regex("[0-9a-f]{64}"))) {
            return ChunkWriteResult(false, 400, "Invalid X-Chunk-Sha256 header")
        }

        val channel = getOrOpenWriteChannel(session)
            ?: return ChunkWriteResult(false, 500, "Backing target unavailable for session $sessionId")

        val buf = ByteArray(TransferStorage.IO_BUFFER_BYTES)
        val digest = MessageDigest.getInstance("SHA-256")
        var written = 0L
        try {
            while (written < expectedBytes) {
                val toRead = minOf(buf.size.toLong(), expectedBytes - written).toInt()
                val n = input.read(buf, 0, toRead)
                if (n <= 0) {
                    return ChunkWriteResult(
                        false,
                        400,
                        "Truncated chunk $chunkIndex ($written / $expectedBytes bytes)",
                    )
                }
                digest.update(buf, 0, n)
                val bb = ByteBuffer.wrap(buf, 0, n)
                var pos = chunkOffset + written
                while (bb.hasRemaining()) {
                    val w = channel.write(bb, pos)
                    if (w <= 0) break
                    pos += w
                }
                written += n
            }
        } catch (err: Exception) {
            return ChunkWriteResult(false, 500, "Chunk write failed: ${err.message}")
        }

        if (normChunkSha.isNotEmpty()) {
            val actualChunkSha = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
            if (actualChunkSha != normChunkSha) {
                return ChunkWriteResult(false, 422, "Chunk $chunkIndex SHA-256 mismatch")
            }
        }

        val doneCount = synchronized(session.ioLock) {
            session.receivedBits[chunkIndex] = true
            session.updatedAtMs = System.currentTimeMillis()
            persistMetadata(session)
            session.receivedBits.count { it }
        }
        return ChunkWriteResult(
            ok = true,
            statusCode = 200,
            message = "ok",
            completedCount = doneCount,
            totalChunks = session.totalChunks,
        )
    }

    fun getSessionStatus(sessionId: String): SessionStatusResult {
        completedCommits[sessionId]?.let { cached ->
            return SessionStatusResult(
                found = true,
                sessionId = sessionId,
                state = CommitState.COMMITTED,
                commitResult = cached.result,
            )
        }
        val session = sessions[sessionId]
            ?: return SessionStatusResult(found = false, sessionId = sessionId, state = CommitState.FAILED)
        val completed = synchronized(session.ioLock) {
            session.receivedBits.indices.filter { session.receivedBits[it] }
        }
        return SessionStatusResult(
            found = true,
            sessionId = sessionId,
            state = session.commitState,
            totalChunks = session.totalChunks,
            completedChunks = completed,
            commitResult = session.cachedCommitResult,
        )
    }

    fun commitSession(
        sessionId: String,
        onQueueFileReady: (File, String, String) -> Boolean,
    ): SessionCommitResult {
        completedCommits[sessionId]?.let { cached ->
            return cached.result
        }
        val session = sessions[sessionId]
            ?: return SessionCommitResult(false, 404, "Upload session not found")
        if (session.committed) {
            return session.cachedCommitResult
                ?: SessionCommitResult(true, 200, "Already committed", sha256Hex = session.expectedSha256)
        }

        val missing = synchronized(session.ioLock) {
            session.receivedBits.indices.filter { !session.receivedBits[it] }
        }
        if (missing.isNotEmpty()) {
            return SessionCommitResult(
                ok = false,
                statusCode = 409,
                message = "${missing.size} chunk(s) still missing",
                state = CommitState.IDLE,
                missingChunks = missing,
            )
        }

        if (!session.finalized.compareAndSet(false, true)) {
            return SessionCommitResult(
                ok = false,
                statusCode = 202,
                message = "Commit verification in progress",
                state = CommitState.COMMITTING,
            )
        }

        session.commitState = CommitState.COMMITTING
        try {
            closeWriteChannel(sessionId, forceSync = true)

            val actualSha = computeTargetSha256(session)
                ?: return SessionCommitResult(false, 500, "Unable to read uploaded file for SHA-256 check")

            if (session.expectedSha256.isNotEmpty() &&
                !actualSha.equals(session.expectedSha256, ignoreCase = true)
            ) {
                session.commitState = CommitState.FAILED
                return SessionCommitResult(
                    ok = false,
                    statusCode = 422,
                    message = "SHA-256 verification failed",
                    state = CommitState.FAILED,
                    sha256Hex = actualSha,
                )
            }

            val finalizedEntry = finalizeBackingTarget(session, actualSha, onQueueFileReady)
                ?: run {
                    session.commitState = CommitState.FAILED
                    return SessionCommitResult(
                        false,
                        415,
                        "Unsupported or unreadable file (${session.fileName})",
                        state = CommitState.FAILED,
                    )
                }

            val okRes = SessionCommitResult(
                ok = true,
                statusCode = 200,
                message = "Committed ${session.fileName}",
                state = CommitState.COMMITTED,
                receivedEntry = finalizedEntry,
                sha256Hex = actualSha,
            )
            session.committed = true
            session.commitState = CommitState.COMMITTED
            session.cachedCommitResult = okRes
            session.updatedAtMs = System.currentTimeMillis()
            completedCommits[sessionId] = CompletedCommitCache(okRes, session.updatedAtMs)
            deleteMetadata(sessionId)
            sessions.remove(sessionId)

            return okRes
        } finally {
            if (!session.committed) {
                session.commitState = CommitState.IDLE
                session.finalized.set(false)
            }
        }
    }

    fun abandonSession(sessionId: String) {
        val session = sessions.remove(sessionId)
        closeWriteChannel(sessionId, forceSync = false)
        deleteMetadata(sessionId)
        if (session != null && !session.committed) {
            if (session.targetUriString.isNotBlank()) {
                val uri = runCatching { Uri.parse(session.targetUriString) }.getOrNull()
                if (uri != null) {
                    when (session.storageKind) {
                        StorageKind.MEDIA_STORE_DIRECT ->
                            runCatching { context.contentResolver.delete(uri, null, null) }
                        StorageKind.SAF_DIRECT ->
                            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                        else -> Unit
                    }
                }
            }
            if (session.partFilePath.isNotBlank()) {
                runCatching { File(session.partFilePath).delete() }
            }
        }
    }

    fun closeAllHandles() {
        openRwHandles.keys.toList().forEach { id -> closeWriteChannel(id, forceSync = false) }
    }

    private data class BackingAllocation(
        val storageKind: StorageKind,
        val targetUriString: String = "",
        val partFilePath: String = "",
        val finalFilePath: String = "",
        val relDownloadsPath: String = "",
    )

    private fun allocateBackingTarget(
        sessionId: String,
        cleanName: String,
        cleanRel: String,
        mime: String,
        destination: TransferDestination,
        customTreeUri: Uri?,
    ): BackingAllocation? {
        if (destination == TransferDestination.COMPRESS_QUEUE) {
            val partFile = File(cachePartsDir, "${sessionId}_$cleanName")
            return BackingAllocation(
                storageKind = StorageKind.LOCAL_FINAL_PART,
                partFilePath = partFile.absolutePath,
            )
        }

        if (destination == TransferDestination.CUSTOM_FOLDER && customTreeUri != null) {
            val docUri = TransferStorage.createSafDocument(context, customTreeUri, cleanRel, cleanName, mime)
                ?: return null
            val rwCheck = TransferStorage.openRwChannelForUri(context, docUri)
            if (rwCheck != null) {
                // Verify FileChannel positional write works on this SAF provider before committing to direct mode
                val writable = runCatching {
                    rwCheck.second.force(false)
                    true
                }.getOrDefault(false)
                runCatching { rwCheck.second.close() }
                runCatching { rwCheck.first.close() }
                if (writable) {
                    return BackingAllocation(
                        storageKind = StorageKind.SAF_DIRECT,
                        targetUriString = docUri.toString(),
                    )
                }
            }
            // Fallback for non-seekable third-party SAF providers
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
            val fallbackPart = File(cachePartsDir, "${sessionId}_$cleanName")
            return BackingAllocation(
                storageKind = StorageKind.CACHE_PART_STREAM,
                partFilePath = fallbackPart.absolutePath,
            )
        }

        // DOWNLOADS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = TransferStorage.buildDownloadsRelPath(cleanRel)
            val pendingUri = TransferStorage.insertPendingMediaStoreDownload(context, cleanName, mime, relPath)
            if (pendingUri != null) {
                val rw = TransferStorage.openRwChannelForUri(context, pendingUri)
                if (rw != null) {
                    runCatching { rw.second.close() }
                    runCatching { rw.first.close() }
                    return BackingAllocation(
                        storageKind = StorageKind.MEDIA_STORE_DIRECT,
                        targetUriString = pendingUri.toString(),
                        relDownloadsPath = relPath,
                    )
                }
                runCatching { context.contentResolver.delete(pendingUri, null, null) }
            }
            val fallbackPart = File(cachePartsDir, "${sessionId}_$cleanName")
            return BackingAllocation(
                storageKind = StorageKind.CACHE_PART_STREAM,
                partFilePath = fallbackPart.absolutePath,
                relDownloadsPath = relPath,
            )
        } else {
            @Suppress("DEPRECATION")
            val baseDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                if (cleanRel.isBlank()) "Squeeze" else "Squeeze/$cleanRel",
            ).apply { mkdirs() }
            val finalFile = SqueezeEngine.uniqueFile(baseDir, cleanName)
            val partFile = File(baseDir, ".part_${sessionId}_$cleanName")
            return BackingAllocation(
                storageKind = StorageKind.LOCAL_FINAL_PART,
                partFilePath = partFile.absolutePath,
                finalFilePath = finalFile.absolutePath,
                relDownloadsPath = "Downloads/Squeeze",
            )
        }
    }

    private fun getOrOpenWriteChannel(session: ActiveSession): FileChannel? {
        openRwHandles[session.sessionId]?.let { (_, ch) ->
            if (ch.isOpen) return ch
        }
        synchronized(session.channelLock) {
            openRwHandles[session.sessionId]?.let { (_, ch) ->
                if (ch.isOpen) return ch
            }
            val opened: Pair<android.os.ParcelFileDescriptor?, FileChannel>? = when (session.storageKind) {
                StorageKind.MEDIA_STORE_DIRECT, StorageKind.SAF_DIRECT -> {
                    val uri = runCatching { Uri.parse(session.targetUriString) }.getOrNull() ?: return null
                    TransferStorage.openRwChannelForUri(context, uri)
                }
                StorageKind.LOCAL_FINAL_PART, StorageKind.CACHE_PART_STREAM -> {
                    val part = File(session.partFilePath).apply { parentFile?.mkdirs() }
                    val raf = RandomAccessFile(part, "rw")
                    null to raf.channel
                }
            }
            if (opened != null) {
                openRwHandles[session.sessionId] = opened
            }
            return opened?.second
        }
    }

    private fun closeWriteChannel(sessionId: String, forceSync: Boolean) {
        val handle = openRwHandles.remove(sessionId) ?: return
        if (forceSync) {
            runCatching { handle.second.force(true) }
        }
        runCatching { handle.second.close() }
        runCatching { handle.first?.close() }
    }

    private fun verifyBackingTargetExists(session: ActiveSession): Boolean = when (session.storageKind) {
        StorageKind.MEDIA_STORE_DIRECT, StorageKind.SAF_DIRECT -> {
            val uri = runCatching { Uri.parse(session.targetUriString) }.getOrNull() ?: return false
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "rw")?.use { true } ?: false
            }.getOrDefault(false)
        }
        StorageKind.LOCAL_FINAL_PART, StorageKind.CACHE_PART_STREAM -> {
            File(session.partFilePath).exists()
        }
    }

    private fun computeTargetSha256(session: ActiveSession): String? = when (session.storageKind) {
        StorageKind.MEDIA_STORE_DIRECT, StorageKind.SAF_DIRECT -> {
            val uri = runCatching { Uri.parse(session.targetUriString) }.getOrNull() ?: return null
            TransferStorage.computeSha256ForUri(context, uri)
        }
        StorageKind.LOCAL_FINAL_PART, StorageKind.CACHE_PART_STREAM -> {
            val f = File(session.partFilePath)
            if (f.exists()) TransferStorage.computeSha256(f) else null
        }
    }

    private fun finalizeBackingTarget(
        session: ActiveSession,
        actualSha256: String,
        onQueueFileReady: (File, String, String) -> Boolean,
    ): ReceivedTransferEntry? {
        return when (session.storageKind) {
            StorageKind.MEDIA_STORE_DIRECT -> {
                val uri = Uri.parse(session.targetUriString)
                TransferStorage.finalizeMediaStoreDownload(context, uri)
                ReceivedTransferEntry(
                    id = "xfer_${session.sessionId}",
                    name = session.fileName,
                    relativePath = session.relativePath,
                    sizeBytes = session.totalSize,
                    mimeType = session.mimeType,
                    sha256 = actualSha256,
                    destinationLabel = session.relDownloadsPath.ifBlank { TransferDestination.DOWNLOADS.label },
                    destinationUri = uri.toString(),
                )
            }

            StorageKind.SAF_DIRECT -> {
                ReceivedTransferEntry(
                    id = "xfer_${session.sessionId}",
                    name = session.fileName,
                    relativePath = session.relativePath,
                    sizeBytes = session.totalSize,
                    mimeType = session.mimeType,
                    sha256 = actualSha256,
                    destinationLabel = TransferDestination.CUSTOM_FOLDER.label,
                    destinationUri = session.targetUriString,
                )
            }

            StorageKind.LOCAL_FINAL_PART -> {
                val part = File(session.partFilePath)
                if (session.destination == TransferDestination.COMPRESS_QUEUE) {
                    val ok = onQueueFileReady(part, session.fileName, session.mimeType)
                    runCatching { if (part.exists()) part.delete() }
                    if (!ok) return null
                    ReceivedTransferEntry(
                        id = "xfer_${session.sessionId}",
                        name = session.fileName,
                        relativePath = session.relativePath,
                        sizeBytes = session.totalSize,
                        mimeType = session.mimeType,
                        sha256 = actualSha256,
                        destinationLabel = TransferDestination.COMPRESS_QUEUE.label,
                    )
                } else {
                    val dest = File(session.finalFilePath).apply { parentFile?.mkdirs() }
                    if (!part.renameTo(dest)) {
                        part.copyTo(dest, overwrite = true)
                        runCatching { part.delete() }
                    }
                    ReceivedTransferEntry(
                        id = "xfer_${session.sessionId}",
                        name = dest.name,
                        relativePath = session.relativePath,
                        sizeBytes = dest.length(),
                        mimeType = session.mimeType,
                        sha256 = actualSha256,
                        destinationLabel = TransferDestination.DOWNLOADS.label,
                        localFile = dest,
                    )
                }
            }

            StorageKind.CACHE_PART_STREAM -> {
                val part = File(session.partFilePath)
                try {
                    if (session.destination == TransferDestination.CUSTOM_FOLDER &&
                        session.customTreeUriString.isNotBlank()
                    ) {
                        val tree = Uri.parse(session.customTreeUriString)
                        val docUri = TransferStorage.createSafDocument(
                            context,
                            tree,
                            session.relativePath,
                            session.fileName,
                            session.mimeType,
                        ) ?: return null
                        if (!TransferStorage.copyUriWithLargeBuffer(context, part, docUri)) {
                            runCatching { DocumentsContract.deleteDocument(context.contentResolver, docUri) }
                            return null
                        }
                        ReceivedTransferEntry(
                            id = "xfer_${session.sessionId}",
                            name = session.fileName,
                            relativePath = session.relativePath,
                            sizeBytes = session.totalSize,
                            mimeType = session.mimeType,
                            sha256 = actualSha256,
                            destinationLabel = TransferDestination.CUSTOM_FOLDER.label,
                            destinationUri = docUri.toString(),
                        )
                    } else {
                        val rel = session.relDownloadsPath.ifBlank { TransferStorage.buildDownloadsRelPath(session.relativePath) }
                        val uri = TransferStorage.insertPendingMediaStoreDownload(
                            context,
                            session.fileName,
                            session.mimeType,
                            rel,
                        ) ?: return null
                        if (!TransferStorage.copyUriWithLargeBuffer(context, part, uri)) {
                            runCatching { context.contentResolver.delete(uri, null, null) }
                            return null
                        }
                        TransferStorage.finalizeMediaStoreDownload(context, uri)
                        ReceivedTransferEntry(
                            id = "xfer_${session.sessionId}",
                            name = session.fileName,
                            relativePath = session.relativePath,
                            sizeBytes = session.totalSize,
                            mimeType = session.mimeType,
                            sha256 = actualSha256,
                            destinationLabel = rel,
                            destinationUri = uri.toString(),
                        )
                    }
                } finally {
                    runCatching { part.delete() }
                }
            }
        }
    }

    private fun metadataFile(sessionId: String): File = File(sessionsDir, "$sessionId.json")

    private fun persistMetadata(session: ActiveSession) {
        val obj = JSONObject()
            .put("sessionId", session.sessionId)
            .put("fingerprint", session.fingerprint)
            .put("fileName", session.fileName)
            .put("relativePath", session.relativePath)
            .put("mimeType", session.mimeType)
            .put("totalSize", session.totalSize)
            .put("chunkSize", session.chunkSize)
            .put("totalChunks", session.totalChunks)
            .put("expectedSha256", session.expectedSha256)
            .put("destination", session.destination.name)
            .put("customTreeUri", session.customTreeUriString)
            .put("storageKind", session.storageKind.name)
            .put("targetUri", session.targetUriString)
            .put("partFilePath", session.partFilePath)
            .put("finalFilePath", session.finalFilePath)
            .put("relDownloadsPath", session.relDownloadsPath)
            .put("createdAtMs", session.createdAtMs)
            .put("updatedAtMs", session.updatedAtMs)
            .put("committed", session.committed)

        val bitChars = CharArray(session.receivedBits.size) { i -> if (session.receivedBits[i]) '1' else '0' }
        obj.put("bits", String(bitChars))

        val tmp = File(sessionsDir, "${session.sessionId}.tmp")
        val dest = metadataFile(session.sessionId)
        tmp.writeText(obj.toString())
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            runCatching { tmp.delete() }
        }
    }

    private fun deleteMetadata(sessionId: String) {
        runCatching { metadataFile(sessionId).delete() }
        runCatching { File(sessionsDir, "$sessionId.tmp").delete() }
    }

    private fun loadPersistedSessions() {
        sessionsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.forEach { file ->
            runCatching {
                val obj = JSONObject(file.readText())
                val totalChunks = obj.getInt("totalChunks")
                val bitsStr = obj.optString("bits", "")
                val bits = BooleanArray(totalChunks) { idx ->
                    idx < bitsStr.length && bitsStr[idx] == '1'
                }
                val dest = TransferDestination.entries.firstOrNull { it.name == obj.optString("destination") }
                    ?: TransferDestination.DOWNLOADS
                val kind = StorageKind.entries.firstOrNull { it.name == obj.optString("storageKind") }
                    ?: return@runCatching
                val s = ActiveSession(
                    sessionId = obj.getString("sessionId"),
                    fingerprint = obj.getString("fingerprint"),
                    fileName = obj.getString("fileName"),
                    relativePath = obj.optString("relativePath", ""),
                    mimeType = obj.optString("mimeType", "application/octet-stream"),
                    totalSize = obj.getLong("totalSize"),
                    chunkSize = obj.getInt("chunkSize"),
                    totalChunks = totalChunks,
                    expectedSha256 = obj.optString("expectedSha256", ""),
                    destination = dest,
                    customTreeUriString = obj.optString("customTreeUri", ""),
                    storageKind = kind,
                    targetUriString = obj.optString("targetUri", ""),
                    partFilePath = obj.optString("partFilePath", ""),
                    finalFilePath = obj.optString("finalFilePath", ""),
                    relDownloadsPath = obj.optString("relDownloadsPath", ""),
                    receivedBits = bits,
                    createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                    updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis()),
                    committed = obj.optBoolean("committed", false),
                )
                if (!s.committed) {
                    sessions[s.sessionId] = s
                }
            }
        }
        pruneExpired()
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 8 * 1024 * 1024 // 8 MB
        const val MIN_CHUNK_SIZE = 64 * 1024
        const val MAX_CHUNK_SIZE = 32 * 1024 * 1024
        const val DEFAULT_SESSION_TTL_MS = 24L * 60L * 60L * 1000L
        const val COMPLETED_CACHE_TTL_MS = 15L * 60L * 1000L
    }
}
