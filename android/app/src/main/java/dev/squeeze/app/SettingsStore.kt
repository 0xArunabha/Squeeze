package dev.squeeze.app

import android.content.Context
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class PdfSplitMode(val label: String) {
    OFF("Off"),
    PER_PAGE("Per page"),
    UNDER_CAP("Under cap"),
}

data class SavedPreferences(
    val target: OutputTarget = OutputTarget.AUTO,
    val quality: Int = 75,
    val maxDim: Int? = 1920,
    val targetMaxBytes: Long? = null,
    val flattenPdf: Boolean = false,
    val pdfSplitMode: PdfSplitMode = PdfSplitMode.OFF,
    val searchablePdf: Boolean = false,
    val watermarkText: String = "",
    val useDynamicColor: Boolean = false,
    val keepExif: Boolean = false,
    val appendMinSuffix: Boolean = false,
    val autoSqueezeIncoming: Boolean = false,
    val transferDestination: TransferDestination = TransferDestination.DOWNLOADS,
    val customTransferTreeUri: String = "",
    val customTransferFolderLabel: String = "",
    val lanUseTls: Boolean = true,
) {
    val splitPdfPages: Boolean get() = pdfSplitMode == PdfSplitMode.PER_PAGE
}

data class WorkflowProfile(
    val id: String,
    val name: String,
    val target: OutputTarget,
    val quality: Int,
    val maxDim: Int?,
    val targetMaxBytes: Long?,
    val flattenPdf: Boolean,
    val pdfSplitMode: PdfSplitMode,
    val scanFilter: ScanFilter,
    val searchablePdf: Boolean,
    val watermarkText: String = "",
    val isBuiltIn: Boolean = false,
)

object ProfileCodec {
    private val utf8 = StandardCharsets.UTF_8.name()

    fun encode(profiles: List<WorkflowProfile>): String = profiles.joinToString("\n") { p ->
        listOf(
            enc(p.id),
            enc(p.name),
            p.target.name,
            p.quality.toString(),
            (p.maxDim ?: -1).toString(),
            (p.targetMaxBytes ?: -1L).toString(),
            p.flattenPdf.toString(),
            p.pdfSplitMode.name,
            p.scanFilter.name,
            p.searchablePdf.toString(),
            enc(p.watermarkText),
        ).joinToString("|")
    }

    fun decode(raw: String): List<WorkflowProfile> {
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size < 10) return@mapNotNull null
                runCatching {
                    val maxDimVal = parts[4].toInt()
                    val budgetVal = parts[5].toLong()
                    WorkflowProfile(
                        id = dec(parts[0]),
                        name = dec(parts[1]),
                        target = OutputTarget.entries.firstOrNull { it.name == parts[2] } ?: OutputTarget.AUTO,
                        quality = parts[3].toInt().coerceIn(25, 95),
                        maxDim = if (maxDimVal <= 0) null else maxDimVal,
                        targetMaxBytes = if (budgetVal <= 0L) null else budgetVal,
                        flattenPdf = parts[6].toBooleanStrictOrNull() ?: false,
                        pdfSplitMode = PdfSplitMode.entries.firstOrNull { it.name == parts[7] } ?: PdfSplitMode.OFF,
                        scanFilter = ScanFilter.entries.firstOrNull { it.name == parts[8] } ?: ScanFilter.NONE,
                        searchablePdf = parts[9].toBooleanStrictOrNull() ?: false,
                        watermarkText = if (parts.size > 10) dec(parts[10]) else "",
                        isBuiltIn = false,
                    )
                }.getOrNull()
            }
            .toList()
    }

    private fun enc(value: String): String = URLEncoder.encode(value, utf8)
    private fun dec(value: String): String = URLDecoder.decode(value, utf8)
}

object SettingsStore {
    private const val PREFS_NAME = "squeeze_prefs"
    private const val KEY_TARGET = "output_target"
    private const val KEY_QUALITY = "quality"
    private const val KEY_MAX_DIM = "max_dim"
    private const val KEY_BUDGET = "target_max_bytes"
    private const val KEY_FLATTEN_PDF = "flatten_pdf"
    private const val KEY_SPLIT_PDF = "split_pdf"
    private const val KEY_SPLIT_MODE = "pdf_split_mode"
    private const val KEY_SEARCHABLE_PDF = "searchable_pdf"
    private const val KEY_WATERMARK = "watermark_text"
    private const val KEY_DYNAMIC_COLOR = "use_dynamic_color"
    private const val KEY_KEEP_EXIF = "keep_exif"
    private const val KEY_MIN_SUFFIX = "append_min_suffix"
    private const val KEY_AUTO_INCOMING = "auto_squeeze_incoming"
    private const val KEY_CUSTOM_PROFILES = "custom_workflow_profiles"
    private const val KEY_TRANSFER_DEST = "transfer_destination"
    private const val KEY_TRANSFER_TREE_URI = "transfer_tree_uri"
    private const val KEY_TRANSFER_TREE_LABEL = "transfer_tree_label"
    private const val KEY_LAN_USE_TLS = "lan_use_tls"

