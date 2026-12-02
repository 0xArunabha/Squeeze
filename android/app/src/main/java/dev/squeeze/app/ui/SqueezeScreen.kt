package dev.squeeze.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import dev.squeeze.app.ui.components.AppIcons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.squeeze.app.BatchSummary
import dev.squeeze.app.BuildConfig
import dev.squeeze.app.DirectHotspotController
import dev.squeeze.app.HistoryStore
import dev.squeeze.app.InputItem
import dev.squeeze.app.InputKind
import dev.squeeze.app.InputOrigin
import dev.squeeze.app.InputStaging
import dev.squeeze.app.OutputTarget
import dev.squeeze.app.PdfSplitMode
import dev.squeeze.app.PdfToolKind
import dev.squeeze.app.ScanFilter
import dev.squeeze.app.SettingsStore
import dev.squeeze.app.SizeUtils
import dev.squeeze.app.SqueezeEngine
import dev.squeeze.app.SqueezeResultItem
import dev.squeeze.app.SqueezeViewModel
import dev.squeeze.app.ui.components.CropImageDialog
import dev.squeeze.app.ui.components.CustomizeSheet
import dev.squeeze.app.ui.components.EmptyPickerBlock
import dev.squeeze.app.ui.components.LanDropDialog
import dev.squeeze.app.ui.components.LiveScannerOverlay
import dev.squeeze.app.ui.components.MediaThumbnail
import dev.squeeze.app.ui.components.PdfPagePickerDialog
import dev.squeeze.app.ui.components.PdfToolboxSection
import dev.squeeze.app.ui.components.ProcessedDocsSection
import dev.squeeze.app.ui.components.QueueFocusBlock
import dev.squeeze.app.ui.components.ResultPreviewDialog
import dev.squeeze.app.ui.components.SettingsSheet
import dev.squeeze.app.ui.components.WorkflowsSheet
import dev.squeeze.app.ui.components.tactilePress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private enum class AppSection(val label: String) {
    COMPRESS("Compress"),
    TOOLS("Tools"),
    RECORDS("Records"),
}

