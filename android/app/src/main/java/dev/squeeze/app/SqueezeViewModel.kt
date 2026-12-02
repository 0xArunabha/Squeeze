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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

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
    var isCancelling by mutableStateOf(false)
        private set
    var isSuggestingName by mutableStateOf(false)
        private set
    var noticeMessage by mutableStateOf<String?>(null)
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
    var lanAlternativeUrls by mutableStateOf<List<String>>(emptyList())
        private set
    var lanEndpoints by mutableStateOf<List<NetworkEndpointInfo>>(emptyList())
        private set
    var lanCertShortFingerprint by mutableStateOf("")
        private set
    var lanPairingKey by mutableStateOf("")
        private set
    var lanMdnsName by mutableStateOf<String?>(null)
        private set
    var lanDropError by mutableStateOf<String?>(null)
        private set
    var lanDropReceivedCount by mutableIntStateOf(0)
        private set
    var lanPinEnabled by mutableStateOf(true)
        private set
    var lanSessionPin by mutableStateOf("")
        private set
    var hotspotStatus by mutableStateOf(HotspotStatus())
        private set
    val receivedTransfers = mutableStateListOf<ReceivedTransferEntry>()

    var activePdfTool by mutableStateOf<PdfToolKind?>(null)
        private set
    val toolInputs = mutableStateListOf<InputItem>()
    var toolSummary by mutableStateOf<BatchSummary?>(null)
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
    private val mdnsAdvertiser = LanMdnsAdvertiser(appContext)
    val hotspotController = DirectHotspotController(appContext)
    private var activeJob: Job? = null
    private var estimateJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            InputStaging.pruneOldStagedFiles(
                context = appContext,
                protectedPaths = currentProtectedCachePaths(),
            )
            PdfBoxOptimizer.ensureInit(appContext)
            refreshCacheSize()
        }
    }

    fun consumeNotice() {
        noticeMessage = null
    }

    private fun currentProtectedCachePaths(): Set<String> = buildSet {
        inputs.forEach { add(it.stagedFile.absolutePath) }
        toolInputs.forEach { add(it.stagedFile.absolutePath) }
        summary?.items?.forEach { item ->
            add(item.outputFile.absolutePath)
            item.outputFile.parentFile?.let { add(it.absolutePath) }
        }
        toolSummary?.items?.forEach { item ->
            add(item.outputFile.absolutePath)
            item.outputFile.parentFile?.let { add(it.absolutePath) }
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
            val outcomes = withContext(Dispatchers.IO) {
                pending.map { uri -> InputStaging.stageUriDetailed(appContext, uri, effectiveOrigin) }
            }
            val staged = outcomes.filterIsInstance<StageResult.Accepted>().map { it.item }
            val rejected = outcomes.filterIsInstance<StageResult.Rejected>()
            if (rejected.isNotEmpty()) {
                noticeMessage = if (rejected.size == 1) {
                    "Skipped ${rejected.first().fileName}: ${rejected.first().reason}"
                } else {
                    "Skipped ${rejected.size} unsupported file(s): ${rejected.first().reason}"
                }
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
        return when (
            val outcome = InputStaging.stageLocalFileDetailed(
                context = appContext,
                sourceFile = tempFile,
                displayName = displayName,
                mimeTypeHint = mimeType,
                origin = InputOrigin.LAN_DROP,
                originDetail = InputOrigin.LAN_DROP.emptyBadge,
                moveSource = true,
            )
        ) {
            is StageResult.Rejected -> {
                withContext(Dispatchers.Main) {
                    noticeMessage = "Skipped ${outcome.fileName}: ${outcome.reason}"
                }
                false
            }

            is StageResult.Accepted -> {
                withContext(Dispatchers.Main) {
                    inputs.add(outcome.item)
                    summary = null
                    selectedResultPaths.clear()
                    refreshCacheSizeAsync()
                    scheduleEstimate()
                }
                true
            }
        }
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
        stopLanServerOnly()
        refreshLanSnapshot()
        val treeUri = prefs.customTransferTreeUri.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        val server = LanDropServer(
            context = appContext,
            snapshotProvider = { cachedLanSnapshot },
            onFileReceived = { file, name, mime ->
                runBlocking {
                    receiveLanFileSync(file, name, mime)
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
            onAutoStopped = {
                viewModelScope.launch(Dispatchers.Main) {
                    stopLanDrop()
                    noticeMessage = "LAN Drop stopped after inactivity"
                }
            },
            useTls = prefs.lanUseTls,
            onTransferCompleted = { entry ->
                viewModelScope.launch(Dispatchers.Main) {
                    lanDropReceivedCount++
                    receivedTransfers.add(0, entry)
                    if (receivedTransfers.size > 40) {
                        receivedTransfers.removeAt(receivedTransfers.lastIndex)
                    }
                    refreshLanSnapshot()
                    lanDropUrl?.let { url ->
                        SqueezeForegroundService.updateTransferProgress(appContext, url, lanDropReceivedCount)
                    }
                }
            },
            pullableFilesProvider = { buildPullableFilesList() },
        ).apply {
            pinEnabled = lanPinEnabled
            transferDestination = prefs.transferDestination
            customFolderUri = treeUri
        }
        runCatching { server.start() }
            .onSuccess { startedUrl ->
                lanDropServer = server
                lanDropUrl = startedUrl
                lanDropQrUrl = server.qrUrl
                lanAlternativeUrls = server.alternativeUrls
                lanEndpoints = server.detectedEndpoints
                lanCertShortFingerprint = server.certShortFingerprint
                lanPairingKey = server.pairingKey
                lanSessionPin = server.sessionPin
                lanDropError = null
                SqueezeForegroundService.onTransferStopRequested = {
                    viewModelScope.launch(Dispatchers.Main) {
                        stopLanDrop()
                    }
                }
                SqueezeForegroundService.startTransfer(appContext, startedUrl, lanDropReceivedCount)
                mdnsAdvertiser.start(
                    port = server.listenPort,
                    useTls = server.useTls,
                    fingerprintSha256 = server.certFingerprintSha256,
                    destinationLabel = prefs.transferDestination.label,
                ) { svcName ->
                    viewModelScope.launch(Dispatchers.Main) {
                        lanMdnsName = svcName
                    }
                }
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

    fun updateLanUseTls(useTls: Boolean) {
        if (prefs.lanUseTls == useTls) return
        val next = prefs.copy(lanUseTls = useTls)
        prefs = next
        SettingsStore.save(appContext, next)
        if (lanDropServer != null) {
            stopLanServerOnly()
            startLanDropIfNeeded()
        }
    }

    fun updateTransferDestination(destination: TransferDestination) {
        val next = prefs.copy(transferDestination = destination)
        prefs = next
        SettingsStore.save(appContext, next)
        lanDropServer?.let { srv ->
            srv.transferDestination = destination
            srv.customFolderUri = next.customTransferTreeUri.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() }
        }
    }

    fun updateCustomTransferFolder(treeUri: Uri?, label: String) {
        val next = prefs.copy(
            transferDestination = if (treeUri != null) TransferDestination.CUSTOM_FOLDER else TransferDestination.DOWNLOADS,
            customTransferTreeUri = treeUri?.toString().orEmpty(),
            customTransferFolderLabel = label,
        )
        prefs = next
        SettingsStore.save(appContext, next)
        lanDropServer?.let { srv ->
            srv.transferDestination = next.transferDestination
            srv.customFolderUri = treeUri
        }
    }

    fun refreshLanEndpoints() {
        if (lanDropServer != null) {
            stopLanServerOnly()
            startLanDropIfNeeded()
        }
    }

    fun startLocalHotspot() {
        hotspotController.startLocalHotspot { status ->
            viewModelScope.launch(Dispatchers.Main) {
                hotspotStatus = status
                if (status.active && lanDropServer != null) {
                    delay(500)
                    refreshLanEndpoints()
                }
            }
        }
    }

    fun stopLocalHotspot() {
        hotspotController.stop()
        hotspotStatus = HotspotStatus()
        if (lanDropServer != null) {
            viewModelScope.launch(Dispatchers.Main) {
                delay(250)
                refreshLanEndpoints()
            }
        }
    }

    fun stageReceivedTransferIntoCompress(entry: ReceivedTransferEntry): Boolean {
        val file = entry.localFile
        if (file != null && file.exists()) {
            stageFileIntoCompress(file, entry.name, entry.mimeType)
            return true
        }
        val uriStr = entry.destinationUri ?: return false
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return false
        addUris(listOf(uri), origin = InputOrigin.LAN_DROP)
        return true
    }

    private fun buildPullableFilesList(): List<PullableFileEntry> {
        val list = mutableListOf<PullableFileEntry>()
        val seenKeys = HashSet<String>()

        summary?.items.orEmpty().forEachIndexed { idx, item ->
            if (item.outputFile.exists()) {
                val f = item.outputFile
                seenKeys.add(f.absolutePath)
                list.add(
                    PullableFileEntry(
                        id = "out_$idx",
                        name = item.displayName,
                        relativePath = "",
                        sizeBytes = f.length(),
                        mimeType = item.mimeType,
                        source = "output",
                        sha256 = null,
                        openStream = { FileInputStream(f) },
                    ),
                )
            }
        }

        processedDocs.toList().take(30).forEach { doc ->
            val existing = HistoryStore.existingFileFor(doc)
            if (existing != null && seenKeys.add(existing.absolutePath)) {
                list.add(
                    PullableFileEntry(
                        id = "doc_${doc.id}",
                        name = doc.outputName,
                        relativePath = "",
                        sizeBytes = existing.length(),
                        mimeType = doc.mimeType,
                        source = "record",
                        sha256 = null,
                        openStream = { FileInputStream(existing) },
                    ),
                )
            }
        }

        receivedTransfers.toList().forEach { rec ->
            val local = rec.localFile
            val uriStr = rec.destinationUri
            if (local?.exists() == true) {
                list.add(
                    PullableFileEntry(
                        id = rec.id,
                        name = rec.name,
                        relativePath = rec.relativePath,
                        sizeBytes = rec.sizeBytes,
                        mimeType = rec.mimeType,
                        source = "received",
                        sha256 = rec.sha256,
                        openStream = { FileInputStream(local) },
                    ),
                )
            } else if (!uriStr.isNullOrBlank()) {
                val uri = Uri.parse(uriStr)
                list.add(
                    PullableFileEntry(
                        id = rec.id,
                        name = rec.name,
                        relativePath = rec.relativePath,
                        sizeBytes = rec.sizeBytes,
                        mimeType = rec.mimeType,
                        source = "received",
                        sha256 = rec.sha256,
                        openStream = { runCatching { appContext.contentResolver.openInputStream(uri) }.getOrNull() },
                    ),
                )
            }
        }
        return list
    }

    private fun stopLanServerOnly() {
        SqueezeForegroundService.onTransferStopRequested = null
        SqueezeForegroundService.stopTransfer(appContext)
        mdnsAdvertiser.stop()
        runCatching { lanDropServer?.stop() }
        lanDropServer = null
        lanDropUrl = null
        lanDropQrUrl = null
        lanAlternativeUrls = emptyList()
        lanEndpoints = emptyList()
        lanCertShortFingerprint = ""
        lanPairingKey = ""
        lanMdnsName = null
        lanSessionPin = ""
        lanDropError = null
    }

    fun stopLanDrop() {
        stopLanServerOnly()
        hotspotController.stop()
        hotspotStatus = HotspotStatus()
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
            receivedTransfers = receivedTransfers.toList(),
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
                try {
                    SqueezeEngine.estimateOutputBytes(snapshot, config, appContext)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Error) {
                    throw err
                } catch (_: Exception) {
                    null
                }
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

    fun cancelSqueeze() {
        if (!isProcessing) return
        isCancelling = true
        progressText = "Cancelling..."
        activeJob?.cancel()
        SqueezeForegroundService.stop(appContext)
    }

    fun selectPdfTool(tool: PdfToolKind) {
        activePdfTool = tool
        toolSummary = null
        if (!tool.multiFile && toolInputs.size > 1) {
            val firstPdf = toolInputs.firstOrNull { it.kind == InputKind.PDF }
            toolInputs.clear()
            if (firstPdf != null) toolInputs.add(firstPdf)
        } else if (!tool.multiFile && toolInputs.any { it.kind != InputKind.PDF }) {
            toolInputs.removeAll { it.kind != InputKind.PDF }
        }
    }

    fun closePdfTool() {
        activePdfTool = null
    }

    fun addToolUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val allowImages = activePdfTool == PdfToolKind.MERGE
        viewModelScope.launch {
            val outcomes = withContext(Dispatchers.IO) {
                uris.map { uri -> InputStaging.stageUriDetailed(appContext, uri, InputOrigin.PDF_FILES) }
            }
            val accepted = outcomes.filterIsInstance<StageResult.Accepted>().map { it.item }
            val rejected = outcomes.filterIsInstance<StageResult.Rejected>()
            val filtered = if (allowImages) {
                accepted
            } else {
                accepted.filter { it.kind == InputKind.PDF }
            }
            val wrongKindCount = accepted.size - filtered.size
            when {
                rejected.isNotEmpty() -> noticeMessage = "Skipped ${rejected.first().fileName}: ${rejected.first().reason}"
                wrongKindCount > 0 -> noticeMessage = "Select a PDF file for this tool"
            }
            if (filtered.isEmpty()) return@launch
            if (allowImages) {
                val existing = toolInputs.map { it.sourceUri }.toHashSet()
                filtered.filter { it.sourceUri !in existing }.forEach { toolInputs.add(it) }
            } else {
                toolInputs.clear()
                toolInputs.add(filtered.first())
            }
            toolSummary = null
            refreshCacheSizeAsync()
        }
    }

    fun useCompressQueueForTool() {
        val allowImages = activePdfTool == PdfToolKind.MERGE
        val candidates = if (allowImages) inputs.toList() else inputs.filter { it.kind == InputKind.PDF }.take(1)
        if (candidates.isEmpty()) {
            noticeMessage = "No matching files in Compress queue"
            return
        }
        if (allowImages) {
            val existing = toolInputs.map { it.id }.toHashSet()
            candidates.filter { it.id !in existing }.forEach { toolInputs.add(it) }
        } else {
            toolInputs.clear()
            toolInputs.add(candidates.first())
        }
        toolSummary = null
    }

    fun stageFileIntoTool(file: File, displayName: String, mimeType: String, replace: Boolean) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                InputStaging.stageLocalFileDetailed(
                    context = appContext,
                    sourceFile = file,
                    displayName = displayName,
                    mimeTypeHint = mimeType,
                    origin = InputOrigin.PDF_FILES,
                    originDetail = activePdfTool?.badge ?: InputOrigin.PDF_FILES.emptyBadge,
                    moveSource = false,
                )
            }
            when (outcome) {
                is StageResult.Rejected -> noticeMessage = "Skipped ${outcome.fileName}: ${outcome.reason}"
                is StageResult.Accepted -> {
                    if (replace) toolInputs.clear()
                    toolInputs.add(outcome.item)
                    toolSummary = null
                    refreshCacheSizeAsync()
                }
            }
        }
    }

    fun stageFileIntoCompress(file: File, displayName: String, mimeType: String) {
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                InputStaging.stageLocalFileDetailed(
                    context = appContext,
                    sourceFile = file,
                    displayName = displayName,
                    mimeTypeHint = mimeType,
                    origin = InputOrigin.PDF_FILES,
                    originDetail = InputOrigin.PDF_FILES.emptyBadge,
                    moveSource = false,
                )
            }
            when (outcome) {
                is StageResult.Rejected -> noticeMessage = "Skipped ${outcome.fileName}: ${outcome.reason}"
                is StageResult.Accepted -> {
                    inputs.add(outcome.item)
                    summary = null
                    selectedResultPaths.clear()
                    refreshCacheSizeAsync()
                    scheduleEstimate()
                    noticeMessage = "Added ${outcome.item.name} to Compress queue"
                }
            }
        }
    }

    fun moveToolInput(from: Int, to: Int) {
        if (from in toolInputs.indices && to in toolInputs.indices && from != to) {
            val moved = toolInputs.removeAt(from)
            toolInputs.add(to, moved)
            toolSummary = null
        }
    }

    fun removeToolInput(item: InputItem) {
        toolInputs.remove(item)
        toolSummary = null
    }

    fun clearToolInputs() {
        toolInputs.clear()
        toolSummary = null
    }

    suspend fun unlockToolPdf(itemId: String, password: String): Boolean {
        val idx = toolInputs.indexOfFirst { it.id == itemId }
        if (idx < 0) return false
        val item = toolInputs[idx]
        val valid = withContext(Dispatchers.IO) {
            PdfBoxOptimizer.verifyPassword(appContext, item.stagedFile, password)
        }
        if (valid) {
            toolInputs[idx] = item.copy(pdfPassword = password)
        }
        return valid
    }

    fun runSqueeze(autoTriggerShare: Boolean = false) {
        if (inputs.isEmpty() || isProcessing) return
        val snapshot = inputs.toList()
        val config = currentConfig()
        val useService = snapshot.size >= 2 ||
            snapshot.any { it.kind == InputKind.PDF || it.sizeBytes > 2_000_000L } ||
            config.searchablePdf

        launchProcessingJob(
            inputCount = snapshot.size,
            useService = useService,
            clearPreviousSummary = {
                summary = null
                selectedResultPaths.clear()
            },
            runWork = { isCancelled, onProgress ->
                SqueezeEngine.processBatch(
                    context = appContext,
                    inputs = snapshot,
                    config = config,
                    isCancelled = isCancelled,
                    onProgress = onProgress,
                )
            },
            onSuccess = { result ->
                summary = result
                selectedResultPaths.clear()
                selectedResultPaths.addAll(result.items.map { it.outputFile.absolutePath })
                if (autoTriggerShare && result.items.isNotEmpty()) {
                    autoShareTriggerCount++
                }
            },
            onCancelled = {
                summary = null
                selectedResultPaths.clear()
                noticeMessage = "Compression cancelled"
            },
        )
    }

    fun runPdfTool(toolKind: PdfToolKind, request: PdfToolRequest) {
        if (isProcessing) return
        val inputCount = when (request) {
            is PdfToolRequest.Merge -> request.inputs.size
            else -> 1
        }
        launchProcessingJob(
            inputCount = inputCount,
            useService = true,
            clearPreviousSummary = { toolSummary = null },
            runWork = { isCancelled, onProgress ->
                SqueezeEngine.runPdfTool(
                    context = appContext,
                    toolKind = toolKind,
                    request = request,
                    isCancelled = isCancelled,
                    onProgress = onProgress,
                )
            },
            onSuccess = { result ->
                toolSummary = result
            },
            onCancelled = {
                toolSummary = null
                noticeMessage = "${toolKind.title} cancelled"
            },
        )
    }

    private fun launchProcessingJob(
        inputCount: Int,
        useService: Boolean,
        clearPreviousSummary: () -> Unit,
        runWork: (isCancelled: () -> Boolean, onProgress: (Int, Int, String) -> Unit) -> BatchSummary,
        onSuccess: (BatchSummary) -> Unit,
        onCancelled: () -> Unit,
    ) {
        activeJob?.cancel()
        isProcessing = true
        isCancelling = false
        clearPreviousSummary()
        progressFraction = 0f
        progressText = "Starting..."
        refreshLanSnapshot()

        if (useService) {
            SqueezeForegroundService.updateProgress(appContext, 0, inputCount, "Starting...")
        }

        activeJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    runWork({ !isActive }) { done, total, label ->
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
                onSuccess(result)

                if (result.items.isNotEmpty()) {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            HistoryStore.recordRun(appContext, inputCount, result)
                        }
                    }.onSuccess { recorded ->
                        lifetimeStats = recorded.stats
                        historyRecords.clear()
                        historyRecords.addAll(recorded.historyRecords)
                        processedDocs.clear()
                        processedDocs.addAll(recorded.processedDocs)
                        lastBatchDocIdByOutputPath.clear()
                        lastBatchDocIdByOutputPath.putAll(recorded.outputPathToDocId)
                    }.onFailure { err ->
                        noticeMessage = "Outputs ready (history not saved: ${err.message ?: err.javaClass.simpleName})"
                    }
                }
                refreshCacheSizeAsync()
            } catch (_: CancellationException) {
                progressFraction = 0f
                progressText = ""
                onCancelled()
                refreshCacheSizeAsync()
            } finally {
                if (useService) {
                    SqueezeForegroundService.stop(appContext)
                }
                isProcessing = false
                isCancelling = false
                refreshLanSnapshot()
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
        val outDir = File(appContext.cacheDir, "outputs").apply { mkdirs() }
        val zipDest = File(outDir, "squeezed_bundle.zip")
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
        toolInputs.clear()
        summary = null
        toolSummary = null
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