    val BUILT_IN_PROFILES: List<WorkflowProfile> = listOf(
        WorkflowProfile(
            id = "builtin_govt_2mb",
            name = "Govt < 2 MB",
            target = OutputTarget.PDF,
            quality = 72,
            maxDim = 1600,
            targetMaxBytes = 2_000_000L,
            flattenPdf = true,
            pdfSplitMode = PdfSplitMode.OFF,
            scanFilter = ScanFilter.BW_SCAN,
            searchablePdf = true,
            isBuiltIn = true,
        ),
        WorkflowProfile(
            id = "builtin_receipt_ocr",
            name = "Receipt OCR",
            target = OutputTarget.PDF,
            quality = 78,
            maxDim = 1920,
            targetMaxBytes = null,
            flattenPdf = true,
            pdfSplitMode = PdfSplitMode.OFF,
            scanFilter = ScanFilter.DOC_COLOR,
            searchablePdf = true,
            isBuiltIn = true,
        ),
        WorkflowProfile(
            id = "builtin_chat_webp",
            name = "Chat WebP",
            target = OutputTarget.WEBP,
            quality = 75,
            maxDim = 1600,
            targetMaxBytes = null,
            flattenPdf = false,
            pdfSplitMode = PdfSplitMode.OFF,
            scanFilter = ScanFilter.NONE,
            searchablePdf = false,
            isBuiltIn = true,
        ),
        WorkflowProfile(
            id = "builtin_kyc_copy",
            name = "KYC Copy",
            target = OutputTarget.PDF,
            quality = 76,
            maxDim = 1600,
            targetMaxBytes = 1_000_000L,
            flattenPdf = true,
            pdfSplitMode = PdfSplitMode.OFF,
            scanFilter = ScanFilter.DOC_COLOR,
            searchablePdf = false,
            watermarkText = "FOR KYC ONLY",
            isBuiltIn = true,
        ),
    )

    fun load(context: Context): SavedPreferences {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val targetName = prefs.getString(KEY_TARGET, OutputTarget.AUTO.name) ?: OutputTarget.AUTO.name
        val target = OutputTarget.entries.firstOrNull { it.name == targetName } ?: OutputTarget.AUTO
        val quality = prefs.getInt(KEY_QUALITY, 75).coerceIn(25, 95)
        val rawMaxDim = prefs.getInt(KEY_MAX_DIM, 1920)
        val maxDim = if (rawMaxDim <= 0) null else rawMaxDim
        val rawBudget = prefs.getLong(KEY_BUDGET, -1L)
        val budget = if (rawBudget <= 0L) null else rawBudget

        val splitModeRaw = prefs.getString(KEY_SPLIT_MODE, null)
        val splitMode = if (splitModeRaw != null) {
            PdfSplitMode.entries.firstOrNull { it.name == splitModeRaw } ?: PdfSplitMode.OFF
        } else if (prefs.getBoolean(KEY_SPLIT_PDF, false)) {
            PdfSplitMode.PER_PAGE
        } else {
            PdfSplitMode.OFF
        }

        return SavedPreferences(
            target = target,
            quality = quality,
            maxDim = maxDim,
            targetMaxBytes = budget,
            flattenPdf = prefs.getBoolean(KEY_FLATTEN_PDF, false),
            pdfSplitMode = splitMode,
            searchablePdf = prefs.getBoolean(KEY_SEARCHABLE_PDF, false),
            watermarkText = prefs.getString(KEY_WATERMARK, "") ?: "",
            useDynamicColor = prefs.getBoolean(KEY_DYNAMIC_COLOR, false),
            keepExif = prefs.getBoolean(KEY_KEEP_EXIF, false),
            appendMinSuffix = prefs.getBoolean(KEY_MIN_SUFFIX, false),
            autoSqueezeIncoming = prefs.getBoolean(KEY_AUTO_INCOMING, false),
            transferDestination = TransferDestination.entries.firstOrNull {
                it.name == prefs.getString(KEY_TRANSFER_DEST, TransferDestination.DOWNLOADS.name)
            } ?: TransferDestination.DOWNLOADS,
            customTransferTreeUri = prefs.getString(KEY_TRANSFER_TREE_URI, "") ?: "",
            customTransferFolderLabel = prefs.getString(KEY_TRANSFER_TREE_LABEL, "") ?: "",
            lanUseTls = prefs.getBoolean(KEY_LAN_USE_TLS, true),
        )
    }

    fun save(context: Context, prefsData: SavedPreferences) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_TARGET, prefsData.target.name)
            .putInt(KEY_QUALITY, prefsData.quality)
            .putInt(KEY_MAX_DIM, prefsData.maxDim ?: -1)
            .putLong(KEY_BUDGET, prefsData.targetMaxBytes ?: -1L)
            .putBoolean(KEY_FLATTEN_PDF, prefsData.flattenPdf)
            .putBoolean(KEY_SPLIT_PDF, prefsData.pdfSplitMode == PdfSplitMode.PER_PAGE)
            .putString(KEY_SPLIT_MODE, prefsData.pdfSplitMode.name)
            .putBoolean(KEY_SEARCHABLE_PDF, prefsData.searchablePdf)
            .putString(KEY_WATERMARK, prefsData.watermarkText)
            .putBoolean(KEY_DYNAMIC_COLOR, prefsData.useDynamicColor)
            .putBoolean(KEY_KEEP_EXIF, prefsData.keepExif)
            .putBoolean(KEY_MIN_SUFFIX, prefsData.appendMinSuffix)
            .putBoolean(KEY_AUTO_INCOMING, prefsData.autoSqueezeIncoming)
            .putString(KEY_TRANSFER_DEST, prefsData.transferDestination.name)
            .putString(KEY_TRANSFER_TREE_URI, prefsData.customTransferTreeUri)
            .putString(KEY_TRANSFER_TREE_LABEL, prefsData.customTransferFolderLabel)
            .putBoolean(KEY_LAN_USE_TLS, prefsData.lanUseTls)
            .apply()
    }

    fun loadCustomProfiles(context: Context): List<WorkflowProfile> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_PROFILES, "") ?: ""
        return ProfileCodec.decode(raw)
    }

    fun saveCustomProfiles(context: Context, profiles: List<WorkflowProfile>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_CUSTOM_PROFILES, ProfileCodec.encode(profiles.filter { !it.isBuiltIn }))
            .apply()
    }
}
