package dev.squeeze.app

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.squeeze.app.ui.components.ScannedPageDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File

class SqueezeViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext

    val inputs = mutableStateListOf<InputItem>()
    var prefs by mutableStateOf(SettingsStore.load(appContext))
        private set

    val customProfiles = mutableStateListOf<WorkflowProfile>().apply {
        addAll(SettingsStore.loadCustomProfiles(appContext))
    }
    var lifetimeStats by mutableStateOf(HistoryStore.loadStats(appContext))
        private set
    val historyRecords = mutableStateListOf<HistoryRecord>().apply {
        addAll(HistoryStore.loadHistory(appContext))
    }
    val processedDocs = mutableStateListOf<ProcessedDocRecord>().apply {
        addAll(HistoryStore.loadProcessedDocs(appContext))
    }
    private val lastBatchDocIdByOutputPath = mutableMapOf<String, String>()

    var pageRangeSpec by mutableStateOf("")
    var customPdfName by mutableStateOf("")
    var outputPdfPassword by mutableStateOf("")
    var globalScanFilter by mutableStateOf(ScanFilter.NONE)

    var isProcessing by mutableStateOf(false)
        private set
    var isSuggestingName by mutableStateOf(false)
        private set
    var progressFraction by mutableFloatStateOf(0f)
        private set
    var progressText by mutableStateOf("")
        private set
    var summary by mutableStateOf<BatchSummary?>(null)
        private set
    val selectedResultPaths = mutableStateListOf<String>()

    var estimatedOutputBytes by mutableStateOf<Long?>(null)
        private set
    var isEstimating by mutableStateOf(false)
        private set
    var cacheBytes by mutableLongStateOf(0L)
        private set

    var autoShareTriggerCount by mutableIntStateOf(0)
        private set

    var lanDropUrl by mutableStateOf<String?>(null)
        private set
    var lanDropQrUrl by mutableStateOf<String?>(null)
        private set
    var lanDropError by mutableStateOf<String?>(null)
        private set
    var lanDropReceivedCount by mutableIntStateOf(0)
        private set
    var lanPinEnabled by mutableStateOf(true)
        private set
    var lanSessionPin by mutableStateOf("")
        private set

    @Volatile
    private var cachedLanSnapshot = LanDropSnapshot(
        queue = emptyList(),
        outputs = emptyList(),
        isProcessing = false,
        progressFraction = 0f,
        progressText = "",
        canTriggerSqueeze = false,
    )

    private var lanDropServer: LanDropServer? = null
    private var activeJob: Job? = null
    private var estimateJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            InputStaging.pruneOldStagedFiles(appContext)
            PdfBoxOptimizer.ensureInit(appContext)
            refreshCacheSize()
        }
    }

    fun updatePrefs(transform: (SavedPreferences) -> SavedPreferences) {
        val next = transform(prefs)
        prefs = next
        SettingsStore.save(appContext, next)
        scheduleEstimate()
    }

    fun updateScanFilter(filter: ScanFilter) {
        globalScanFilter = filter
        scheduleEstimate()
    }

    fun applyWorkflow(profile: WorkflowProfile) {
        globalScanFilter = profile.scanFilter
        updatePrefs { cur ->
            cur.copy(
                target = profile.target,
                quality = profile.quality,
                maxDim = profile.maxDim,
                targetMaxBytes = profile.targetMaxBytes,
                flattenPdf = profile.flattenPdf,
                pdfSplitMode = profile.pdfSplitMode,
                searchablePdf = profile.searchablePdf,
                watermarkText = profile.watermarkText,
            )
        }
    }

    fun saveCurrentWorkflow(name: String) {
        val cleanName = name.trim().take(24)
        if (cleanName.isEmpty()) return
        val profile = WorkflowProfile(
            id = "custom_${System.currentTimeMillis()}",
            name = cleanName,
            target = prefs.target,
            quality = prefs.quality,
            maxDim = prefs.maxDim,
            targetMaxBytes = prefs.targetMaxBytes,
            flattenPdf = prefs.flattenPdf,
            pdfSplitMode = prefs.pdfSplitMode,
            scanFilter = globalScanFilter,
            searchablePdf = prefs.searchablePdf,
            watermarkText = prefs.watermarkText,
            isBuiltIn = false,
        )
        customProfiles.add(0, profile)
        SettingsStore.saveCustomProfiles(appContext, customProfiles.toList())
    }

    fun deleteCustomProfile(id: String) {
        customProfiles.removeAll { it.id == id }
        SettingsStore.saveCustomProfiles(appContext, customProfiles.toList())
    }

    fun addUris(
        uris: List<Uri>,
        origin: InputOrigin? = null,
        fromExternalShare: Boolean = false,
    ) {
        val existing = inputs.map { it.sourceUri }.toHashSet()
        val pending = uris.filter { it !in existing }
        if (pending.isEmpty()) return

        val effectiveOrigin = origin ?: if (fromExternalShare) InputOrigin.SHARED_APP else null
        viewModelScope.launch {
            val staged = withContext(Dispatchers.IO) {
                pending.mapNotNull { uri -> InputStaging.stageUri(appContext, uri, effectiveOrigin) }
            }
            val currentUris = inputs.map { it.sourceUri }.toHashSet()
            var addedAny = false
            staged.forEach { item ->
                if (item.sourceUri !in currentUris) {
                    inputs.add(item)
                    currentUris.add(item.sourceUri)
                    addedAny = true
                }
            }
            if (addedAny) {
                summary = null
                selectedResultPaths.clear()
                refreshCacheSizeAsync()
                scheduleEstimate()
                if (fromExternalShare && prefs.autoSqueezeIncoming && !isProcessing &&
                    inputs.none { it.isPasswordLocked && it.pdfPassword == null }
                ) {
                    runSqueeze(autoTriggerShare = true)
                }
            }
        }
    }

    fun addCameraCapture(capturedFile: File) {
        viewModelScope.launch {
            val item = withContext(Dispatchers.IO) {
                InputStaging.stageCapturedImage(appContext, capturedFile, autoDetectQuad = true)
            } ?: return@launch
            inputs.add(item)
            summary = null
            selectedResultPaths.clear()
            refreshCacheSizeAsync()
            scheduleEstimate()
        }
    }

    fun addScannedPages(drafts: List<ScannedPageDraft>) {
        if (drafts.isEmpty()) return
        viewModelScope.launch {
            val staged = withContext(Dispatchers.IO) {
                drafts.mapNotNull { draft ->
                    InputStaging.stageCapturedImage(
                        context = appContext,
                        capturedFile = draft.file,
                        autoDetectQuad = false,
                        presetQuad = draft.detectedQuad,
                        presetFilter = draft.scanFilter,
                    )
                }
            }
            if (staged.isNotEmpty()) {
                inputs.addAll(staged)
                if (staged.size >= 2 && prefs.target == OutputTarget.AUTO) {
                    updatePrefs { it.copy(target = OutputTarget.PDF) }
                }
                summary = null
                selectedResultPaths.clear()
                refreshCacheSizeAsync()
                scheduleEstimate()
            }
        }
    }

    suspend fun receiveLanFileSync(tempFile: File, displayName: String, mimeType: String): Boolean {
        val staged = InputStaging.stageLocalFile(appContext, tempFile, displayName, mimeType) ?: return false
        withContext(Dispatchers.Main) {
            inputs.add(staged)
            summary = null
            selectedResultPaths.clear()
            refreshCacheSizeAsync()
            scheduleEstimate()
        }
        return true
    }

    fun suggestPdfName(onNoResult: () -> Unit = {}) {
        if (inputs.isEmpty() || isSuggestingName) return
        val snapshot = inputs.toList()
        isSuggestingName = true
        viewModelScope.launch {
            val suggested = withContext(Dispatchers.IO) {
                SqueezeEngine.suggestNameFromFirstInput(appContext, snapshot)
            }
            isSuggestingName = false
            if (suggested.isNotBlank()) {
                customPdfName = suggested
            } else {
                onNoResult()
            }
        }
    }

    fun moveInput(from: Int, to: Int) {
        if (from in inputs.indices && to in inputs.indices && from != to) {
            val moved = inputs.removeAt(from)
            inputs.add(to, moved)
            summary = null
            scheduleEstimate()
        }
    }

    fun removeInput(item: InputItem) {
        inputs.remove(item)
        summary = null
        selectedResultPaths.clear()
        scheduleEstimate()
        viewModelScope.launch(Dispatchers.IO) {
            InputStaging.deleteStagedFile(item)
            refreshCacheSize()
        }
    }

    fun clearInputs() {
        inputs.clear()
        summary = null
        selectedResultPaths.clear()
        pageRangeSpec = ""
        customPdfName = ""
        outputPdfPassword = ""
        estimatedOutputBytes = null
        refreshLanSnapshot()
        viewModelScope.launch(Dispatchers.IO) {
            InputStaging.clearAll(appContext)
            refreshCacheSize()
        }
    }

    fun updateImageEdits(
        itemId: String,
        rotationDegrees: Int,
        cropQuad: DocumentQuad,
        scanFilter: ScanFilter,
        redactions: List<CropRect> = emptyList(),
    ) {
        val idx = inputs.indexOfFirst { it.id == itemId }
        if (idx >= 0) {
            inputs[idx] = inputs[idx].copy(
                rotationDegrees = rotationDegrees,
                cropQuad = cropQuad,
                scanFilter = scanFilter,
                redactions = redactions,
            )
            summary = null
            scheduleEstimate()
        }
    }

    fun applyEditsToAllImages(rotationDegrees: Int, scanFilter: ScanFilter) {
        var changed = false
        for (i in inputs.indices) {
            val item = inputs[i]
            if (item.kind == InputKind.IMAGE) {
                val resetQuad = if (item.rotationDegrees != rotationDegrees) DocumentQuad() else item.cropQuad
                inputs[i] = item.copy(
                    rotationDegrees = rotationDegrees,
                    cropQuad = resetQuad,
                    scanFilter = scanFilter,
                )
                changed = true
            }
        }
        if (changed) {
            summary = null
            scheduleEstimate()
        }
    }

    fun startLanDropIfNeeded() {
        if (lanDropServer != null && lanDropUrl != null) return
        stopLanDrop()
        refreshLanSnapshot()
        val server = LanDropServer(
            context = appContext,
            snapshotProvider = { cachedLanSnapshot },
            onFileReceived = { file, name, mime ->
                runBlocking {
                    val ok = receiveLanFileSync(file, name, mime)
                    if (ok) {
                        withContext(Dispatchers.Main) {
                            lanDropReceivedCount++
                        }
                    }
                    ok
                }
            },
            onTriggerSqueeze = {
                val canRun = cachedLanSnapshot.canTriggerSqueeze
                if (canRun) {
                    viewModelScope.launch(Dispatchers.Main) {
                        runSqueeze()
                    }
                }
                canRun
            },
        ).apply {
            pinEnabled = lanPinEnabled
        }
        runCatching { server.start() }
            .onSuccess { startedUrl ->
                lanDropServer = server
                lanDropUrl = startedUrl
                lanDropQrUrl = server.qrUrl
                lanSessionPin = server.sessionPin
                lanDropError = null
            }
            .onFailure { err ->
                server.stop()
                lanDropError = err.message ?: "Unable to start local server"
            }
    }

    fun updateLanPinEnabled(enabled: Boolean) {
        lanPinEnabled = enabled
        val server = lanDropServer
        if (server != null) {
            server.pinEnabled = enabled
            lanDropQrUrl = server.qrUrl
        }
    }

    fun stopLanDrop() {
        runCatching { lanDropServer?.stop() }
        lanDropServer = null
        lanDropUrl = null
        lanDropQrUrl = null
        lanSessionPin = ""
        lanDropError = null
    }

    private fun refreshLanSnapshot() {
        val currentInputs = inputs.toList()
        val canSqueeze = currentInputs.isNotEmpty() &&
            !isProcessing &&
            currentInputs.none { it.isPasswordLocked && it.pdfPassword == null }
        cachedLanSnapshot = LanDropSnapshot(
            queue = currentInputs.map {
                LanQueueEntry(
                    name = it.name,
                    sizeLabel = SizeUtils.formatSize(it.sizeBytes),
                    kind = if (it.kind == InputKind.PDF) "PDF" else "Image",
                )
            },
            outputs = summary?.items.orEmpty(),
            isProcessing = isProcessing,
            progressFraction = progressFraction,
            progressText = progressText,
            canTriggerSqueeze = canSqueeze,
        )
    }

    override fun onCleared() {
        super.onCleared()
        stopLanDrop()
    }

    suspend fun unlockPdf(itemId: String, password: String): Boolean {
        val idx = inputs.indexOfFirst { it.id == itemId }
        if (idx < 0) return false
        val item = inputs[idx]
        val valid = withContext(Dispatchers.IO) {
            PdfBoxOptimizer.verifyPassword(appContext, item.stagedFile, password)
        }
        if (valid) {
            inputs[idx] = item.copy(pdfPassword = password)
            scheduleEstimate()
        }
        return valid
    }

    fun scheduleEstimate() {
        refreshLanSnapshot()
        estimateJob?.cancel()
        val snapshot = inputs.toList()
        if (snapshot.isEmpty()) {
            estimatedOutputBytes = null
            isEstimating = false
            return
        }
        val first = snapshot.first()
        if (first.kind == InputKind.PDF && first.isPasswordLocked && first.pdfPassword == null) {
            estimatedOutputBytes = null
            isEstimating = false
            return
        }
        val config = currentConfig()
        estimateJob = viewModelScope.launch {
            isEstimating = true
            delay(280)
            val est = withContext(Dispatchers.IO) {
                runCatching { SqueezeEngine.estimateOutputBytes(snapshot, config, appContext) }.getOrNull()
            }
            estimatedOutputBytes = est
            isEstimating = false
        }
    }

    fun toggleResultSelection(path: String) {
        if (path in selectedResultPaths) {
            if (selectedResultPaths.size > 1) {
                selectedResultPaths.remove(path)
            }
        } else {
            selectedResultPaths.add(path)
        }
    }

    fun selectAllResults() {
        val items = summary?.items.orEmpty()
        selectedResultPaths.clear()
        selectedResultPaths.addAll(items.map { it.outputFile.absolutePath })
    }

    fun selectedResults(): List<SqueezeResultItem> {
        val items = summary?.items.orEmpty()
        if (selectedResultPaths.isEmpty()) return items
        return items.filter { it.outputFile.absolutePath in selectedResultPaths }
    }

    fun runSqueeze(autoTriggerShare: Boolean = false) {
        if (inputs.isEmpty() || isProcessing) return
        activeJob?.cancel()
        isProcessing = true
        summary = null
        selectedResultPaths.clear()
        progressFraction = 0f
        progressText = "Starting..."
        refreshLanSnapshot()

        val snapshot = inputs.toList()
        val config = currentConfig()
        val useService = snapshot.size >= 2 ||
            snapshot.any { it.kind == InputKind.PDF || it.sizeBytes > 2_000_000L } ||
            config.searchablePdf

        if (useService) {
            SqueezeForegroundService.updateProgress(appContext, 0, snapshot.size, "Starting...")
        }

        activeJob = viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    SqueezeEngine.processBatch(appContext, snapshot, config) { done, total, label ->
                        val frac = if (total > 0) done.toFloat() / total else 0f
                        if (useService && done < total) {
                            SqueezeForegroundService.updateProgress(appContext, done, total, label)
                        }
                        viewModelScope.launch(Dispatchers.Main) {
                            progressFraction = frac
                            progressText = "$done/$total • $label"
                            refreshLanSnapshot()
                        }
                    }
                }
            } finally {
                if (useService) {
                    SqueezeForegroundService.stop(appContext)
                }
            }
            summary = result
            selectedResultPaths.clear()
            selectedResultPaths.addAll(result.items.map { it.outputFile.absolutePath })
            isProcessing = false
            refreshLanSnapshot()

            if (result.items.isNotEmpty()) {
                val recorded = withContext(Dispatchers.IO) {
                    HistoryStore.recordRun(appContext, snapshot.size, result)
                }
                lifetimeStats = recorded.stats
                historyRecords.clear()
                historyRecords.addAll(recorded.historyRecords)
                processedDocs.clear()
                processedDocs.addAll(recorded.processedDocs)
                lastBatchDocIdByOutputPath.clear()
                lastBatchDocIdByOutputPath.putAll(recorded.outputPathToDocId)
            }

            refreshCacheSizeAsync()
            if (autoTriggerShare && result.items.isNotEmpty()) {
                autoShareTriggerCount++
            }
        }
    }

    fun markResultItemsSaved(items: List<SqueezeResultItem>) {
        val docIds = items.mapNotNull { lastBatchDocIdByOutputPath[it.outputFile.absolutePath] }.toSet()
        if (docIds.isEmpty()) return
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                HistoryStore.markDocsSaved(appContext, docIds)
            }
            processedDocs.clear()
            processedDocs.addAll(updated)
        }
    }

    fun markRecordSaved(docId: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                HistoryStore.markDocsSaved(appContext, setOf(docId))
            }
            processedDocs.clear()
            processedDocs.addAll(updated)
        }
    }

    fun deleteProcessedDoc(docId: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                HistoryStore.deleteProcessedDoc(appContext, docId)
            }
            processedDocs.clear()
            processedDocs.addAll(updated)
        }
    }

    private fun currentConfig(): SqueezeConfig = SqueezeConfig(
        target = prefs.target,
        quality = prefs.quality,
        maxDim = prefs.maxDim,
        targetMaxBytes = prefs.targetMaxBytes,
        flattenPdf = prefs.flattenPdf,
        pdfSplitMode = prefs.pdfSplitMode,
        searchablePdf = prefs.searchablePdf,
        watermarkText = prefs.watermarkText,
        pageRangeSpec = pageRangeSpec,
        customPdfName = customPdfName,
        outputPdfPassword = outputPdfPassword,
        globalScanFilter = globalScanFilter,
        keepExif = prefs.keepExif,
        appendMinSuffix = prefs.appendMinSuffix,
    )

    suspend fun buildZipFile(items: List<SqueezeResultItem>): File = withContext(Dispatchers.IO) {
        val zipDest = File(appContext.cacheDir, "outputs/squeezed_bundle.zip")
        ZipExporter.bundleOutputs(items, zipDest)
    }

    fun clearHistory() {
        HistoryStore.clearHistory(appContext)
        lifetimeStats = LifetimeStats()
        historyRecords.clear()
        processedDocs.clear()
        lastBatchDocIdByOutputPath.clear()
    }

    fun clearAllCache() {
        inputs.clear()
        summary = null
        selectedResultPaths.clear()
        pageRangeSpec = ""
        customPdfName = ""
        outputPdfPassword = ""
        estimatedOutputBytes = null
        refreshLanSnapshot()
        viewModelScope.launch(Dispatchers.IO) {
            InputStaging.clearAll(appContext)
            refreshCacheSize()
        }
    }

    fun refreshCacheSizeAsync() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshCacheSize()
        }
    }

    private fun refreshCacheSize() {
        val size = InputStaging.computeCacheBytes(appContext)
        viewModelScope.launch(Dispatchers.Main) {
            cacheBytes = size
        }
    }
}
