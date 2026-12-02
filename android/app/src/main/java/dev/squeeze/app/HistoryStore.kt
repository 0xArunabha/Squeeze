package dev.squeeze.app

import android.content.Context
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import kotlin.math.roundToInt

enum class InputOrigin(
    val shortLabel: String,
    val groupTitle: String,
    val emptyBadge: String,
) {
    SCANNER("Scanned", "From Camera Scan", "Camera Scan"),
    GALLERY("Photos", "From Gallery & Photos", "Gallery Photos"),
    PDF_FILES("PDF Files", "From PDF Files", "Local PDFs"),
    LAN_DROP("LAN Drop", "From PC (LAN Drop)", "PC Browser"),
    SHARED_APP("Shared", "Shared from Other Apps", "Shared App"),
    MIXED("Combined", "Combined Sources", "Mixed Sources"),
}

object InputOriginResolver {
    fun resolveOrigin(inputs: List<InputItem>): InputOrigin =
        resolveOriginAndDetail(inputs.map { it.origin to it.originDetail }).first

    fun resolveDetail(inputs: List<InputItem>, resolvedOrigin: InputOrigin): String =
        resolveOriginAndDetail(inputs.map { it.origin to it.originDetail }).second

    fun resolveOriginAndDetail(entries: List<Pair<InputOrigin, String>>): Pair<InputOrigin, String> {
        val distinctOrigins = entries.map { it.first }.distinct()
        val origin = when {
            distinctOrigins.isEmpty() -> InputOrigin.GALLERY
            distinctOrigins.size == 1 -> distinctOrigins.first()
            else -> InputOrigin.MIXED
        }
        val detail = if (origin == InputOrigin.MIXED) {
            distinctOrigins.joinToString(" + ") { it.shortLabel }
        } else {
            val details = entries.map { it.second.ifBlank { origin.emptyBadge } }.distinct()
            if (details.size == 1) details.first() else origin.emptyBadge
        }
        return origin to detail
    }
}

data class ProcessedDocRecord(
    val id: String,
    val timestampMs: Long,
    val outputName: String,
    val archivedPath: String,
    val mimeType: String,
    val inputBytes: Long,
    val outputBytes: Long,
    val origin: InputOrigin,
    val originDetail: String,
    val sourceNames: List<String>,
    val note: String = "",
    val savedToDownloads: Boolean = false,
) {
    val savedBytes: Long get() = (inputBytes - outputBytes).coerceAtLeast(0L)
    val savedPct: Int
        get() = if (inputBytes > 0L && outputBytes < inputBytes) {
            (((inputBytes - outputBytes).toDouble() / inputBytes) * 100.0).roundToInt()
        } else {
            0
        }
    val isPdf: Boolean get() = mimeType == "application/pdf" || outputName.lowercase().endsWith(".pdf")

    fun sourceSummary(): String = when {
        sourceNames.isEmpty() -> originDetail.ifBlank { origin.shortLabel }
        sourceNames.size == 1 -> sourceNames.first()
        else -> "${sourceNames.first()} + ${sourceNames.size - 1} more"
    }
}

data class HistoryRecord(
    val id: String,
    val timestampMs: Long,
    val inputCount: Int,
    val outputCount: Int,
    val inputBytes: Long,
    val outputBytes: Long,
    val label: String,
    val outputPaths: List<String>,
) {
    val savedBytes: Long get() = (inputBytes - outputBytes).coerceAtLeast(0L)
}

data class LifetimeStats(
    val totalJobs: Int = 0,
    val totalFiles: Int = 0,
    val totalInputBytes: Long = 0L,
    val totalOutputBytes: Long = 0L,
) {
    val totalSavedBytes: Long get() = (totalInputBytes - totalOutputBytes).coerceAtLeast(0L)
}

object HistoryCodec {
    private val utf8 = StandardCharsets.UTF_8.name()

    fun encodeRecords(records: List<HistoryRecord>): String = records.joinToString("\n") { r ->
        val encodedPaths = r.outputPaths.joinToString(";") { URLEncoder.encode(it, utf8) }
        listOf(
            URLEncoder.encode(r.id, utf8),
            r.timestampMs.toString(),
            r.inputCount.toString(),
            r.outputCount.toString(),
            r.inputBytes.toString(),
            r.outputBytes.toString(),
            URLEncoder.encode(r.label, utf8),
            encodedPaths,
        ).joinToString("|")
    }

