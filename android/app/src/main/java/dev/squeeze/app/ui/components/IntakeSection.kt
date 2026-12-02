package dev.squeeze.app.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropRotate
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.squeeze.app.InputItem
import dev.squeeze.app.InputKind
import dev.squeeze.app.ScanFilter
import dev.squeeze.app.SizeUtils
import kotlin.math.roundToInt

@Composable
fun EmptyPickerBlock(
    onPickImages: () -> Unit,
    onPickPdfs: () -> Unit,
    onScanCamera: () -> Unit,
    onOpenLanDrop: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Add files",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PickActionTile(
                    title = "Photos",
                    subtitle = "JPG, PNG, WebP",
                    icon = Icons.Rounded.AddPhotoAlternate,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = onPickImages,
                    modifier = Modifier.weight(1f),
                )
                PickActionTile(
                    title = "PDFs",
                    subtitle = "Shrink, split, OCR",
                    icon = Icons.Rounded.PictureAsPdf,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    onClick = onPickPdfs,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PickActionTile(
                    title = "Scan Pages",
                    subtitle = "Auto-snap camera",
                    icon = Icons.Rounded.DocumentScanner,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    onClick = onScanCamera,
                    modifier = Modifier.weight(1f),
                )
                PickActionTile(
                    title = "LAN Drop",
                    subtitle = "From PC browser",
                    icon = Icons.Rounded.Wifi,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    onClick = onOpenLanDrop,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PickActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .tactilePress(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(24.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun QueueFocusBlock(
    inputs: List<InputItem>,
    showMergeOrder: Boolean,
    isProcessing: Boolean,
    onPickImages: () -> Unit,
    onPickPdfs: () -> Unit,
    onScanCamera: () -> Unit,
    onOpenLanDrop: () -> Unit,
    onTapItem: (InputItem) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onRemove: (InputItem) -> Unit,
    onClear: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rowStepPx = remember(density) { with(density) { 74.dp.toPx() } }
    val dismissThresholdPx = remember(density) { with(density) { 108.dp.toPx() } }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragDeltaY by remember { mutableFloatStateOf(0f) }
    val latestInputs by rememberUpdatedState(inputs)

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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Files (${inputs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onClear, enabled = !isProcessing) {
                    Text("Clear")
                }
            }

            // Balanced 2x2 quick-add bar so Photos, PDFs, Scan Pages, and LAN Drop never clip off-screen
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmallIntakePill(
                        icon = Icons.Rounded.AddPhotoAlternate,
                        label = "Photos",
                        enabled = !isProcessing,
                        onClick = onPickImages,
                        modifier = Modifier.weight(1f),
                    )
                    SmallIntakePill(
                        icon = Icons.Rounded.PictureAsPdf,
                        label = "PDFs",
                        enabled = !isProcessing,
                        onClick = onPickPdfs,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmallIntakePill(
                        icon = Icons.Rounded.DocumentScanner,
                        label = "Scan Pages",
                        enabled = !isProcessing,
                        onClick = onScanCamera,
                        modifier = Modifier.weight(1f),
                    )
                    SmallIntakePill(
                        icon = Icons.Rounded.Wifi,
                        label = "LAN Drop",
                        enabled = !isProcessing,
                        onClick = onOpenLanDrop,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                inputs.forEachIndexed { index, item ->
                    key(item.id) {
                        val needsPassword = item.isPasswordLocked && item.pdfPassword == null
                        val hasEdits = item.rotationDegrees != 0 ||
                            !item.cropQuad.isFullFrame() ||
                            item.scanFilter != ScanFilter.NONE ||
                            item.redactions.isNotEmpty()
                        val isDragging = draggingId == item.id
                        val dragScale by animateFloatAsState(
                            targetValue = if (isDragging) 1.025f else 1f,
                            animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            label = "dragScale",
                        )

                        var swipeX by remember(item.id) { mutableFloatStateOf(0f) }
                        val animatedSwipeX by animateFloatAsState(
                            targetValue = swipeX,
                            animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            label = "swipeReset",
                        )

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .zIndex(if (isDragging) 2f else 0f)
                                .graphicsLayer {
                                    scaleX = dragScale
                                    scaleY = dragScale
                                    translationY = if (isDragging) dragDeltaY else 0f
                                },
                        ) {
                            if (animatedSwipeX < -6f) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.errorContainer)
                                        .padding(horizontal = 18.dp),
                                    contentAlignment = Alignment.CenterEnd,
                                ) {
                                    Text(
                                        "Remove",
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }

                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shadowElevation = if (isDragging) 6.dp else 0.dp,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .offset { IntOffset(animatedSwipeX.roundToInt(), 0) }
                                    .clip(RoundedCornerShape(16.dp))
                                    .pointerInput(item.id, isProcessing) {
                                        if (isProcessing) return@pointerInput
                                        detectHorizontalDragGestures(
                                            onHorizontalDrag = { change, dragAmount ->
                                                val candidate = (swipeX + dragAmount).coerceIn(-dismissThresholdPx * 1.4f, 0f)
                                                if (candidate < 0f || swipeX < 0f) {
                                                    change.consume()
                                                    swipeX = candidate
                                                }
                                            },
                                            onDragEnd = {
                                                if (swipeX <= -dismissThresholdPx) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    onRemove(item)
                                                }
                                                swipeX = 0f
                                            },
                                            onDragCancel = { swipeX = 0f },
                                        )
                                    }
                                    .tactilePress(enabled = !isProcessing && !isDragging, pressedScale = 0.985f) {
                                        onTapItem(item)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (inputs.size > 1) {
                                        Icon(
                                            Icons.Rounded.DragHandle,
                                            contentDescription = "Drag to reorder",
                                            tint = if (isDragging) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier
                                                .padding(end = 6.dp)
                                                .size(22.dp)
                                                .pointerInput(item.id, isProcessing) {
                                                    if (isProcessing) return@pointerInput
                                                    detectVerticalDragGestures(
                                                        onDragStart = {
                                                            draggingId = item.id
                                                            dragDeltaY = 0f
                                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        },
                                                        onDragEnd = {
                                                            draggingId = null
                                                            dragDeltaY = 0f
                                                        },
                                                        onDragCancel = {
                                                            draggingId = null
                                                            dragDeltaY = 0f
                                                        },
                                                        onVerticalDrag = { change, dragAmount ->
                                                            change.consume()
                                                            dragDeltaY += dragAmount
                                                            val curIdx = latestInputs.indexOfFirst { it.id == item.id }
                                                            if (curIdx >= 0) {
                                                                if (dragDeltaY > rowStepPx && curIdx < latestInputs.lastIndex) {
                                                                    onMove(curIdx, curIdx + 1)
                                                                    dragDeltaY -= rowStepPx
                                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                } else if (dragDeltaY < -rowStepPx && curIdx > 0) {
                                                                    onMove(curIdx, curIdx - 1)
                                                                    dragDeltaY += rowStepPx
                                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                                }
                                                            }
                                                        },
                                                    )
                                                },
                                        )
                                    }

                                    Box {
                                        MediaThumbnail(
                                            file = item.stagedFile,
                                            isPdf = item.kind.isPdf(),
                                            isLocked = needsPassword,
                                            rotationDegrees = item.rotationDegrees,
                                            cropQuad = item.cropQuad,
                                            scanFilter = item.scanFilter,
                                            redactions = item.redactions,
                                            size = 52.dp,
                                        )
                                        if (showMergeOrder) {
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .padding(3.dp)
                                                    .size(18.dp),
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        "${index + 1}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onPrimary,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            item.name,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        val originPrefix = item.originDetail.ifBlank { item.origin.shortLabel }
                                        val subtitle = buildString {
                                            when {
                                                needsPassword -> append("Locked PDF • Tap to unlock")
                                                item.isPasswordLocked -> append("$originPrefix • Unlocked PDF • ${SizeUtils.formatSize(item.sizeBytes)}")
                                                item.kind == InputKind.PDF -> append("$originPrefix • PDF • ${SizeUtils.formatSize(item.sizeBytes)}")
                                                item.scanFilter != ScanFilter.NONE -> append("$originPrefix • ${item.scanFilter.label} • ${SizeUtils.formatSize(item.sizeBytes)}")
                                                hasEdits -> append("$originPrefix • Edited • ${SizeUtils.formatSize(item.sizeBytes)}")
                                                else -> append("$originPrefix • ${SizeUtils.formatSize(item.sizeBytes)}")
                                            }
                                            if (item.redactions.isNotEmpty()) {
                                                append(" • ${item.redactions.size} redacted")
                                            }
                                        }
                                        Text(
                                            subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (needsPassword) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (item.kind == InputKind.IMAGE) {
                                        IconButton(
                                            onClick = { onTapItem(item) },
                                            enabled = !isProcessing,
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.CropRotate,
                                                contentDescription = "Scan, crop or redact",
                                                tint = if (hasEdits) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    } else if (needsPassword) {
                                        IconButton(
                                            onClick = { onTapItem(item) },
                                            enabled = !isProcessing,
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Lock,
                                                contentDescription = "Unlock PDF",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(17.dp),
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { onRemove(item) },
                                        enabled = !isProcessing,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Remove",
                                            modifier = Modifier.size(17.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallIntakePill(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
