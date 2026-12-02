package dev.squeeze.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CompareArrows
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.squeeze.app.OcrProcessor
import dev.squeeze.app.SizeUtils
import dev.squeeze.app.SqueezeResultItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class CompareMode(val label: String) {
    SPLIT("Split"),
    COMPRESSED("Squeezed"),
    ORIGINAL("Original"),
}

@Composable
fun ResultPreviewDialog(
    item: SqueezeResultItem,
    onDismiss: () -> Unit,
    onOpenExternal: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    val context = LocalContext.current
    val isPdf = item.mimeType == "application/pdf"
    val hasOriginal = item.sourceFile != null && item.sourceFile.exists()
    val scope = rememberCoroutineScope()

    var compressedBmp by remember(item.outputFile) { mutableStateOf<Bitmap?>(null) }
    var originalBmp by remember(item.sourceFile) { mutableStateOf<Bitmap?>(null) }
    var compareMode by remember(hasOriginal) {
        mutableStateOf(if (hasOriginal) CompareMode.SPLIT else CompareMode.COMPRESSED)
    }
    var splitFraction by remember { mutableFloatStateOf(0.5f) }
    val haptics = LocalHapticFeedback.current

    var showOcrPanel by remember(item.outputFile) { mutableStateOf(false) }
    var ocrLoading by remember(item.outputFile) { mutableStateOf(false) }
    var ocrText by remember(item.outputFile) { mutableStateOf<String?>(null) }

    val scaleAnim = remember { Animatable(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextScale = (scaleAnim.value * zoomChange).coerceIn(1f, 5f)
        scope.launch { scaleAnim.snapTo(nextScale) }
        offset = if (nextScale > 1f) offset + panChange else Offset.Zero
    }

    LaunchedEffect(item.outputFile, item.sourceFile) {
        withContext(Dispatchers.IO) {
            compressedBmp = loadFilePreviewBitmap(item.outputFile, isPdf, maxDim = 1600)
            if (hasOriginal) {
                originalBmp = loadFilePreviewBitmap(item.sourceFile!!, isPdf, maxDim = 1600)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            item.displayName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        val sizeLine = buildString {
                            if (item.inputBytes > 0L) {
                                append("${SizeUtils.formatSize(item.inputBytes)} → ")
                            }
                            append(SizeUtils.formatSize(item.outputBytes))
                            if (item.note.isNotBlank()) append(" • ${item.note}")
                        }
                        Text(
                            sizeLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        enabled = (compressedBmp ?: originalBmp) != null && !ocrLoading,
                        onClick = {
                            if (showOcrPanel && ocrText != null) {
                                showOcrPanel = false
                                return@IconButton
                            }
                            showOcrPanel = true
                            if (ocrText == null) {
                                val targetBmp = compressedBmp ?: originalBmp ?: return@IconButton
                                ocrLoading = true
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { OcrProcessor.recognizeBitmap(targetBmp).fullText }
                                            .getOrDefault("")
                                    }
                                    ocrText = result.ifBlank { "No readable text detected on this page." }
                                    ocrLoading = false
                                }
                            }
                        },
                    ) {
                        Icon(
                            Icons.Rounded.DocumentScanner,
                            contentDescription = "Extract OCR text",
                            tint = if (showOcrPanel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                }

                if (hasOriginal) {
                    SlidingCompareSwitcher(
                        selected = compareMode,
                        onSelect = { compareMode = it },
                    )
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .transformable(state = transformState)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    val target = if (scaleAnim.value > 1.2f) 1f else 2.5f
                                    if (target == 1f) offset = Offset.Zero
                                    scope.launch {
                                        scaleAnim.animateTo(
                                            target,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioLowBouncy,
                                                stiffness = Spring.StiffnessMediumLow,
                                            ),
                                        )
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val comp = compressedBmp
                    val orig = originalBmp
                    val curScale = scaleAnim.value

                    if (comp == null) {
                        CircularProgressIndicator()
                    } else {
                        AnimatedContent(
                            targetState = compareMode,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "previewMode",
                        ) { mode ->
                            Box(modifier = Modifier.fillMaxSize()) {
                                if (mode == CompareMode.SPLIT && orig != null) {
                                    Image(
                                        bitmap = comp.asImageBitmap(),
                                        contentDescription = "Compressed",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer(
                                                scaleX = curScale,
                                                scaleY = curScale,
                                                translationX = offset.x,
                                                translationY = offset.y,
                                            ),
                                    )
                                    Image(
                                        bitmap = orig.asImageBitmap(),
                                        contentDescription = "Original",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .drawWithContent {
                                                clipRect(right = size.width * splitFraction) {
                                                    this@drawWithContent.drawContent()
                                                }
                                            }
                                            .graphicsLayer(
                                                scaleX = curScale,
                                                scaleY = curScale,
                                                translationX = offset.x,
                                                translationY = offset.y,
                                            ),
                                    )

                                    OverlayTag(
                                        text = "Original",
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(10.dp),
                                    )
                                    OverlayTag(
                                        text = "Squeezed",
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(10.dp),
                                    )

                                    val dividerX = (widthPx * splitFraction).roundToInt()
                                    val handleHalfPx = with(LocalDensity.current) { 20.dp.toPx() }.roundToInt()
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .width(40.dp)
                                            .align(Alignment.CenterStart)
                                            .offset { IntOffset(dividerX - handleHalfPx, 0) }
                                            .pointerInput(widthPx) {
                                                detectHorizontalDragGestures { change, dragAmount ->
                                                    change.consume()
                                                    val prev = splitFraction
                                                    val next = (prev + dragAmount / widthPx).coerceIn(0.05f, 0.95f)
                                                    if ((prev < 0.5f && next >= 0.5f) || (prev > 0.5f && next <= 0.5f)) {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                    splitFraction = next
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(2.5.dp)
                                                .fillMaxHeight()
                                                .background(Color.White.copy(alpha = 0.92f)),
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primary,
                                            shadowElevation = 4.dp,
                                            modifier = Modifier.size(34.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    Icons.AutoMirrored.Rounded.CompareArrows,
                                                    contentDescription = "Drag to compare",
                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    val active = if (mode == CompareMode.ORIGINAL && orig != null) orig else comp
                                    Image(
                                        bitmap = active.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer(
                                                scaleX = curScale,
                                                scaleY = curScale,
                                                translationX = offset.x,
                                                translationY = offset.y,
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }

                // Offline OCR text drawer
                AnimatedVisibility(
                    visible = showOcrPanel,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "Extracted text (Offline OCR)",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!ocrLoading && !ocrText.isNullOrBlank()) {
                                        TextButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("Squeeze OCR", ocrText))
                                                Toast.makeText(context, "Copied extracted text", Toast.LENGTH_SHORT).show()
                                            },
                                        ) {
                                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Copy")
                                        }
                                    }
                                    IconButton(
                                        onClick = { showOcrPanel = false },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Close OCR", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                            if (ocrLoading) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(vertical = 8.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Text("Reading text on device...", style = MaterialTheme.typography.bodySmall)
                                }
                            } else {
                                SelectionContainer {
                                    Text(
                                        text = ocrText.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 130.dp)
                                            .verticalScroll(rememberScrollState()),
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = onOpenExternal,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Open")
                    }
                    FilledTonalButton(
                        onClick = onSave,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Save")
                    }
                    Button(
                        onClick = onShare,
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Share")
                    }
                }
            }
        }
    }
}

@Composable
private fun SlidingCompareSwitcher(
    selected: CompareMode,
    onSelect: (CompareMode) -> Unit,
) {
    val entries = CompareMode.entries
    val selectedIdx = entries.indexOf(selected).coerceAtLeast(0)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
        ) {
            val itemWidth = maxWidth / entries.size
            val indicatorOffset by animateDpAsState(
                targetValue = itemWidth * selectedIdx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                label = "compareSlide",
            )
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 1.dp,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(itemWidth)
                    .height(34.dp),
            ) {}
            Row(modifier = Modifier.fillMaxWidth()) {
                entries.forEach { mode ->
                    val active = selected == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(mode) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OverlayTag(text: String, modifier: Modifier = Modifier) {
    Surface(
        color = Color.Black.copy(alpha = 0.58f),
        shape = RoundedCornerShape(999.dp),
        modifier = modifier,
    ) {
        Text(
            text = text,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