    fun decodeRecords(raw: String): List<HistoryRecord> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size < 8) return@mapNotNull null
                runCatching {
                    val paths = if (parts[7].isBlank()) {
                        emptyList()
                    } else {
                        parts[7].split(';').map { URLDecoder.decode(it, utf8) }
                    }
                    HistoryRecord(
                        id = URLDecoder.decode(parts[0], utf8),
                        timestampMs = parts[1].toLong(),
                        inputCount = parts[2].toInt(),
                        outputCount = parts[3].toInt(),
                        inputBytes = parts[4].toLong(),
                        outputBytes = parts[5].toLong(),
                        label = URLDecoder.decode(parts[6], utf8),
                        outputPaths = paths,
                    )
                }.getOrNull()
            }
            .toList()
    }
}

object ProcessedDocCodec {
    private val utf8 = StandardCharsets.UTF_8.name()

    fun encodeRecords(records: List<ProcessedDocRecord>): String = records.joinToString("\n") { r ->
        val encodedSources = r.sourceNames.joinToString(";") { enc(it) }
        listOf(
            enc(r.id),
            r.timestampMs.toString(),
            enc(r.outputName),
            enc(r.archivedPath),
            enc(r.mimeType),
            r.inputBytes.toString(),
            r.outputBytes.toString(),
            r.origin.name,
            enc(r.originDetail),
            encodedSources,
            enc(r.note),
            r.savedToDownloads.toString(),
        ).joinToString("|")
    }

    fun decodeRecords(raw: String): List<ProcessedDocRecord> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size < 12) return@mapNotNull null
                runCatching {
                    val sources = if (parts[9].isBlank()) {
                        emptyList()
                    } else {
                        parts[9].split(';').filter { it.isNotEmpty() }.map { dec(it) }
                    }
                    ProcessedDocRecord(
                        id = dec(parts[0]),
                        timestampMs = parts[1].toLong(),
                        outputName = dec(parts[2]),
                        archivedPath = dec(parts[3]),
                        mimeType = dec(parts[4]),
                        inputBytes = parts[5].toLong(),
                        outputBytes = parts[6].toLong(),
                        origin = InputOrigin.entries.firstOrNull { it.name == parts[7] } ?: InputOrigin.GALLERY,
                        originDetail = dec(parts[8]),
                        sourceNames = sources,
                        note = dec(parts[10]),
                        savedToDownloads = parts[11].toBooleanStrictOrNull() ?: false,
                    )
                }.getOrNull()
            }
            .toList()
    }

    private fun enc(value: String): String = URLEncoder.encode(value, utf8)
    private fun dec(value: String): String = URLDecoder.decode(value, utf8)
}

data class RecordedBatchOutcome(
    val stats: LifetimeStats,
    val historyRecords: List<HistoryRecord>,
    val processedDocs: List<ProcessedDocRecord>,
    val outputPathToDocId: Map<String, String>,
)

object HistoryStore {
    private const val PREFS_NAME = "squeeze_history"
    private const val KEY_JOBS = "total_jobs"
    private const val KEY_FILES = "total_files"
    private const val KEY_IN_BYTES = "total_in_bytes"
    private const val KEY_OUT_BYTES = "total_out_bytes"
    private const val KEY_RECORDS = "recent_records"
    private const val KEY_PROCESSED_DOCS = "processed_docs"
    private const val ARCHIVE_DIR = "processed_docs"
    private const val MAX_RECORDS = 16
    private const val MAX_DOC_RECORDS = 48

    fun loadStats(context: Context): LifetimeStats {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return LifetimeStats(
            totalJobs = prefs.getInt(KEY_JOBS, 0),
            totalFiles = prefs.getInt(KEY_FILES, 0),
            totalInputBytes = prefs.getLong(KEY_IN_BYTES, 0L),
            totalOutputBytes = prefs.getLong(KEY_OUT_BYTES, 0L),
        )
    }