private enum class QuickPreset(
    val title: String,
    val spec: String,
    val quality: Int,
    val maxDim: Int?,
    val budgetBytes: Long?,
) {
    HIGH("High", "88% • Full", 88, null, null),
    BALANCED("Balanced", "75% • 1920px", 75, 1920, null),
    COMPACT("Compact", "62% • 1280px", 62, 1280, null),
    UNDER_500K("Under 500 KB", "Auto-fit", 75, 1280, 500_000L),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SqueezeScreen(vm: SqueezeViewModel) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val inputs = vm.inputs
    val prefs = vm.prefs
    val summary = vm.summary
    val isProcessing = vm.isProcessing
    val stats = vm.lifetimeStats

    val docs = vm.processedDocs

    var activeSection by remember { mutableStateOf(AppSection.COMPRESS) }
    var showWorkflowsSheet by remember { mutableStateOf(false) }
    var showCustomizeSheet by remember { mutableStateOf(false) }
    var showCustomBudgetDialog by remember { mutableStateOf(false) }
    var showCustomWatermarkDialog by remember { mutableStateOf(false) }
    var showSaveWorkflowDialog by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showLanDropDialog by remember { mutableStateOf(false) }
    var showLiveScanner by remember { mutableStateOf(false) }
    var askedNotifOnce by remember { mutableStateOf(false) }

    var previewItem by remember { mutableStateOf<SqueezeResultItem?>(null) }
    var previewDocId by remember { mutableStateOf<String?>(null) }
    var cropItem by remember { mutableStateOf<InputItem?>(null) }
    var pagePickerItem by remember { mutableStateOf<InputItem?>(null) }
    var passwordPromptItem by remember { mutableStateOf<InputItem?>(null) }
    var runAfterUnlock by remember { mutableStateOf(false) }
    var unlockForTool by remember { mutableStateOf(false) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    fun saveItemsToDownloads(chosen: List<SqueezeResultItem>) {
        if (chosen.isEmpty()) return
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { SqueezeEngine.saveToDownloads(context, chosen) }
            }
            outcome.onSuccess { count ->
                vm.markResultItemsSaved(chosen)
                Toast.makeText(
                    context,
                    "Saved $count file(s) to Downloads/Squeeze",
                    Toast.LENGTH_SHORT,
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    "Could not save: ${err.message}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    fun shareZipItems(chosen: List<SqueezeResultItem>) {
        if (chosen.isEmpty()) return
        scope.launch {
            runCatching { vm.buildZipFile(chosen) }
                .onSuccess { zipFile ->
                    val shareZip = SqueezeEngine.buildShareSingleFileIntent(
                        context,
                        zipFile,
                        "application/zip",
                    )
                    context.startActivity(Intent.createChooser(shareZip, "Share ZIP bundle"))
                }
                .onFailure { err ->
                    Toast.makeText(context, "ZIP error: ${err.message}", Toast.LENGTH_SHORT).show()
                }
        }
    }

    LaunchedEffect(vm.autoShareTriggerCount) {
        if (vm.autoShareTriggerCount > 0) {
            val items = vm.summary?.items.orEmpty()
            if (items.isNotEmpty()) {
                val shareIntent = SqueezeEngine.buildShareIntent(context, items)
                context.startActivity(Intent.createChooser(shareIntent, "Share squeezed files"))
            }
        }
    }

    var wasProcessing by remember { mutableStateOf(false) }
    LaunchedEffect(isProcessing) {
        if (wasProcessing && !isProcessing && summary != null) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
        wasProcessing = isProcessing
    }

    LaunchedEffect(vm.noticeMessage) {
        val msg = vm.noticeMessage ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        vm.consumeNotice()
    }

    var unlockedCheckSuppressOnStop by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && unlockedCheckSuppressOnStop) {
                unlockedCheckSuppressOnStop = false
                vm.refreshLanEndpoints()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val customFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        unlockedCheckSuppressOnStop = false
        if (treeUri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val label = treeUri.lastPathSegment
                ?.substringAfter(':')
                ?.ifBlank { "Custom folder" }
                ?: "Custom folder"
            vm.updateCustomTransferFolder(treeUri, label)
            Toast.makeText(context, "Transfers will save to $label", Toast.LENGTH_SHORT).show()
        }
    }

    val hotspotPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        unlockedCheckSuppressOnStop = false
        if (results.values.all { it }) {
            vm.startLocalHotspot()
        } else {
            Toast.makeText(context, "Nearby Wi-Fi permission needed for direct hotspot", Toast.LENGTH_SHORT).show()
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) vm.addUris(uris, origin = InputOrigin.GALLERY)
    }

    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) vm.addUris(uris, origin = InputOrigin.PDF_FILES)
    }

    val toolPdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) vm.addToolUris(uris)
    }

    val toolImagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) vm.addToolUris(uris)
    }

    val systemCameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null) {
            vm.addCameraCapture(file)
        } else {
            file?.delete()
        }
    }

    fun launchSystemCameraFallback() {
        runCatching {
            val file = InputStaging.createCameraCaptureFile(context)
            pendingCameraFile = file
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            systemCameraLauncher.launch(uri)
        }.onFailure { err ->
            Toast.makeText(context, "Camera unavailable: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            showLiveScanner = true
        } else {
            launchSystemCameraFallback()
        }
    }

    fun launchLiveOrFallbackScanner() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            showLiveScanner = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ ->
        vm.runSqueeze()
    }

    val totalInputBytes = inputs.sumOf { it.sizeBytes }
    val hasPdfInput = inputs.any { it.kind == InputKind.PDF }
    val firstPdfInput = inputs.firstOrNull { it.kind == InputKind.PDF }
    val allWorkflows = remember(vm.customProfiles.toList()) {
        vm.customProfiles.toList() + SettingsStore.BUILT_IN_PROFILES
    }
    val activePreset = QuickPreset.entries.firstOrNull {
        it.quality == prefs.quality &&
            it.maxDim == prefs.maxDim &&
            it.budgetBytes == prefs.targetMaxBytes
    }
    val activeWorkflow = allWorkflows.firstOrNull { wf ->
        wf.target == prefs.target &&
            wf.quality == prefs.quality &&
            wf.maxDim == prefs.maxDim &&
            wf.targetMaxBytes == prefs.targetMaxBytes &&
            wf.flattenPdf == prefs.flattenPdf &&
            wf.pdfSplitMode == prefs.pdfSplitMode &&
            wf.scanFilter == vm.globalScanFilter &&
            wf.searchablePdf == prefs.searchablePdf &&
            wf.watermarkText == prefs.watermarkText
    }

    fun triggerSqueeze() {
        val lockedItem = inputs.firstOrNull { it.isPasswordLocked && it.pdfPassword == null }
        if (lockedItem != null) {
            runAfterUnlock = true
            passwordPromptItem = lockedItem
            return
        }
        val needsBgService = inputs.size >= 2 ||
            inputs.any { it.kind == InputKind.PDF || it.sizeBytes > 2_000_000L } ||
            prefs.searchablePdf
        if (needsBgService &&
            !askedNotifOnce &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotifOnce = true
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.runSqueeze()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                LargeTopAppBar(
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    title = {
                        Column {
                            Text("Squeeze", fontWeight = FontWeight.Bold)
                            if (scrollBehavior.state.collapsedFraction < 0.5f) {
                                val subtitle = when {
                                    activeSection == AppSection.RECORDS && docs.isNotEmpty() ->
                                        "${docs.size} processed • ${SizeUtils.formatSize(stats.totalSavedBytes)} saved"
                                    activeSection == AppSection.RECORDS ->
                                        "Processed documents by source"
                                    summary != null && summary.savedBytes > 0L ->
                                        "Saved ${SizeUtils.formatSize(summary.savedBytes)} (-${summary.savedPct.roundToInt()}%)"
                                    inputs.isNotEmpty() ->
                                        "${inputs.size} file${if (inputs.size == 1) "" else "s"} • ${SizeUtils.formatSize(totalInputBytes)}"
                                    stats.totalSavedBytes > 0L ->
                                        "Saved ${SizeUtils.formatSize(stats.totalSavedBytes)} total • Runs locally"
                                    else ->
                                        "On-device image & PDF scanner"
                                }
                                AnimatedContent(
                                    targetState = subtitle,
                                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                                    label = "headerSubtitle",
                                ) { text ->
                                    Text(
                                        text = text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        val transferActive = vm.lanDropUrl != null
                        Surface(
                            color = if (transferActive) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { showLanDropDialog = true },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (transferActive) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary),
                                    )
                                } else {
                                    Icon(
                                        AppIcons.Rounded.Wifi,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Text(
                                    "Transfer",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (transferActive) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            }
                        }
                        IconButton(onClick = { showSettingsSheet = true }) {
                            Icon(Icons.Rounded.Settings, contentDescription = "Preferences")
                        }
                    },
                )
            },
            bottomBar = {
                AnimatedVisibility(
                    visible = (activeSection == AppSection.COMPRESS && inputs.isNotEmpty()) || isProcessing,
                    enter = expandVertically(
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    ) + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    StickyActionBar(
                        isProcessing = isProcessing,
                        isCancelling = vm.isCancelling,
                        progressFraction = vm.progressFraction,
                        progressText = vm.progressText,
                        fileCount = inputs.size,
                        totalInputBytes = totalInputBytes,
                        estimatedBytes = vm.estimatedOutputBytes,
                        isEstimating = vm.isEstimating,
                        onCancel = vm::cancelSqueeze,
                        onSqueeze = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            triggerSqueeze()
                        },
                    )
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SectionSwitcherBar(
                    selected = activeSection,
                    recordsCount = docs.size,
                    onSelect = { next ->
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        activeSection = next
                    },
                )

                // Persistent Transfer status banner accessible across all tabs (Compress, Tools, Records)
                AnimatedVisibility(
                    visible = vm.lanDropUrl != null,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    val activeUrl = vm.lanDropUrl.orEmpty()
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { showLanDropDialog = true },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    AppIcons.Rounded.Wifi,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column {
                                    Text(
                                        "Transfer Live • $activeUrl",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val modeNote = if (prefs.lanUseTls) {
                                        prefs.transferDestination.label
                                    } else if (vm.lanPinEnabled && vm.lanSessionPin.isNotEmpty()) {
                                        "PIN ${vm.lanSessionPin}"
                                    } else {
                                        "Tap for QR"
                                    }
                                    val recLabel = if (vm.lanDropReceivedCount > 0) {
                                        "${vm.lanDropReceivedCount} received • $modeNote"
                                    } else {
                                        "$modeNote • Tap for QR & CLI"
                                    }
                                    Text(
                                        recLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                    )
                                }
                            }
                            TextButton(onClick = vm::stopLanDrop) {
                                Text(
                                    "Stop",
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }

                AnimatedContent(
                    targetState = activeSection,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "workspaceSection",
                ) { section ->
                    when (section) {
                        AppSection.RECORDS -> {
                            ProcessedDocsSection(
                                stats = stats,
                                docs = docs,
                                onPreviewDoc = { rec, file ->
                                    previewDocId = rec.id
                                    previewItem = SqueezeResultItem(
                                        outputFile = file,
                                        displayName = rec.outputName,
                                        mimeType = rec.mimeType,
                                        inputBytes = rec.inputBytes,
                                        outputBytes = rec.outputBytes,
                                        note = rec.note,
                                        origin = rec.origin,
                                        originDetail = rec.originDetail,
                                        sourceNames = rec.sourceNames,
                                    )
                                },
                                onShareDoc = { rec, file ->
                                    val shareIntent = SqueezeEngine.buildShareSingleFileIntent(
                                        context,
                                        file,
                                        rec.mimeType,
                                    )
                                    context.startActivity(Intent.createChooser(shareIntent, "Share ${rec.outputName}"))
                                },
                                onSaveDoc = { rec, file ->
                                    scope.launch {
                                        val saved = withContext(Dispatchers.IO) {
                                            runCatching {
                                                SqueezeEngine.saveFileToDownloads(context, file, rec.outputName, rec.mimeType)
                                            }.getOrDefault(false)
                                        }
                                        if (saved) {
                                            vm.markRecordSaved(rec.id)
                                        }
                                        Toast.makeText(
                                            context,
                                            if (saved) "Saved ${rec.outputName} to Downloads/Squeeze" else "Could not save file",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                },
                                onDeleteDoc = { rec -> vm.deleteProcessedDoc(rec.id) },
                                onClearAll = {
                                    vm.clearHistory()
                                    Toast.makeText(context, "Cleared processed records", Toast.LENGTH_SHORT).show()
                                },
                                onStartSqueezing = { activeSection = AppSection.COMPRESS },
                            )
                        }

                        AppSection.TOOLS -> {
                            val activeTool = vm.activePdfTool
                            val hasMatchInCompress = if (activeTool == PdfToolKind.MERGE) {
                                inputs.isNotEmpty()
                            } else {
                                inputs.any { it.kind == InputKind.PDF }
                            }
                            val recentPdfs = remember(docs.toList()) {
                                docs.filter { it.isPdf && HistoryStore.existingFileFor(it) != null }
                            }
                            PdfToolboxSection(
                                activeTool = activeTool,
                                toolInputs = vm.toolInputs,
                                compressQueueHasMatch = hasMatchInCompress,
                                recentPdfDocs = recentPdfs,
                                toolSummary = vm.toolSummary,
                                isProcessing = isProcessing,
                                onSelectTool = vm::selectPdfTool,
                                onBackToGrid = vm::closePdfTool,
                                onPickToolPdfs = { toolPdfPicker.launch(arrayOf("application/pdf")) },
                                onPickToolImages = {
                                    toolImagePicker.launch(
                                        arrayOf("image/jpeg", "image/jpg", "image/png", "image/webp", "image/heic", "image/heif"),
                                    )
                                },
                                onUseFromQueue = vm::useCompressQueueForTool,
                                onUseRecentDoc = { rec ->
                                    val existing = HistoryStore.existingFileFor(rec)
                                    if (existing != null) {
                                        vm.stageFileIntoTool(
                                            file = existing,
                                            displayName = rec.outputName,
                                            mimeType = rec.mimeType,
                                            replace = activeTool != PdfToolKind.MERGE,
                                        )
                                    }
                                },
                                onUnlockInput = { lockedItem ->
                                    unlockForTool = true
                                    runAfterUnlock = false
                                    passwordPromptItem = lockedItem
                                },
                                onMoveInput = vm::moveToolInput,
                                onRemoveInput = vm::removeToolInput,
                                onClearInputs = vm::clearToolInputs,
                                onRunTool = vm::runPdfTool,
                                onPreviewResult = { previewItem = it },
                                onShareResult = { res ->
                                    val shareIntent = SqueezeEngine.buildShareIntent(context, listOf(res))
                                    context.startActivity(Intent.createChooser(shareIntent, "Share ${res.displayName}"))
                                },
                                onSaveResult = { res -> saveItemsToDownloads(listOf(res)) },
                                onSaveAllResults = ::saveItemsToDownloads,
                                onShareZipResults = ::shareZipItems,
                                onReuseOutputInTool = { res ->
                                    vm.stageFileIntoTool(
                                        file = res.outputFile,
                                        displayName = res.displayName,
                                        mimeType = res.mimeType,
                                        replace = activeTool != PdfToolKind.MERGE,
                                    )
                                },
                                onSendOutputToCompress = { res ->
                                    vm.stageFileIntoCompress(
                                        file = res.outputFile,
                                        displayName = res.displayName,
                                        mimeType = res.mimeType,
                                    )
                                    activeSection = AppSection.COMPRESS
                                },
                            )
                        }

                        AppSection.COMPRESS -> {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // 1. Clean Intake Card (Focused grid when empty, Ordered Queue when populated)
                AnimatedContent(
                    targetState = inputs.isEmpty(),
                    transitionSpec = {
                        (fadeIn() + scaleIn(initialScale = 0.97f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)))
                            .togetherWith(fadeOut() + scaleOut(targetScale = 0.97f))
                    },
                    label = "emptyOrQueue",
                ) { isEmpty ->
                    val supportedImageMimes = arrayOf(
                        "image/jpeg",
                        "image/jpg",
                        "image/png",
                        "image/webp",
                        "image/heic",
                        "image/heif",
                    )
                    if (isEmpty) {
                        EmptyPickerBlock(
                            onPickImages = { imagePicker.launch(supportedImageMimes) },
                            onPickPdfs = { pdfPicker.launch(arrayOf("application/pdf")) },
                            onScanCamera = ::launchLiveOrFallbackScanner,
                        )
                    } else {
                        QueueFocusBlock(
                            inputs = inputs,
                            showMergeOrder = prefs.target == OutputTarget.PDF && inputs.size > 1,
                            isProcessing = isProcessing,
                            onPickImages = { imagePicker.launch(supportedImageMimes) },
                            onPickPdfs = { pdfPicker.launch(arrayOf("application/pdf")) },
                            onScanCamera = ::launchLiveOrFallbackScanner,
                            onTapItem = { item ->
                                when {
                                    item.kind == InputKind.IMAGE -> cropItem = item
                                    item.isPasswordLocked && item.pdfPassword == null -> {
                                        runAfterUnlock = false
                                        passwordPromptItem = item
                                    }
                                    item.kind == InputKind.PDF -> pagePickerItem = item
                                }
                            },
                            onMove = { from, to -> vm.moveInput(from, to) },
                            onRemove = { item -> vm.removeInput(item) },
                            onClear = { vm.clearInputs() },
                        )
                    }
                }

                // 2. Focused Output Settings Card (No scrolling chips or stacked drawers)
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Output",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            FilledTonalButton(
                                onClick = { showWorkflowsSheet = true },
                                enabled = !isProcessing,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Icon(AppIcons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    activeWorkflow?.name ?: "Workflows",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        FormatSegmentedBar(
                            selected = prefs.target,
                            enabled = !isProcessing,
                            onSelect = { t ->
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.updatePrefs { it.copy(target = t) }
                            },
                        )

                        if (firstPdfInput != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = vm.pageRangeSpec,
                                    onValueChange = { vm.pageRangeSpec = it },
                                    enabled = !isProcessing,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    label = { Text("Pages") },
                                    placeholder = { Text("All pages (e.g. 1-3, 5)") },
                                    modifier = Modifier.weight(1f),
                                )
                                FilledTonalButton(
                                    onClick = {
                                        if (firstPdfInput.isPasswordLocked && firstPdfInput.pdfPassword == null) {
                                            runAfterUnlock = false
                                            passwordPromptItem = firstPdfInput
                                        } else {
                                            pagePickerItem = firstPdfInput
                                        }
                                    },
                                    enabled = !isProcessing,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.height(54.dp),
                                ) {
                                    Icon(AppIcons.Rounded.Pages, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Pick")
                                }
                            }
                        }

                        PresetGrid(
                            selected = activePreset,
                            enabled = !isProcessing,
                            onSelect = { preset ->
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.updatePrefs {
                                    it.copy(
                                        quality = preset.quality,
                                        maxDim = preset.maxDim,
                                        targetMaxBytes = preset.budgetBytes,
                                    )
                                }
                            },
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

                        val customizeSummary = buildString {
                            append("${prefs.quality}%")
                            append(prefs.maxDim?.let { " • ${it}px" } ?: " • Full")
                            prefs.targetMaxBytes?.let { append(" • <= ${SizeUtils.formatSize(it)}") }
                            if (vm.globalScanFilter != ScanFilter.NONE) append(" • ${vm.globalScanFilter.label}")
                            if (prefs.searchablePdf) append(" • OCR")
                            if (prefs.watermarkText.isNotBlank()) append(" • Watermark")
                            if (vm.outputPdfPassword.isNotEmpty()) append(" • Locked")
                            if (prefs.pdfSplitMode != PdfSplitMode.OFF) append(" • ${prefs.pdfSplitMode.label}")
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = !isProcessing) { showCustomizeSheet = true }
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    AppIcons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Column {
                                    Text(
                                        "Customize",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        customizeSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Icon(
                                AppIcons.Rounded.ChevronRight,
                                contentDescription = "Open customization options",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // 3. Compression Summary & Results
                AnimatedVisibility(
                    visible = summary != null,
                    enter = expandVertically(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioLowBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    ) + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    summary?.let { res ->
                        ResultsBlock(
                            summary = res,
                            selectedPaths = vm.selectedResultPaths,
                            onToggleSelect = vm::toggleResultSelection,
                            onSelectAll = vm::selectAllResults,
                            onPreviewResult = { item -> previewItem = item },
                            onShareSelected = {
                                val chosen = vm.selectedResults()
                                if (chosen.isNotEmpty()) {
                                    val shareIntent = SqueezeEngine.buildShareIntent(context, chosen)
                                    context.startActivity(Intent.createChooser(shareIntent, "Share squeezed files"))
                                }
                            },
                            onSaveSelected = {
                                saveItemsToDownloads(vm.selectedResults())
                            },
                            onShareZip = {
                                shareZipItems(vm.selectedResults())
                            },
                        )
                    }
                }
                        }
                    }
                }
                }

                Text(
                    text = "Squeeze v${BuildConfig.VERSION_NAME} • Everything runs locally",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = 8.dp),
                )
            }
        }

        // Fullscreen Live Multi-Page CameraX Scanner Overlay
        AnimatedVisibility(
            visible = showLiveScanner,
            enter = fadeIn() + scaleIn(initialScale = 0.96f),
            exit = fadeOut() + scaleOut(targetScale = 0.96f),
        ) {
            LiveScannerOverlay(
                initialFilter = vm.globalScanFilter,
                onFallbackSystemCamera = {
                    showLiveScanner = false
                    launchSystemCameraFallback()
                },
                onFinishPages = { pages ->
                    showLiveScanner = false
                    vm.addScannedPages(pages)
                    Toast.makeText(
                        context,
                        "Added ${pages.size} scanned page${if (pages.size == 1) "" else "s"}",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onDismiss = { showLiveScanner = false },
            )
        }
    }

    if (showWorkflowsSheet) {
        WorkflowsSheet(
            workflows = allWorkflows,
            activeWorkflowId = activeWorkflow?.id,
            onApply = { wf ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                vm.applyWorkflow(wf)
            },
            onSaveCurrent = {
                showWorkflowsSheet = false
                showSaveWorkflowDialog = true
            },
            onDeleteCustom = vm::deleteCustomProfile,
            onDismiss = { showWorkflowsSheet = false },
        )
    }

    if (showCustomizeSheet) {
        val defaultPdfPlaceholder = if (inputs.size == 1) {
            "${inputs.first().name.substringBeforeLast('.')}.pdf"
        } else {
            "squeezed_bundle.pdf"
        }
        CustomizeSheet(
            prefs = prefs,
            globalScanFilter = vm.globalScanFilter,
            customPdfName = vm.customPdfName,
            outputPdfPassword = vm.outputPdfPassword,
            hasPdfInput = hasPdfInput,
            hasInputs = inputs.isNotEmpty(),
            defaultPdfNamePlaceholder = defaultPdfPlaceholder,
            isProcessing = isProcessing,
            isSuggestingName = vm.isSuggestingName,
            onUpdatePrefs = vm::updatePrefs,
            onUpdateScanFilter = vm::updateScanFilter,
            onPdfNameChange = { vm.customPdfName = it },
            onSuggestPdfName = {
                vm.suggestPdfName {
                    Toast.makeText(context, "No heading detected to suggest name", Toast.LENGTH_SHORT).show()
                }
            },
            onPasswordChange = { vm.outputPdfPassword = it },
            onOpenCustomBudget = { showCustomBudgetDialog = true },
            onOpenCustomWatermark = { showCustomWatermarkDialog = true },
            onDismiss = { showCustomizeSheet = false },
        )
    }

    if (showCustomBudgetDialog) {
        CustomSizeDialog(
            onDismiss = { showCustomBudgetDialog = false },
            onConfirm = { bytes ->
                vm.updatePrefs { it.copy(targetMaxBytes = bytes) }
                showCustomBudgetDialog = false
            },
        )
    }

    if (showCustomWatermarkDialog) {
        TextPromptDialog(
            title = "Custom watermark",
            label = "Watermark text",
            initialValue = prefs.watermarkText,
            placeholder = "e.g. INTERNAL COPY",
            onDismiss = { showCustomWatermarkDialog = false },
            onConfirm = { text ->
                vm.updatePrefs { it.copy(watermarkText = text.trim()) }
                showCustomWatermarkDialog = false
            },
        )
    }

    if (showSaveWorkflowDialog) {
        TextPromptDialog(
            title = "Save workflow",
            label = "Workflow name",
            initialValue = "",
            placeholder = "e.g. Visa PDF < 1 MB",
            onDismiss = { showSaveWorkflowDialog = false },
            onConfirm = { name ->
                vm.saveCurrentWorkflow(name)
                showSaveWorkflowDialog = false
                Toast.makeText(context, "Saved workflow '$name'", Toast.LENGTH_SHORT).show()
            },
        )
    }

    if (showSettingsSheet) {
        SettingsSheet(
            prefs = prefs,
            cacheBytes = vm.cacheBytes,
            stats = vm.lifetimeStats,
            onUpdatePrefs = vm::updatePrefs,
            onOpenHistory = {
                showSettingsSheet = false
                activeSection = AppSection.RECORDS
            },
            onClearCache = {
                vm.clearAllCache()
                Toast.makeText(context, "Cleared temporary cache", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showSettingsSheet = false },
        )
    }

    if (showLanDropDialog) {
        LanDropDialog(
            serverUrl = vm.lanDropUrl,
            qrUrl = vm.lanDropQrUrl,
            alternativeUrls = vm.lanAlternativeUrls,
            endpoints = vm.lanEndpoints,
            useTls = prefs.lanUseTls,
            certShortFingerprint = vm.lanCertShortFingerprint,
            mdnsName = vm.lanMdnsName,
            destination = prefs.transferDestination,
            customFolderLabel = prefs.customTransferFolderLabel,
            hotspotStatus = vm.hotspotStatus,
            receivedTransfers = vm.receivedTransfers.toList(),
            serverError = vm.lanDropError,
            receivedCount = vm.lanDropReceivedCount,
            pinEnabled = vm.lanPinEnabled,
            sessionPin = vm.lanSessionPin,
            onToggleTlsMode = vm::updateLanUseTls,
            onTogglePin = vm::updateLanPinEnabled,
            onSelectDestination = vm::updateTransferDestination,
            onPickCustomFolder = {
                unlockedCheckSuppressOnStop = true
                customFolderPicker.launch(null)
            },
            onToggleLocalHotspot = {
                if (vm.hotspotStatus.active) {
                    vm.stopLocalHotspot()
                } else if (vm.hotspotController.hasHotspotPermission()) {
                    vm.startLocalHotspot()
                } else {
                    unlockedCheckSuppressOnStop = true
                    hotspotPermissionLauncher.launch(vm.hotspotController.requiredPermissions())
                }
            },
            onOpenTetherSettings = {
                unlockedCheckSuppressOnStop = true
                if (!DirectHotspotController.openTetherSettings(context)) {
                    unlockedCheckSuppressOnStop = false
                    Toast.makeText(context, "Open system Hotspot or USB Tethering settings", Toast.LENGTH_SHORT).show()
                }
            },
            onRefreshNetwork = vm::refreshLanEndpoints,
            onCompressTransfer = { entry ->
                val ok = vm.stageReceivedTransferIntoCompress(entry)
                if (ok) {
                    showLanDropDialog = false
                    activeSection = AppSection.COMPRESS
                } else {
                    Toast.makeText(context, "File is no longer accessible", Toast.LENGTH_SHORT).show()
                }
            },
            onStartServer = vm::startLanDropIfNeeded,
            onStopServer = vm::stopLanDrop,
            onDismiss = { showLanDropDialog = false },
        )
    }

    cropItem?.let { item ->
        val imgCount = inputs.count { it.kind == InputKind.IMAGE }
        CropImageDialog(
            item = item,
            totalImageCount = imgCount,
            onDismiss = { cropItem = null },
            onApply = { rot, quad, filter, redactions ->
                vm.updateImageEdits(item.id, rot, quad, filter, redactions)
                cropItem = null
            },
            onApplyAllImages = { rot, filter ->
                vm.applyEditsToAllImages(rot, filter)
                cropItem = null
                Toast.makeText(context, "Applied edits to all $imgCount images", Toast.LENGTH_SHORT).show()
            },
        )
    }

    pagePickerItem?.let { pdfItem ->
        PdfPagePickerDialog(
            item = pdfItem,
            initialSpec = vm.pageRangeSpec,
            onDismiss = { pagePickerItem = null },
            onApply = { spec ->
                vm.pageRangeSpec = spec
                pagePickerItem = null
                vm.scheduleEstimate()
            },
        )
    }

    passwordPromptItem?.let { locked ->
        PdfPasswordDialog(
            fileName = locked.name,
            onDismiss = {
                passwordPromptItem = null
                runAfterUnlock = false
                unlockForTool = false
            },
            onUnlock = { pwd ->
                val ok = if (unlockForTool) {
                    vm.unlockToolPdf(locked.id, pwd)
                } else {
                    vm.unlockPdf(locked.id, pwd)
                }
                if (ok) {
                    val triggerNow = runAfterUnlock && !unlockForTool
                    passwordPromptItem = null
                    runAfterUnlock = false
                    unlockForTool = false
                    if (triggerNow) {
                        triggerSqueeze()
                    }
                }
                ok
            },
        )
    }

    previewItem?.let { item ->
        ResultPreviewDialog(
            item = item,
            onDismiss = {
                previewItem = null
                previewDocId = null
            },
            onOpenExternal = {
                val viewIntent = SqueezeEngine.buildViewIntent(context, item)
                runCatching { context.startActivity(viewIntent) }.onFailure {
                    Toast.makeText(context, "No app found to open ${item.displayName}", Toast.LENGTH_SHORT).show()
                }
            },
            onSave = {
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            SqueezeEngine.saveFileToDownloads(context, item.outputFile, item.displayName, item.mimeType)
                        }.getOrDefault(false)
                    }
                    if (saved) {
                        previewDocId?.let { vm.markRecordSaved(it) } ?: vm.markResultItemsSaved(listOf(item))
                    }
                    Toast.makeText(
                        context,
                        if (saved) "Saved ${item.displayName} to Downloads/Squeeze" else "Could not save file",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            onShare = {
                val shareIntent = SqueezeEngine.buildShareIntent(context, listOf(item))
                context.startActivity(Intent.createChooser(shareIntent, "Share ${item.displayName}"))
            },
        )
    }
}

@Composable
private fun SectionSwitcherBar(
    selected: AppSection,
    recordsCount: Int,
    onSelect: (AppSection) -> Unit,
) {
    val entries = AppSection.entries
    val selectedIdx = entries.indexOf(selected).coerceAtLeast(0)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
        ) {
            val pillWidth = maxWidth / entries.size
            val indicatorOffset by animateDpAsState(
                targetValue = pillWidth * selectedIdx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                label = "sectionSlide",
            )

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(pillWidth)
                    .height(38.dp),
            ) {}

            Row(modifier = Modifier.fillMaxWidth()) {
                entries.forEach { section ->
                    val isSelected = selected == section
                    val label = if (section == AppSection.RECORDS && recordsCount > 0) {
                        "${section.label} ($recordsCount)"
                    } else {
                        section.label
                    }
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        label = "sectionTextColor",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelect(section) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            maxLines = 1,
                            softWrap = false,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = textColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetGrid(
    selected: QuickPreset?,
    enabled: Boolean,
    onSelect: (QuickPreset) -> Unit,
) {
    val rows = QuickPreset.entries.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pair.forEach { preset ->
                    val isSelected = selected == preset
                    val bg by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "presetBg",
                    )
                    val titleColor = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    Surface(
                        color = bg,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .tactilePress(enabled = enabled, pressedScale = 0.96f) { onSelect(preset) },
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = preset.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = titleColor,
                            )
                            Text(
                                text = preset.spec,
                                style = MaterialTheme.typography.bodySmall,
                                color = titleColor.copy(alpha = 0.78f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultsBlock(
    summary: BatchSummary,
    selectedPaths: List<String>,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onPreviewResult: (SqueezeResultItem) -> Unit,
    onShareSelected: () -> Unit,
    onSaveSelected: () -> Unit,
    onShareZip: () -> Unit,
) {
    val targetPct = summary.savedPct.roundToInt().coerceAtLeast(0)
    val animatedPct by animateIntAsState(
        targetValue = targetPct,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "savedPct",
    )
    val targetRatio = if (summary.totalInputBytes > 0L) {
        (summary.totalOutputBytes.toFloat() / summary.totalInputBytes.toFloat()).coerceIn(0.06f, 1f)
    } else {
        1f
    }
    val animatedRatio by animateFloatAsState(
        targetValue = targetRatio,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "ratioBar",
    )

    val multiItem = summary.items.size > 1
    val selectedCount = if (selectedPaths.isEmpty()) summary.items.size else selectedPaths.size

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (summary.items.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "${SizeUtils.formatSize(summary.totalInputBytes)} → ${SizeUtils.formatSize(summary.totalOutputBytes)}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (summary.savedBytes > 0L) {
                                "Saved ${SizeUtils.formatSize(summary.savedBytes)}"
                            } else {
                                "Already optimal"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (summary.savedBytes > 0L) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                "-$animatedPct%",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedRatio)
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "Processing failed",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        "Could not process ${SizeUtils.formatSize(summary.totalInputBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (summary.items.isNotEmpty()) {
                if (multiItem) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "$selectedCount of ${summary.items.size} selected",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (selectedCount < summary.items.size) {
                            TextButton(onClick = onSelectAll) {
                                Text("Select all")
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onShareSelected,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (multiItem && selectedCount < summary.items.size) "Share ($selectedCount)" else "Share",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    FilledTonalButton(
                        onClick = onSaveSelected,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(AppIcons.Rounded.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (multiItem && selectedCount < summary.items.size) "Save ($selectedCount)" else "Save",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (multiItem) {
                        FilledTonalButton(
                            onClick = onShareZip,
                            modifier = Modifier.height(50.dp),
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Icon(AppIcons.Rounded.FolderZip, contentDescription = "Share as ZIP")
                            Spacer(Modifier.width(4.dp))
                            Text("ZIP", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                summary.items.forEach { out ->
                    val pctSaved = if (out.inputBytes > 0L && out.outputBytes < out.inputBytes) {
                        ((out.inputBytes - out.outputBytes).toDouble() / out.inputBytes * 100.0).roundToInt()
                    } else {
                        0
                    }
                    val path = out.outputFile.absolutePath
                    val isSelected = selectedPaths.isEmpty() || path in selectedPaths

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .tactilePress(pressedScale = 0.985f) { onPreviewResult(out) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (multiItem) {
                                Box(
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        )
                                        .border(
                                            width = 1.8.dp,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            shape = CircleShape,
                                        )
                                        .clickable { onToggleSelect(path) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            }
                            MediaThumbnail(
                                file = out.outputFile,
                                isPdf = out.mimeType == "application/pdf",
                                size = 46.dp,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    out.displayName,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                val detail = buildString {
                                    if (out.inputBytes > 0L) {
                                        append("${SizeUtils.formatSize(out.inputBytes)} → ")
                                    }
                                    append(SizeUtils.formatSize(out.outputBytes))
                                    if (out.note.isNotBlank()) {
                                        append(" • ${out.note}")
                                    }
                                }
                                Text(
                                    detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                color = if (pctSaved > 0) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(
                                    text = if (pctSaved > 0) "-$pctSaved%" else "Compare",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (pctSaved > 0) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (summary.warnings.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        summary.warnings.forEach { warn ->
                            Text(
                                warn,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
            }

            if (summary.errors.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        summary.errors.forEach { err ->
                            Text(
                                err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StickyActionBar(
    isProcessing: Boolean,
    isCancelling: Boolean,
    progressFraction: Float,
    progressText: String,
    fileCount: Int,
    totalInputBytes: Long,
    estimatedBytes: Long?,
    isEstimating: Boolean,
    onCancel: () -> Unit,
    onSqueeze: () -> Unit,
) {
    val smoothProgress by animateFloatAsState(
        targetValue = progressFraction.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "stickyProgress",
    )

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 6.dp,
        shadowElevation = 10.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isProcessing) {
                LinearProgressIndicator(
                    progress = { smoothProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp)),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (isCancelling) "Cancelling..." else "Squeezing $progressText",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(12.dp))
                    OutlinedButton(
                        onClick = onCancel,
                        enabled = !isCancelling,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            if (isCancelling) "Cancelling" else "Cancel",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                val estLabel = when {
                    isEstimating -> "Estimating output size..."
                    estimatedBytes != null && totalInputBytes > 0L -> {
                        val pct = (((totalInputBytes - estimatedBytes).toDouble() / totalInputBytes) * 100.0)
                            .roundToInt()
                            .coerceAtLeast(0)
                        if (pct > 0) {
                            "Estimated ~${SizeUtils.formatSize(estimatedBytes)} (-$pct%)"
                        } else {
                            "Estimated ~${SizeUtils.formatSize(estimatedBytes)}"
                        }
                    }
                    else -> ""
                }
                if (estLabel.isNotEmpty()) {
                    AnimatedContent(
                        targetState = estLabel,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "estFade",
                    ) { label ->
                        Text(
                            label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                val sizeSuffix = if (totalInputBytes > 0L) " • ${SizeUtils.formatSize(totalInputBytes)}" else ""
                Button(
                    onClick = onSqueeze,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Icon(AppIcons.Rounded.Compress, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Squeeze $fileCount file${if (fileCount == 1) "" else "s"}$sizeSuffix",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatSegmentedBar(
    selected: OutputTarget,
    enabled: Boolean,
    onSelect: (OutputTarget) -> Unit,
) {
    val entries = OutputTarget.entries
    val selectedIdx = entries.indexOf(selected).coerceAtLeast(0)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
        ) {
            val pillWidth = maxWidth / entries.size
            val indicatorOffset by animateDpAsState(
                targetValue = pillWidth * selectedIdx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                label = "formatSlide",
            )

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(pillWidth)
                    .height(36.dp),
            ) {}

            Row(modifier = Modifier.fillMaxWidth()) {
                entries.forEach { target ->
                    val isSelected = selected == target
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        label = "formatTextColor",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = enabled) { onSelect(target) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = target.label,
                            maxLines = 1,
                            softWrap = false,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = textColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TextPromptDialog(
    title: String,
    label: String,
    initialValue: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(label) },
                placeholder = { Text(placeholder) },
            )
        },
        confirmButton = {
            TextButton(
                enabled = text.trim().isNotEmpty(),
                onClick = { onConfirm(text.trim()) },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun CustomSizeDialog(
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit,
) {
    var inputText by remember { mutableStateOf("300") }
    var useMb by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Target max size") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { raw -> inputText = raw.filter { it.isDigit() || it == '.' } },
                    label = { Text(if (useMb) "Size in MB" else "Size in KB") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !useMb,
                        onClick = { useMb = false },
                        label = { Text("KB") },
                    )
                    FilterChip(
                        selected = useMb,
                        onClick = { useMb = true },
                        label = { Text("MB") },
                    )
                }
            }
        },
        confirmButton = {
            val parsed = inputText.toDoubleOrNull()
            val validBytes = parsed?.takeIf { it > 0 }?.let {
                (it * if (useMb) 1_000_000.0 else 1_000.0).roundToInt().toLong()
            }
            TextButton(
                enabled = validBytes != null && validBytes > 0L,
                onClick = { validBytes?.let(onConfirm) },
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun PdfPasswordDialog(
    fileName: String,
    onDismiss: () -> Unit,
    onUnlock: suspend (String) -> Boolean,
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Unlock PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    fileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = {
                        password = it
                        errorMsg = null
                    },
                    singleLine = true,
                    enabled = !checking,
                    label = { Text("PDF password") },
                    isError = errorMsg != null,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                if (visible) AppIcons.Rounded.VisibilityOff else AppIcons.Rounded.Visibility,
                                contentDescription = if (visible) "Hide password" else "Show password",
                            )
                        }
                    },
                )
                errorMsg?.let { msg ->
                    Text(
                        msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = password.isNotEmpty() && !checking,
                onClick = {
                    scope.launch {
                        checking = true
                        val ok = onUnlock(password)
                        checking = false
                        if (!ok) {
                            errorMsg = "Incorrect password"
                        }
                    }
                },
            ) {
                Text(if (checking) "Checking..." else "Unlock")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !checking) {
                Text("Cancel")
            }
        },
    )
}
