package dev.squeeze.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.squeeze.app.BatchSummary
import dev.squeeze.app.InputItem
import dev.squeeze.app.InputKind
import dev.squeeze.app.OutputTarget
import dev.squeeze.app.PageNumberConfig
import dev.squeeze.app.PageNumberFormat
import dev.squeeze.app.PageNumberPosition
import dev.squeeze.app.PdfPageEdit
import dev.squeeze.app.PdfSplitMode
import dev.squeeze.app.PdfToolKind
import dev.squeeze.app.PdfToolRequest
import dev.squeeze.app.ProcessedDocRecord
import dev.squeeze.app.SizeUtils
import dev.squeeze.app.SqueezeResultItem
import java.io.File
import kotlin.math.roundToInt

@Composable
fun PdfToolboxSection(
    activeTool: PdfToolKind?,
    toolInputs: List<InputItem>,
    compressQueueHasMatch: Boolean,
    recentPdfDocs: List<ProcessedDocRecord>,
    toolSummary: BatchSummary?,
    isProcessing: Boolean,
    onSelectTool: (PdfToolKind) -> Unit,
    onBackToGrid: () -> Unit,
    onPickToolPdfs: () -> Unit,
    onPickToolImages: () -> Unit,
    onUseFromQueue: () -> Unit,
    onUseRecentDoc: (ProcessedDocRecord) -> Unit,
    onUnlockInput: (InputItem) -> Unit,
    onMoveInput: (Int, Int) -> Unit,
    onRemoveInput: (InputItem) -> Unit,
    onClearInputs: () -> Unit,
    onRunTool: (PdfToolKind, PdfToolRequest) -> Unit,
    onPreviewResult: (SqueezeResultItem) -> Unit,
    onShareResult: (SqueezeResultItem) -> Unit,
    onSaveResult: (SqueezeResultItem) -> Unit,
    onSaveAllResults: (List<SqueezeResultItem>) -> Unit,
    onShareZipResults: (List<SqueezeResultItem>) -> Unit,
    onReuseOutputInTool: (SqueezeResultItem) -> Unit,
    onSendOutputToCompress: (SqueezeResultItem) -> Unit,
) {
    AnimatedContent(
        targetState = activeTool,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "pdfToolboxFlow",
    ) { tool ->
        if (tool == null) {
            PdfToolGrid(onSelectTool = onSelectTool)
        } else {
            PdfActiveToolWorkspace(
                tool = tool,
                toolInputs = toolInputs,
                compressQueueHasMatch = compressQueueHasMatch,
                recentPdfDocs = recentPdfDocs,
                toolSummary = toolSummary,
                isProcessing = isProcessing,
                onBackToGrid = onBackToGrid,
                onPickToolPdfs = onPickToolPdfs,
                onPickToolImages = onPickToolImages,
                onUseFromQueue = onUseFromQueue,
                onUseRecentDoc = onUseRecentDoc,
                onUnlockInput = onUnlockInput,
                onMoveInput = onMoveInput,
                onRemoveInput = onRemoveInput,
                onClearInputs = onClearInputs,
                onRunTool = onRunTool,
                onPreviewResult = onPreviewResult,
                onShareResult = onShareResult,
                onSaveResult = onSaveResult,
                onSaveAllResults = onSaveAllResults,
                onShareZipResults = onShareZipResults,
                onReuseOutputInTool = onReuseOutputInTool,
                onSendOutputToCompress = onSendOutputToCompress,
            )
        }
    }
}