    fun loadHistory(context: Context): List<HistoryRecord> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RECORDS, "") ?: ""
        return HistoryCodec.decodeRecords(raw)
    }

    fun loadProcessedDocs(context: Context): List<ProcessedDocRecord> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_PROCESSED_DOCS, "") ?: ""
        return ProcessedDocCodec.decodeRecords(raw)
    }

    fun recordRun(
        context: Context,
        inputCount: Int,
        summary: BatchSummary,
    ): RecordedBatchOutcome {
        if (summary.items.isEmpty()) {
            return RecordedBatchOutcome(
                stats = loadStats(context),
                historyRecords = loadHistory(context),
                processedDocs = loadProcessedDocs(context),
                outputPathToDocId = emptyMap(),
            )
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val curStats = loadStats(context)
        val nextStats = LifetimeStats(
            totalJobs = curStats.totalJobs + 1,
            totalFiles = curStats.totalFiles + inputCount,
            totalInputBytes = curStats.totalInputBytes + summary.totalInputBytes,
            totalOutputBytes = curStats.totalOutputBytes + summary.totalOutputBytes,
        )

        val nowMs = System.currentTimeMillis()
        val label = if (summary.items.size == 1) {
            summary.items.first().displayName
        } else {
            "${summary.items.size} files (${summary.items.first().displayName})"
        }
        val entry = HistoryRecord(
            id = "run_$nowMs",
            timestampMs = nowMs,
            inputCount = inputCount,
            outputCount = summary.items.size,
            inputBytes = summary.totalInputBytes,
            outputBytes = summary.totalOutputBytes,
            label = label,
            outputPaths = summary.items.map { it.outputFile.absolutePath },
        )

        val archiveDir = File(context.filesDir, ARCHIVE_DIR).apply { mkdirs() }
        val newDocs = mutableListOf<ProcessedDocRecord>()
        val pathToDocId = mutableMapOf<String, String>()

        summary.items.forEachIndexed { idx, out ->
            val docId = "doc_${nowMs}_${idx}_${UUID.randomUUID().toString().take(6)}"
            val safeName = out.displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val archiveDest = File(archiveDir, "${docId}_$safeName")
            val archivedPath = runCatching {
                if (out.outputFile.exists() && out.outputFile.length() > 0L) {
                    out.outputFile.copyTo(archiveDest, overwrite = true)
                    archiveDest.absolutePath
                } else {
                    out.outputFile.absolutePath
                }
            }.getOrElse { out.outputFile.absolutePath }

            val rec = ProcessedDocRecord(
                id = docId,
                timestampMs = nowMs + idx,
                outputName = out.displayName,
                archivedPath = archivedPath,
                mimeType = out.mimeType,
                inputBytes = out.inputBytes,
                outputBytes = out.outputBytes,
                origin = out.origin,
                originDetail = out.originDetail.ifBlank { out.origin.emptyBadge },
                sourceNames = out.sourceNames,
                note = out.note,
                savedToDownloads = false,
            )
            newDocs.add(rec)
            pathToDocId[out.outputFile.absolutePath] = docId
        }

        val updatedRecords = (listOf(entry) + loadHistory(context)).take(MAX_RECORDS)
        val combinedDocs = (newDocs + loadProcessedDocs(context))
        val updatedDocs = combinedDocs.take(MAX_DOC_RECORDS)
        if (combinedDocs.size > MAX_DOC_RECORDS) {
            combinedDocs.drop(MAX_DOC_RECORDS).forEach { evicted ->
                runCatching { File(evicted.archivedPath).delete() }
            }
        }
        val activePaths = updatedDocs.map { it.archivedPath }.toHashSet()
        archiveDir.listFiles()?.forEach { file ->
            if (file.absolutePath !in activePaths) {
                runCatching { file.delete() }
            }
        }

        prefs.edit()
            .putInt(KEY_JOBS, nextStats.totalJobs)
            .putInt(KEY_FILES, nextStats.totalFiles)
            .putLong(KEY_IN_BYTES, nextStats.totalInputBytes)
            .putLong(KEY_OUT_BYTES, nextStats.totalOutputBytes)
            .putString(KEY_RECORDS, HistoryCodec.encodeRecords(updatedRecords))
            .putString(KEY_PROCESSED_DOCS, ProcessedDocCodec.encodeRecords(updatedDocs))
            .apply()

        return RecordedBatchOutcome(
            stats = nextStats,
            historyRecords = updatedRecords,
            processedDocs = updatedDocs,
            outputPathToDocId = pathToDocId,
        )
    }

    fun markDocsSaved(context: Context, docIds: Set<String>): List<ProcessedDocRecord> {
        if (docIds.isEmpty()) return loadProcessedDocs(context)
        val updated = loadProcessedDocs(context).map { rec ->
            if (rec.id in docIds) rec.copy(savedToDownloads = true) else rec
        }
        saveProcessedDocs(context, updated)
        return updated
    }

    fun deleteProcessedDoc(context: Context, docId: String): List<ProcessedDocRecord> {
        val current = loadProcessedDocs(context)
        current.firstOrNull { it.id == docId }?.let { removed ->
            runCatching { File(removed.archivedPath).delete() }
        }
        val updated = current.filterNot { it.id == docId }
        saveProcessedDocs(context, updated)
        return updated
    }

    fun clearHistory(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        runCatching { File(context.filesDir, ARCHIVE_DIR).deleteRecursively() }
    }

    fun existingFileFor(record: ProcessedDocRecord): File? =
        File(record.archivedPath).takeIf { it.exists() && it.length() > 0L }

    fun existingFilesFor(record: HistoryRecord): List<File> =
        record.outputPaths.map(::File).filter { it.exists() && it.length() > 0L }

    private fun saveProcessedDocs(context: Context, docs: List<ProcessedDocRecord>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROCESSED_DOCS, ProcessedDocCodec.encodeRecords(docs))
            .apply()
    }
}
