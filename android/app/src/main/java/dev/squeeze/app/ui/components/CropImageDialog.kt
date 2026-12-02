package dev.squeeze.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropRotate
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.squeeze.app.CropRect
import dev.squeeze.app.DocumentQuad
import dev.squeeze.app.DocumentScanner
import dev.squeeze.app.InputItem
import dev.squeeze.app.QuadPoint
import dev.squeeze.app.ScanFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private enum class QuadHandle {
    NONE,
    TL,
    TR,
    BR,
    BL,
    MOVE,
}

private enum class EditCanvasMode {
    CROP,
    REDACT,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CropImageDialog(
    item: InputItem,
    totalImageCount: Int = 1,
    onDismiss: () -> Unit,
    onApply: (
        rotationDegrees: Int,
        quad: DocumentQuad,
        scanFilter: ScanFilter,
        redactions: List<CropRect>,
    ) -> Unit,
    onApplyAllImages: ((rotationDegrees: Int, scanFilter: ScanFilter) -> Unit)? = null,
) {
    val haptics = LocalHapticFeedback.current
    var rotation by remember(item.id) { mutableIntStateOf(item.rotationDegrees) }
    var quad by remember(item.id) { mutableStateOf(item.cropQuad) }
    var filter by remember(item.id) { mutableStateOf(item.scanFilter) }
    var redactions by remember(item.id) { mutableStateOf(item.redactions) }
    var editMode by remember { mutableStateOf(EditCanvasMode.CROP) }
    var bitmap by remember(item.id, rotation, filter) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.stagedFile, rotation, filter) {
        bitmap = withContext(Dispatchers.IO) {
            loadFilePreviewBitmap(
                file = item.stagedFile,
                isPdf = false,
                maxDim = 1100,
                rotationDegrees = rotation,
                cropQuad = DocumentQuad(),
                scanFilter = filter,
            )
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
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (editMode == EditCanvasMode.CROP) "Scan, Crop & Rotate" else "Burn-in Redact",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (editMode == EditCanvasMode.REDACT) {
                                "Drag boxes over private numbers to black out"
                            } else {
                                item.name
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                }

                // Mode switcher between Perspective Crop and Permanent Blackout Redact
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = editMode == EditCanvasMode.CROP,
                        onClick = { editMode = EditCanvasMode.CROP },
                        leadingIcon = { Icon(Icons.Rounded.CropRotate, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Crop & Edges") },
                    )
                    FilterChip(
                        selected = editMode == EditCanvasMode.REDACT,
                        onClick = { editMode = EditCanvasMode.REDACT },
                        leadingIcon = { Icon(Icons.Rounded.Draw, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = {
                            Text(if (redactions.isEmpty()) "Redact" else "Redact (${redactions.size})")
                        },
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = bitmap
                    if (bmp == null || bmp.isRecycled) {
                        CircularProgressIndicator()
                    } else {
                        val aspect = (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.2f, 5f)
                        BoxWithConstraints(
                            modifier = Modifier
                                .padding(14.dp)
                                .aspectRatio(aspect),
                        ) {
                            val boxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                            val boxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                            var activeHandle by remember { mutableStateOf(QuadHandle.NONE) }
                            var draftStart by remember { mutableStateOf<Offset?>(null) }
                            var draftEnd by remember { mutableStateOf<Offset?>(null) }
                            val primaryColor = MaterialTheme.colorScheme.primary
                            val quadPath = remember { Path() }

                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )

                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(boxW, boxH, editMode) {
                                        if (editMode == EditCanvasMode.CROP) {
                                            detectDragGestures(
                                                onDragStart = { start ->
                                                    val pTL = Offset(quad.tl.x * boxW, quad.tl.y * boxH)
                                                    val pTR = Offset(quad.tr.x * boxW, quad.tr.y * boxH)
                                                    val pBR = Offset(quad.br.x * boxW, quad.br.y * boxH)
                                                    val pBL = Offset(quad.bl.x * boxW, quad.bl.y * boxH)
                                                    val threshold = 68f
                                                    val minX = minOf(pTL.x, pBL.x)
                                                    val maxX = maxOf(pTR.x, pBR.x)
                                                    val minY = minOf(pTL.y, pTR.y)
                                                    val maxY = maxOf(pBL.y, pBR.y)
                                                    activeHandle = when {
                                                        hypot(start.x - pTL.x, start.y - pTL.y) < threshold -> QuadHandle.TL
                                                        hypot(start.x - pTR.x, start.y - pTR.y) < threshold -> QuadHandle.TR
                                                        hypot(start.x - pBR.x, start.y - pBR.y) < threshold -> QuadHandle.BR
                                                        hypot(start.x - pBL.x, start.y - pBL.y) < threshold -> QuadHandle.BL
                                                        start.x in minX..maxX && start.y in minY..maxY -> QuadHandle.MOVE
                                                        else -> QuadHandle.NONE
                                                    }
                                                },
                                                onDragEnd = { activeHandle = QuadHandle.NONE },
                                                onDragCancel = { activeHandle = QuadHandle.NONE },
                                                onDrag = { change, drag ->
                                                    change.consume()
                                                    val dx = drag.x / boxW
                                                    val dy = drag.y / boxH
                                                    val candidate = when (activeHandle) {
                                                        QuadHandle.TL -> quad.copy(
                                                            tl = QuadPoint((quad.tl.x + dx).coerceIn(0f, 0.9f), (quad.tl.y + dy).coerceIn(0f, 0.9f)),
                                                        )
                                                        QuadHandle.TR -> quad.copy(
                                                            tr = QuadPoint((quad.tr.x + dx).coerceIn(0.1f, 1f), (quad.tr.y + dy).coerceIn(0f, 0.9f)),
                                                        )
                                                        QuadHandle.BR -> quad.copy(
                                                            br = QuadPoint((quad.br.x + dx).coerceIn(0.1f, 1f), (quad.br.y + dy).coerceIn(0.1f, 1f)),
                                                        )
                                                        QuadHandle.BL -> quad.copy(
                                                            bl = QuadPoint((quad.bl.x + dx).coerceIn(0f, 0.9f), (quad.bl.y + dy).coerceIn(0.1f, 1f)),
                                                        )
                                                        QuadHandle.MOVE -> {
                                                            val pts = listOf(quad.tl, quad.tr, quad.br, quad.bl)
                                                            val minX = pts.minOf { it.x }
                                                            val maxX = pts.maxOf { it.x }
                                                            val minY = pts.minOf { it.y }
                                                            val maxY = pts.maxOf { it.y }
                                                            val clampedDx = dx.coerceIn(-minX, 1f - maxX)
                                                            val clampedDy = dy.coerceIn(-minY, 1f - maxY)
                                                            DocumentQuad(
                                                                tl = QuadPoint(quad.tl.x + clampedDx, quad.tl.y + clampedDy),
                                                                tr = QuadPoint(quad.tr.x + clampedDx, quad.tr.y + clampedDy),
                                                                br = QuadPoint(quad.br.x + clampedDx, quad.br.y + clampedDy),
                                                                bl = QuadPoint(quad.bl.x + clampedDx, quad.bl.y + clampedDy),
                                                            )
                                                        }
                                                        QuadHandle.NONE -> quad
                                                    }
                                                    if (candidate.isConvex() && candidate.areaFraction() >= 0.04f) {
                                                        quad = candidate
                                                    }
                                                },
                                            )
                                        } else {
                                            detectDragGestures(
                                                onDragStart = { start ->
                                                    draftStart = start
                                                    draftEnd = start
                                                },
                                                onDrag = { change, _ ->
                                                    change.consume()
                                                    draftEnd = Offset(
                                                        change.position.x.coerceIn(0f, boxW),
                                                        change.position.y.coerceIn(0f, boxH),
                                                    )
                                                },
                                                onDragCancel = {
                                                    draftStart = null
                                                    draftEnd = null
                                                },
                                                onDragEnd = {
                                                    val s = draftStart
                                                    val e = draftEnd
                                                    draftStart = null
                                                    draftEnd = null
                                                    if (s != null && e != null) {
                                                        val l = (min(s.x, e.x) / boxW).coerceIn(0f, 1f)
                                                        val t = (min(s.y, e.y) / boxH).coerceIn(0f, 1f)
                                                        val r = (max(s.x, e.x) / boxW).coerceIn(0f, 1f)
                                                        val b = (max(s.y, e.y) / boxH).coerceIn(0f, 1f)
                                                        if ((r - l) >= 0.02f && (b - t) >= 0.015f) {
                                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            redactions = redactions + CropRect(l, t, r, b).normalized()
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    },
                            ) {
                                // Draw committed permanent redactions over the document
                                for (rBox in redactions) {
                                    val x = rBox.left * size.width
                                    val y = rBox.top * size.height
                                    val w = rBox.widthFraction * size.width
                                    val h = rBox.heightFraction * size.height
                                    drawRect(Color.Black, topLeft = Offset(x, y), size = Size(w, h))
                                }

                                val ds = draftStart
                                val de = draftEnd
                                if (ds != null && de != null) {
                                    val left = min(ds.x, de.x)
                                    val top = min(ds.y, de.y)
                                    val w = max(1f, max(ds.x, de.x) - left)
                                    val h = max(1f, max(ds.y, de.y) - top)
                                    drawRect(Color.Black.copy(alpha = 0.78f), topLeft = Offset(left, top), size = Size(w, h))
                                    drawRect(Color.White, topLeft = Offset(left, top), size = Size(w, h), style = Stroke(1.5.dp.toPx()))
                                }

                                val pTL = Offset(quad.tl.x * size.width, quad.tl.y * size.height)
                                val pTR = Offset(quad.tr.x * size.width, quad.tr.y * size.height)
                                val pBR = Offset(quad.br.x * size.width, quad.br.y * size.height)
                                val pBL = Offset(quad.bl.x * size.width, quad.bl.y * size.height)

                                quadPath.reset()
                                quadPath.moveTo(pTL.x, pTL.y)
                                quadPath.lineTo(pTR.x, pTR.y)
                                quadPath.lineTo(pBR.x, pBR.y)
                                quadPath.lineTo(pBL.x, pBL.y)
                                quadPath.close()

                                clipPath(quadPath, clipOp = ClipOp.Difference) {
                                    drawRect(Color.Black.copy(alpha = if (editMode == EditCanvasMode.CROP) 0.52f else 0.25f))
                                }

                                if (editMode == EditCanvasMode.CROP) {
                                    val gridColor = Color.White.copy(alpha = 0.42f)
                                    for (t in listOf(1f / 3f, 2f / 3f)) {
                                        val topMid = lerp(pTL, pTR, t)
                                        val botMid = lerp(pBL, pBR, t)
                                        val leftMid = lerp(pTL, pBL, t)
                                        val rightMid = lerp(pTR, pBR, t)
                                        drawLine(gridColor, topMid, botMid, 1.dp.toPx())
                                        drawLine(gridColor, leftMid, rightMid, 1.dp.toPx())
                                    }

                                    drawPath(quadPath, color = Color.White, style = Stroke(width = 2.dp.toPx()))
                                    val r = 9.dp.toPx()
                                    listOf(pTL, pTR, pBR, pBL).forEach { pt ->
                                        drawCircle(color = primaryColor, radius = r, center = pt)
                                        drawCircle(color = Color.White, radius = r, center = pt, style = Stroke(2.dp.toPx()))
                                    }
                                } else {
                                    drawPath(quadPath, color = Color.White.copy(alpha = 0.5f), style = Stroke(width = 1.5.dp.toPx()))
                                }
                            }
                        }
                    }
                }

                // Scan filter row
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ScanFilter.entries.forEach { sf ->
                        FilterChip(
                            selected = filter == sf,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                filter = sf
                            },
                            label = { Text(sf.label) },
                        )
                    }
                }

                // Mode-specific quick actions
                if (editMode == EditCanvasMode.CROP) {
                    val imgAspect = bitmap?.let { it.width.toFloat() / it.height.toFloat() } ?: 1f
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = false,
                            enabled = bitmap != null,
                            onClick = {
                                val bmp = bitmap ?: return@FilterChip
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                quad = DocumentScanner.detectDocumentQuad(bmp)
                            },
                            leadingIcon = { Icon(Icons.Rounded.AutoFixHigh, contentDescription = null) },
                            label = { Text("Auto Page") },
                        )
                        val ratios = listOf<Pair<String, Float?>>(
                            "Full" to null,
                            "1:1" to 1f,
                            "4:3" to 4f / 3f,
                            "A4" to 1f / 1.414f,
                        )
                        ratios.forEach { (label, targetAspect) ->
                            FilterChip(
                                selected = targetAspect == null && quad.isFullFrame(),
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    quad = if (targetAspect == null) {
                                        DocumentQuad()
                                    } else {
                                        DocumentQuad.fromRect(centeredAspectCrop(imgAspect, targetAspect))
                                    }
                                },
                                label = { Text(label) },
                            )
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = false,
                            enabled = redactions.isNotEmpty(),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (redactions.isNotEmpty()) {
                                    redactions = redactions.dropLast(1)
                                }
                            },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null) },
                            label = { Text("Undo box") },
                        )
                        FilterChip(
                            selected = false,
                            enabled = redactions.isNotEmpty(),
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                redactions = emptyList()
                            },
                            leadingIcon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
                            label = { Text("Clear all") },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            rotation = (rotation + 90) % 360
                            quad = DocumentQuad()
                            redactions = emptyList()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Rotate 90°")
                    }
                    OutlinedButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            rotation = 0
                            quad = DocumentQuad()
                            filter = ScanFilter.NONE
                            redactions = emptyList()
                        },
                        modifier = Modifier.height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = "Reset")
                    }
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onApply(rotation, quad.clamped(), filter, redactions)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text("Apply", fontWeight = FontWeight.Bold)
                    }
                }

                if (totalImageCount > 1 && onApplyAllImages != null) {
                    OutlinedButton(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onApplyAllImages(rotation, filter)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(
                            "Apply filter & rotate to all $totalImageCount images",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}

private fun lerp(a: Offset, b: Offset, t: Float): Offset =
    Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

private fun centeredAspectCrop(imageAspect: Float, targetAspect: Float): CropRect {
    val rel = targetAspect / imageAspect.coerceAtLeast(0.1f)
    return if (rel >= 1f) {
        val h = (1f / rel).coerceIn(0.15f, 1f)
        val margin = (1f - h) / 2f
        CropRect(0f, margin, 1f, 1f - margin)
    } else {
        val w = rel.coerceIn(0.15f, 1f)
        val margin = (1f - w) / 2f
        CropRect(margin, 0f, 1f - margin, 1f)
    }
}