@Composable
private fun PdfToolGrid(onSelectTool: (PdfToolKind) -> Unit) {
    val rows = PdfToolKind.entries.chunked(2)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "PDF Toolbox",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Run dedicated PDF tools without recompressing vector text or graphics.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    pair.forEach { tool ->
                        PdfToolGridCard(
                            tool = tool,
                            onClick = { onSelectTool(tool) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfToolGridCard(
    tool: PdfToolKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .tactilePress(pressedScale = 0.96f, onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = iconForTool(tool),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                text = tool.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = tool.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PdfActiveToolWorkspace(
    tool: PdfToolKind,
    toolInputs: List<InputItem>,
    compressQueueHasMatch: Boolean,
    recentPdfDocs: List<ProcessedDocRecord>,
    toolSummary: BatchSummary?,
    isProcessing: Boolean,
    onBackToGrid: () -> Unit,
    onPickToolPdfs: () -> Unit,
    onPickToolImages: () -> Unit,
    onUseFromQueue: () -> Unit,
    onUseRecentDoc: (ProcessedDocRecord) -> Unit,
    onUnlockInput: (InputItem) -> Unit,
    onMoveInput: (Int, Int) -> Unit,
    onRemoveInput: (InputItem) -> Unit,
    onClearInputs: () -> Unit,
    onRunTool: (PdfToolKind, PdfToolRequest) -> Unit,
    onPreviewResult: (SqueezeResultItem) -> Unit,
    onShareResult: (SqueezeResultItem) -> Unit,
    onSaveResult: (SqueezeResultItem) -> Unit,
    onSaveAllResults: (List<SqueezeResultItem>) -> Unit,
    onShareZipResults: (List<SqueezeResultItem>) -> Unit,
    onReuseOutputInTool: (SqueezeResultItem) -> Unit,
    onSendOutputToCompress: (SqueezeResultItem) -> Unit,
) {
    val firstInput = toolInputs.firstOrNull()
    val hasLockedInput = toolInputs.any { it.isPasswordLocked && it.pdfPassword == null }

    // Tool-specific transient state
    var showOrganizerDialog by remember(tool) { mutableStateOf(false) }
    var showSignatureDialog by remember(tool) { mutableStateOf(false) }
    var showPageRangePicker by remember(tool) { mutableStateOf(false) }

    var pageRangeSpec by remember(tool, firstInput?.id) { mutableStateOf("") }
    var splitMode by remember(tool) { mutableStateOf(PdfSplitMode.PER_PAGE) }
    var splitBudgetBytes by remember(tool) { mutableLongStateOf(2_000_000L) }
    var mergeOutputName by remember(tool) { mutableStateOf("") }
    var watermarkText by remember(tool) { mutableStateOf("CONFIDENTIAL") }
    var outputPassword by remember(tool) { mutableStateOf("") }
    var showPassword by remember(tool) { mutableStateOf(false) }
    var numberPos by remember(tool) { mutableStateOf(PageNumberPosition.BOTTOM_CENTER) }
    var numberFmt by remember(tool) { mutableStateOf(PageNumberFormat.OF_TOTAL) }
    var startNumberText by remember(tool) { mutableStateOf("1") }
    var imageTarget by remember(tool) { mutableStateOf(OutputTarget.JPG) }
    var imageMaxDim by remember(tool) { mutableIntStateOf(2200) }
    var imageQuality by remember(tool) { mutableFloatStateOf(88f) }

    Column(
        modifier = Modifier.animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onBackToGrid) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "All tools")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        tool.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        tool.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // Source PDF / files card
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (tool.multiFile) "Input Files (${toolInputs.size})" else "Source PDF",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (toolInputs.isNotEmpty()) {
                        TextButton(onClick = onClearInputs, enabled = !isProcessing) {
                            Text("Clear")
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onPickToolPdfs,
                        enabled = !isProcessing,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(AppIcons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (toolInputs.isEmpty() || tool.multiFile) "Add PDF" else "Change PDF")
                    }
                    if (tool == PdfToolKind.MERGE) {
                        FilledTonalButton(
                            onClick = onPickToolImages,
                            enabled = !isProcessing,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(AppIcons.Rounded.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add Images")
                        }
                    }
                    if (compressQueueHasMatch) {
                        OutlinedButton(
                            onClick = onUseFromQueue,
                            enabled = !isProcessing,
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text("From Compress Queue")
                        }
                    }
                }

                if (toolInputs.isEmpty() && recentPdfDocs.isNotEmpty()) {
                    Text(
                        "Recent PDFs",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        recentPdfDocs.take(4).forEach { doc ->
                            FilterChip(
                                selected = false,
                                onClick = { onUseRecentDoc(doc) },
                                enabled = !isProcessing,
                                label = {
                                    Text(
                                        doc.outputName,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }

                toolInputs.forEachIndexed { idx, item ->
                    val needsUnlock = item.isPasswordLocked && item.pdfPassword == null
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = needsUnlock && !isProcessing) { onUnlockInput(item) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (item.kind == InputKind.PDF) AppIcons.Rounded.PictureAsPdf else AppIcons.Rounded.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    if (needsUnlock) {
                                        "${SizeUtils.formatSize(item.sizeBytes)} • Tap to enter password"
                                    } else {
                                        SizeUtils.formatSize(item.sizeBytes)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (needsUnlock) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (needsUnlock) {
                                IconButton(
                                    onClick = { onUnlockInput(item) },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.Lock, contentDescription = "Unlock PDF", modifier = Modifier.size(18.dp))
                                }
                            }
                            if (tool.multiFile && toolInputs.size > 1) {
                                IconButton(
                                    onClick = { onMoveInput(idx, idx - 1) },
                                    enabled = idx > 0 && !isProcessing,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Move earlier", modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = { onMoveInput(idx, idx + 1) },
                                    enabled = idx < toolInputs.lastIndex && !isProcessing,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Move later", modifier = Modifier.size(16.dp))
                                }
                            }
                            IconButton(
                                onClick = { onRemoveInput(item) },
                                enabled = !isProcessing,
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // Tool options & execute action
        if (toolInputs.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val ready = !isProcessing && !hasLockedInput
                    when (tool) {
                        PdfToolKind.ORGANIZE -> {
                            Text(
                                "Reorder pages, rotate individual pages 90°, duplicate, or delete unwanted pages.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = { showOrganizerDialog = true },
                                enabled = ready && firstInput != null,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(AppIcons.Rounded.Pages, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Open Page Organizer", fontWeight = FontWeight.Bold)
                            }
                        }

                        PdfToolKind.MERGE -> {
                            OutlinedTextField(
                                value = mergeOutputName,
                                onValueChange = { mergeOutputName = it },
                                label = { Text("Output filename (optional)") },
                                placeholder = { Text("merged_bundle") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    onRunTool(
                                        PdfToolKind.MERGE,
                                        PdfToolRequest.Merge(
                                            inputs = toolInputs.toList(),
                                            outputName = mergeOutputName,
                                        ),
                                    )
                                },
                                enabled = ready && toolInputs.size >= 2,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(AppIcons.Rounded.Layers, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (toolInputs.size < 2) "Add at least 2 files to merge" else "Merge ${toolInputs.size} files",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        PdfToolKind.SPLIT -> {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FilterChip(
                                    selected = splitMode == PdfSplitMode.PER_PAGE,
                                    onClick = { splitMode = PdfSplitMode.PER_PAGE },
                                    label = { Text("Every page") },
                                )
                                FilterChip(
                                    selected = splitMode == PdfSplitMode.OFF,
                                    onClick = { splitMode = PdfSplitMode.OFF },
                                    label = { Text("Extract range") },
                                )
                                FilterChip(
                                    selected = splitMode == PdfSplitMode.UNDER_CAP,
                                    onClick = { splitMode = PdfSplitMode.UNDER_CAP },
                                    label = { Text("Split under cap") },
                                )
                            }
                            if (splitMode == PdfSplitMode.UNDER_CAP) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    listOf(
                                        500_000L to "500 KB",
                                        1_000_000L to "1 MB",
                                        2_000_000L to "2 MB",
                                        5_000_000L to "5 MB",
                                    ).forEach { (bytes, label) ->
                                        FilterChip(
                                            selected = splitBudgetBytes == bytes,
                                            onClick = { splitBudgetBytes = bytes },
                                            label = { Text(label) },
                                        )
                                    }
                                }
                            }
                            PageRangeInputRow(
                                pageRangeSpec = pageRangeSpec,
                                onValueChange = { pageRangeSpec = it },
                                onPickVisual = { showPageRangePicker = true },
                                enabled = ready,
                            )
                            Button(
                                onClick = {
                                    val target = firstInput ?: return@Button
                                    onRunTool(
                                        PdfToolKind.SPLIT,
                                        PdfToolRequest.Split(
                                            input = target,
                                            mode = splitMode,
                                            pageRangeSpec = pageRangeSpec,
                                            maxChunkBytes = splitBudgetBytes,
                                        ),
                                    )
                                },
                                enabled = ready && firstInput != null && (splitMode != PdfSplitMode.OFF || pageRangeSpec.isNotBlank()),
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text("Split PDF", fontWeight = FontWeight.Bold)
                            }
                        }

                        PdfToolKind.PAGE_NUMBERS -> {
                            Text("Position", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                PageNumberPosition.entries.forEach { pos ->
                                    FilterChip(
                                        selected = numberPos == pos,
                                        onClick = { numberPos = pos },
                                        label = { Text(pos.label) },
                                    )
                                }
                            }
                            Text("Format", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                PageNumberFormat.entries.forEach { fmt ->
                                    FilterChip(
                                        selected = numberFmt == fmt,
                                        onClick = { numberFmt = fmt },
                                        label = { Text(fmt.label) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = startNumberText,
                                onValueChange = { s -> startNumberText = s.filter { it.isDigit() }.take(4) },
                                label = { Text("Start numbering at") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth(),
                            )
                            PageRangeInputRow(
                                pageRangeSpec = pageRangeSpec,
                                onValueChange = { pageRangeSpec = it },
                                onPickVisual = { showPageRangePicker = true },
                                enabled = ready,
                            )
                            Button(
                                onClick = {
                                    val target = firstInput ?: return@Button
                                    val start = startNumberText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                                    onRunTool(
                                        PdfToolKind.PAGE_NUMBERS,
                                        PdfToolRequest.AddPageNumbers(
                                            input = target,
                                            config = PageNumberConfig(
                                                position = numberPos,
                                                format = numberFmt,
                                                startNumber = start,
                                            ),
                                            pageRangeSpec = pageRangeSpec,
                                        ),
                                    )
                                },
                                enabled = ready && firstInput != null,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(AppIcons.Rounded.Description, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Add Page Numbers", fontWeight = FontWeight.Bold)
                            }
                        }

                        PdfToolKind.SIGNATURE -> {
                            Text(
                                "Draw a reusable signature and drag-place it onto one or all pages.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = { showSignatureDialog = true },
                                enabled = ready && firstInput != null,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(AppIcons.Rounded.Draw, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Draw & Place Signature", fontWeight = FontWeight.Bold)
                            }
                        }

                        PdfToolKind.WATERMARK -> {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf("CONFIDENTIAL", "DRAFT", "COPY").forEach { preset ->
                                    FilterChip(
                                        selected = watermarkText == preset,
                                        onClick = { watermarkText = preset },
                                        label = { Text(preset) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = watermarkText,
                                onValueChange = { watermarkText = it },
                                label = { Text("Watermark text") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            PageRangeInputRow(
                                pageRangeSpec = pageRangeSpec,
                                onValueChange = { pageRangeSpec = it },
                                onPickVisual = { showPageRangePicker = true },
                                enabled = ready,
                            )
                            Button(
                                onClick = {
                                    val target = firstInput ?: return@Button
                                    onRunTool(
                                        PdfToolKind.WATERMARK,
                                        PdfToolRequest.Watermark(
                                            input = target,
                                            watermarkText = watermarkText,
                                            pageRangeSpec = pageRangeSpec,
                                        ),
                                    )
                                },
                                enabled = ready && firstInput != null && watermarkText.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text("Apply Watermark", fontWeight = FontWeight.Bold)
                            }
                        }

                        PdfToolKind.PDF_TO_IMAGES -> {
                            Text("Format", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(OutputTarget.JPG, OutputTarget.PNG, OutputTarget.WEBP).forEach { fmt ->
                                    FilterChip(
                                        selected = imageTarget == fmt,
                                        onClick = { imageTarget = fmt },
                                        label = { Text(fmt.label) },
                                    )
                                }
                            }
                            Text("Resolution", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                listOf(
                                    1600 to "150 DPI",
                                    2200 to "220 DPI",
                                    3000 to "300 DPI",
                                ).forEach { (dim, label) ->
                                    FilterChip(
                                        selected = imageMaxDim == dim,
                                        onClick = { imageMaxDim = dim },
                                        label = { Text(label) },
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text("Quality", style = MaterialTheme.typography.labelMedium)
                                Slider(
                                    value = imageQuality,
                                    onValueChange = { imageQuality = it },
                                    valueRange = 40f..100f,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("${imageQuality.roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                            }
                            PageRangeInputRow(
                                pageRangeSpec = pageRangeSpec,
                                onValueChange = { pageRangeSpec = it },
                                onPickVisual = { showPageRangePicker = true },
                                enabled = ready,
                            )
                            Button(
                                onClick = {
                                    val target = firstInput ?: return@Button
                                    onRunTool(
                                        PdfToolKind.PDF_TO_IMAGES,
                                        PdfToolRequest.PdfToImages(
                                            input = target,
                                            target = imageTarget,
                                            maxDim = imageMaxDim,
                                            quality = imageQuality.roundToInt(),
                                            pageRangeSpec = pageRangeSpec,
                                        ),
                                    )
                                },
                                enabled = ready && firstInput != null,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(AppIcons.Rounded.Image, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Export Pages as ${imageTarget.label}", fontWeight = FontWeight.Bold)
                            }
                        }

                        PdfToolKind.PROTECT -> {
                            OutlinedTextField(
                                value = outputPassword,
                                onValueChange = { outputPassword = it },
                                label = { Text("Password to encrypt PDF") },
                                singleLine = true,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            if (showPassword) AppIcons.Rounded.VisibilityOff else AppIcons.Rounded.Visibility,
                                            contentDescription = "Toggle visibility",
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    val target = firstInput ?: return@Button
                                    onRunTool(
                                        PdfToolKind.PROTECT,
                                        PdfToolRequest.Protect(
                                            input = target,
                                            outputPassword = outputPassword,
                                        ),
                                    )
                                },
                                enabled = ready && firstInput != null && outputPassword.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Protect PDF", fontWeight = FontWeight.Bold)
                            }
                        }

                        PdfToolKind.UNLOCK -> {
                            val unlockedReady = firstInput != null && (!firstInput.isPasswordLocked || firstInput.pdfPassword != null)
                            if (firstInput != null && firstInput.isPasswordLocked && firstInput.pdfPassword == null) {
                                OutlinedButton(
                                    onClick = { onUnlockInput(firstInput) },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Enter current PDF password")
                                }
                            }
                            Button(
                                onClick = {
                                    val target = firstInput ?: return@Button
                                    onRunTool(
                                        PdfToolKind.UNLOCK,
                                        PdfToolRequest.Unlock(input = target),
                                    )
                                },
                                enabled = !isProcessing && unlockedReady && firstInput?.pdfPassword != null,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                Text(
                                    if (firstInput != null && !firstInput.isPasswordLocked) {
                                        "PDF is not password-locked"
                                    } else {
                                        "Save Permanently Unlocked PDF"
                                    },
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Results card
        if (toolSummary != null) {
            ToolResultsCard(
                summary = toolSummary,
                onPreviewResult = onPreviewResult,
                onShareResult = onShareResult,
                onSaveResult = onSaveResult,
                onSaveAllResults = onSaveAllResults,
                onShareZipResults = onShareZipResults,
                onReuseOutputInTool = onReuseOutputInTool,
                onSendOutputToCompress = onSendOutputToCompress,
            )
        }
    }

    if (showOrganizerDialog && firstInput != null) {
        PdfPageOrganizerDialog(
            item = firstInput,
            initialSpec = pageRangeSpec,
            allowTransforms = true,
            title = "Organize PDF Pages",
            confirmLabelPrefix = "Save PDF",
            onDismiss = { showOrganizerDialog = false },
            onApplyEdits = { edits: List<PdfPageEdit> ->
                showOrganizerDialog = false
                onRunTool(
                    PdfToolKind.ORGANIZE,
                    PdfToolRequest.Organize(
                        input = firstInput,
                        edits = edits,
                    ),
                )
            },
        )
    }

    if (showSignatureDialog && firstInput != null) {
        SignatureStampDialog(
            item = firstInput,
            onDismiss = { showSignatureDialog = false },
            onApply = { stamp ->
                showSignatureDialog = false
                onRunTool(
                    PdfToolKind.SIGNATURE,
                    PdfToolRequest.StampSignature(
                        input = firstInput,
                        stamp = stamp,
                    ),
                )
            },
        )
    }

    if (showPageRangePicker && firstInput != null) {
        PdfPagePickerDialog(
            item = firstInput,
            initialSpec = pageRangeSpec,
            onDismiss = { showPageRangePicker = false },
            onApply = { spec ->
                pageRangeSpec = spec
                showPageRangePicker = false
            },
        )
    }
}

@Composable
private fun PageRangeInputRow(
    pageRangeSpec: String,
    onValueChange: (String) -> Unit,
    onPickVisual: () -> Unit,
    enabled: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = pageRangeSpec,
            onValueChange = onValueChange,
            label = { Text("Pages (blank = all)") },
            placeholder = { Text("e.g. 1-3, 5") },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(
            onClick = onPickVisual,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
        ) {
            Icon(AppIcons.Rounded.Pages, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Pick")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolResultsCard(
    summary: BatchSummary,
    onPreviewResult: (SqueezeResultItem) -> Unit,
    onShareResult: (SqueezeResultItem) -> Unit,
    onSaveResult: (SqueezeResultItem) -> Unit,
    onSaveAllResults: (List<SqueezeResultItem>) -> Unit,
    onShareZipResults: (List<SqueezeResultItem>) -> Unit,
    onReuseOutputInTool: (SqueezeResultItem) -> Unit,
    onSendOutputToCompress: (SqueezeResultItem) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (summary.items.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            "${summary.items.size} output${if (summary.items.size == 1) "" else "s"} ready",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "${SizeUtils.formatSize(summary.totalInputBytes)} → ${SizeUtils.formatSize(summary.totalOutputBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (summary.items.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { onShareZipResults(summary.items) },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(AppIcons.Rounded.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Zip")
                            }
                            Button(
                                onClick = { onSaveAllResults(summary.items) },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Icon(AppIcons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Save All")
                            }
                        }
                    }
                }

                summary.items.forEach { item ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPreviewResult(item) },
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        item.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "${SizeUtils.formatSize(item.outputBytes)} • ${item.note}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { onShareResult(item) }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Share", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onSaveResult(item) }, modifier = Modifier.size(34.dp)) {
                                    Icon(AppIcons.Rounded.Download, contentDescription = "Save", modifier = Modifier.size(18.dp))
                                }
                            }
                            if (item.mimeType == "application/pdf") {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    FilterChip(
                                        selected = false,
                                        onClick = { onReuseOutputInTool(item) },
                                        label = { Text("Chain in tool") },
                                    )
                                    FilterChip(
                                        selected = false,
                                        onClick = { onSendOutputToCompress(item) },
                                        label = { Text("Compress next") },
                                    )
                                }
                            }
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

private fun iconForTool(tool: PdfToolKind): ImageVector = when (tool) {
    PdfToolKind.ORGANIZE -> AppIcons.Rounded.Pages
    PdfToolKind.MERGE -> AppIcons.Rounded.Layers
    PdfToolKind.SPLIT -> AppIcons.AutoMirrored.Rounded.ViewList
    PdfToolKind.PAGE_NUMBERS -> AppIcons.Rounded.Description
    PdfToolKind.SIGNATURE -> AppIcons.Rounded.Draw
    PdfToolKind.WATERMARK -> AppIcons.Rounded.AutoFixHigh
    PdfToolKind.PDF_TO_IMAGES -> AppIcons.Rounded.Image
    PdfToolKind.PROTECT -> Icons.Rounded.Lock
    PdfToolKind.UNLOCK -> AppIcons.Rounded.RestartAlt
}
