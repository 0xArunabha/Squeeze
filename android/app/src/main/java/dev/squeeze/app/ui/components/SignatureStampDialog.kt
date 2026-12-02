package dev.squeeze.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.squeeze.app.InputItem
import dev.squeeze.app.PdfBoxOptimizer
import dev.squeeze.app.PdfSignatureStamp
import dev.squeeze.app.SignatureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class InkStroke(
    val points: List<Offset>,
    val colorInt: Int,
    val widthNorm: Float,
)

private enum class SignatureScopeMode(val label: String) {
    CURRENT_PAGE("This page"),
    LAST_PAGE("Last page"),
    ALL_PAGES("All pages"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SignatureStampDialog(
    item: InputItem,
    onDismiss: () -> Unit,
    onApply: (PdfSignatureStamp) -> Unit,
) {
    val context = LocalContext.current
    var savedFiles by remember { mutableStateOf(SignatureStore.listSavedSignatures(context)) }
    var selectedSigFile by remember { mutableStateOf<File?>(savedFiles.firstOrNull()) }
    var selectedSigBmp by remember(selectedSigFile) {
        mutableStateOf(selectedSigFile?.let { BitmapFactory.decodeFile(it.absolutePath) })
    }
    var drawingNew by remember { mutableStateOf(savedFiles.isEmpty()) }

    // Canvas drawing state
    val strokes = remember { mutableStateListOf<InkStroke>() }
    val activeStrokePoints = remember { mutableStateListOf<Offset>() }
    var inkColorInt by remember { mutableIntStateOf(AndroidColor.rgb(17, 24, 39)) }
    var strokeThicknessNorm by remember { mutableFloatStateOf(0.012f) }
    var canvasWidthPx by remember { mutableFloatStateOf(1f) }
    var canvasHeightPx by remember { mutableFloatStateOf(1f) }

    // Placement state
    var renderFile by remember(item.id) { mutableStateOf<File?>(null) }
    var tempUnlocked by remember(item.id) { mutableStateOf<File?>(null) }
    var totalPages by remember(item.id) { mutableIntStateOf(0) }
    var currentPageIdx by remember(item.id) { mutableIntStateOf(0) }
    var pagePreviewBmp by remember(item.id, currentPageIdx) { mutableStateOf<Bitmap?>(null) }
    var loadError by remember(item.id) { mutableStateOf<String?>(null) }

    var normCenterX by remember { mutableFloatStateOf(0.72f) }
    var normCenterYFromTop by remember { mutableFloatStateOf(0.80f) }
    var normWidth by remember { mutableFloatStateOf(0.28f) }
    var scopeMode by remember { mutableStateOf(SignatureScopeMode.CURRENT_PAGE) }

    LaunchedEffect(item.id, item.pdfPassword) {
        withContext(Dispatchers.IO) {
            runCatching {
                val target = if (item.pdfPassword != null) {
                    PdfBoxOptimizer.createUnlockedTempPdf(context, item.stagedFile, item.pdfPassword).also {
                        tempUnlocked = it
                    }
                } else {
                    item.stagedFile
                }
                val count = ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { it.pageCount }
                }
                target to count
            }.onSuccess { (file, count) ->
                renderFile = file
                totalPages = count
                currentPageIdx = 0
            }.onFailure { err ->
                loadError = err.message ?: "Unable to read PDF"
            }
        }
    }

    LaunchedEffect(renderFile, currentPageIdx, totalPages) {
        val file = renderFile ?: return@LaunchedEffect
        if (totalPages <= 0) return@LaunchedEffect
        pagePreviewBmp = withContext(Dispatchers.IO) {
            renderSignaturePreviewPage(file, currentPageIdx.coerceIn(0, totalPages - 1))
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            tempUnlocked?.delete()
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
                            if (drawingNew) "Draw Signature" else "Place Signature Stamp",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            item.name,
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

                if (drawingNew) {
                    if (savedFiles.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Saved:",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            savedFiles.forEach { f ->
                                val thumb = remember(f.absolutePath) { BitmapFactory.decodeFile(f.absolutePath) }
                                if (thumb != null) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color.White,
                                        modifier = Modifier
                                            .height(48.dp)
                                            .clickable {
                                                selectedSigFile = f
                                                drawingNew = false
                                            },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Image(
                                                bitmap = thumb.asImageBitmap(),
                                                contentDescription = "Saved signature",
                                                modifier = Modifier
                                                    .width(72.dp)
                                                    .height(36.dp),
                                                contentScale = ContentScale.Fit,
                                            )
                                            IconButton(
                                                onClick = {
                                                    SignatureStore.deleteSignature(f)
                                                    savedFiles = SignatureStore.listSavedSignatures(context)
                                                    if (selectedSigFile?.absolutePath == f.absolutePath) {
                                                        selectedSigFile = savedFiles.firstOrNull()
                                                    }
                                                },
                                                modifier = Modifier.size(20.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Close,
                                                    contentDescription = "Delete saved signature",
                                                    tint = Color(0xFF475569),
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Ink controls
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val inkOptions = listOf(
                            "Black" to AndroidColor.rgb(17, 24, 39),
                            "Blue Ink" to AndroidColor.rgb(29, 78, 216),
                            "Red" to AndroidColor.rgb(185, 28, 28),
                        )
                        inkOptions.forEach { (label, cInt) ->
                            FilterChip(
                                selected = inkColorInt == cInt,
                                onClick = { inkColorInt = cInt },
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(Color(cInt)),
                                    )
                                },
                                label = { Text(label) },
                            )
                        }
                        listOf("Fine" to 0.008f, "Medium" to 0.013f, "Bold" to 0.020f).forEach { (label, wNorm) ->
                            FilterChip(
                                selected = strokeThicknessNorm == wNorm,
                                onClick = { strokeThicknessNorm = wNorm },
                                label = { Text(label) },
                            )
                        }
                    }

                    // Signature drawing surface
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp)),
                    ) {
                        val density = LocalDensity.current
                        canvasWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
                        canvasHeightPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

                        Text(
                            "Sign inside the box",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color(0xFF94A3B8),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 14.dp),
                        )

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(inkColorInt, strokeThicknessNorm) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            activeStrokePoints.clear()
                                            activeStrokePoints.add(
                                                Offset(
                                                    (start.x / size.width.toFloat()).coerceIn(0f, 1f),
                                                    (start.y / size.height.toFloat()).coerceIn(0f, 1f),
                                                ),
                                            )
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            activeStrokePoints.add(
                                                Offset(
                                                    (change.position.x / size.width.toFloat()).coerceIn(0f, 1f),
                                                    (change.position.y / size.height.toFloat()).coerceIn(0f, 1f),
                                                ),
                                            )
                                        },
                                        onDragEnd = {
                                            if (activeStrokePoints.size >= 2) {
                                                strokes.add(
                                                    InkStroke(
                                                        points = activeStrokePoints.toList(),
                                                        colorInt = inkColorInt,
                                                        widthNorm = strokeThicknessNorm,
                                                    ),
                                                )
                                            } else if (activeStrokePoints.size == 1) {
                                                val p = activeStrokePoints.first()
                                                strokes.add(
                                                    InkStroke(
                                                        points = listOf(p, p + Offset(0.002f, 0.002f)),
                                                        colorInt = inkColorInt,
                                                        widthNorm = strokeThicknessNorm,
                                                    ),
                                                )
                                            }
                                            activeStrokePoints.clear()
                                        },
                                        onDragCancel = { activeStrokePoints.clear() },
                                    )
                                },
                        ) {
                            fun drawNormStroke(pts: List<Offset>, colorInt: Int, widthNorm: Float) {
                                if (pts.isEmpty()) return
                                val path = Path().apply {
                                    moveTo(pts.first().x * size.width, pts.first().y * size.height)
                                    for (i in 1 until pts.size) {
                                        val prev = pts[i - 1]
                                        val cur = pts[i]
                                        val midX = ((prev.x + cur.x) * 0.5f) * size.width
                                        val midY = ((prev.y + cur.y) * 0.5f) * size.height
                                        quadraticTo(prev.x * size.width, prev.y * size.height, midX, midY)
                                    }
                                    lineTo(pts.last().x * size.width, pts.last().y * size.height)
                                }
                                drawPath(
                                    path = path,
                                    color = Color(colorInt),
                                    style = Stroke(
                                        width = (widthNorm * min(size.width, size.height)).coerceAtLeast(3f),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    ),
                                )
                            }

                            strokes.forEach { st -> drawNormStroke(st.points, st.colorInt, st.widthNorm) }
                            if (activeStrokePoints.isNotEmpty()) {
                                drawNormStroke(activeStrokePoints, inkColorInt, strokeThicknessNorm)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) },
                            enabled = strokes.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(AppIcons.AutoMirrored.Rounded.Undo, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Undo")
                        }
                        OutlinedButton(
                            onClick = { strokes.clear() },
                            enabled = strokes.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(Icons.Rounded.Clear, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Clear")
                        }
                        Button(
                            onClick = {
                                val bmp = renderStrokesToTransparentBitmap(
                                    strokes = strokes.toList(),
                                    aspectW = canvasWidthPx,
                                    aspectH = canvasHeightPx,
                                ) ?: return@Button
                                try {
                                    val saved = SignatureStore.saveSignatureBitmap(context, bmp)
                                    savedFiles = SignatureStore.listSavedSignatures(context)
                                    selectedSigFile = saved
                                    drawingNew = false
                                } finally {
                                    bmp.recycle()
                                }
                            },
                            enabled = strokes.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Use Signature")
                        }
                    }
                } else {
                    // Page stepper + Draw New button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { if (currentPageIdx > 0) currentPageIdx-- },
                                enabled = currentPageIdx > 0,
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Previous page")
                            }
                            Text(
                                if (totalPages > 0) "Page ${currentPageIdx + 1} / $totalPages" else "Loading...",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            IconButton(
                                onClick = { if (currentPageIdx + 1 < totalPages) currentPageIdx++ },
                                enabled = currentPageIdx + 1 < totalPages,
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Next page")
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                strokes.clear()
                                drawingNew = true
                            },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Draw new")
                        }
                    }

                    // Drag-to-place page preview
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        val preview = pagePreviewBmp
                        val sigBmp = selectedSigBmp
                        when {
                            loadError != null -> Text(loadError!!, color = MaterialTheme.colorScheme.error)
                            preview == null -> CircularProgressIndicator()
                            else -> {
                                val aspect = (preview.width.toFloat() / preview.height.coerceAtLeast(1).toFloat())
                                    .coerceIn(0.35f, 2.5f)
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .aspectRatio(aspect)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White),
                                ) {
                                    val density = LocalDensity.current
                                    val boxWPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
                                    val boxHPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }

                                    Image(
                                        bitmap = preview.asImageBitmap(),
                                        contentDescription = "PDF page preview",
                                        contentScale = ContentScale.FillBounds,
                                        modifier = Modifier.fillMaxSize(),
                                    )

                                    if (sigBmp != null) {
                                        val sigAspect = sigBmp.height.coerceAtLeast(1).toFloat() /
                                            sigBmp.width.coerceAtLeast(1).toFloat()
                                        val stampWPx = (boxWPx * normWidth).coerceIn(36f, boxWPx * 0.85f)
                                        val stampHPx = (stampWPx * sigAspect).coerceIn(20f, boxHPx * 0.65f)
                                        val leftPx = (normCenterX * boxWPx - stampWPx * 0.5f)
                                            .coerceIn(0f, (boxWPx - stampWPx).coerceAtLeast(0f))
                                        val topPx = (normCenterYFromTop * boxHPx - stampHPx * 0.5f)
                                            .coerceIn(0f, (boxHPx - stampHPx).coerceAtLeast(0f))
                                        val stampWDp = with(density) { stampWPx.toDp() }
                                        val stampHDp = with(density) { stampHPx.toDp() }

                                        Box(
                                            modifier = Modifier
                                                .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                                                .size(stampWDp, stampHDp)
                                                .border(
                                                    width = 1.5.dp,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    shape = RoundedCornerShape(6.dp),
                                                )
                                                .background(
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
                                                    RoundedCornerShape(6.dp),
                                                )
                                                .pointerInput(boxWPx, boxHPx) {
                                                    detectDragGestures { change, dragAmount ->
                                                        change.consume()
                                                        normCenterX = (normCenterX + dragAmount.x / boxWPx)
                                                            .coerceIn(0.08f, 0.92f)
                                                        normCenterYFromTop = (normCenterYFromTop + dragAmount.y / boxHPx)
                                                            .coerceIn(0.06f, 0.94f)
                                                    }
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Image(
                                                bitmap = sigBmp.asImageBitmap(),
                                                contentDescription = "Signature stamp",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.fillMaxSize().padding(2.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Width slider + target pages chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Size", style = MaterialTheme.typography.labelMedium)
                        Slider(
                            value = normWidth,
                            onValueChange = { normWidth = it },
                            valueRange = 0.14f..0.65f,
                            modifier = Modifier.weight(1f),
                        )
                        Text("${(normWidth * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SignatureScopeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = scopeMode == mode,
                                onClick = { scopeMode = mode },
                                label = {
                                    Text(
                                        when (mode) {
                                            SignatureScopeMode.CURRENT_PAGE -> "Page ${currentPageIdx + 1}"
                                            SignatureScopeMode.LAST_PAGE -> "Last page"
                                            SignatureScopeMode.ALL_PAGES -> "All pages"
                                        },
                                    )
                                },
                            )
                        }
                    }

                    Button(
                        onClick = {
                            val sigFile = selectedSigFile ?: return@Button
                            val indices = when (scopeMode) {
                                SignatureScopeMode.CURRENT_PAGE -> listOf(currentPageIdx)
                                SignatureScopeMode.LAST_PAGE -> listOf((totalPages - 1).coerceAtLeast(0))
                                SignatureScopeMode.ALL_PAGES -> null
                            }
                            onApply(
                                PdfSignatureStamp(
                                    signaturePngFile = sigFile,
                                    normCenterX = normCenterX,
                                    normCenterYFromTop = normCenterYFromTop,
                                    normWidth = normWidth,
                                    pageIndices = indices,
                                ),
                            )
                        },
                        enabled = selectedSigFile != null && totalPages > 0,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Stamp Signature on PDF", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private fun renderSignaturePreviewPage(file: File, pageIdx: Int): Bitmap? {
    return runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                renderer.openPage(pageIdx).use { page ->
                    val longest = max(page.width, page.height).coerceAtLeast(1)
                    val scale = 1100f / longest.toFloat()
                    val w = max(1, (page.width * scale).roundToInt())
                    val h = max(1, (page.height * scale).roundToInt())
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                        bmp.eraseColor(AndroidColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }.getOrNull()
}

private fun renderStrokesToTransparentBitmap(
    strokes: List<InkStroke>,
    aspectW: Float,
    aspectH: Float,
): Bitmap? {
    if (strokes.isEmpty()) return null
    val targetW = 960
    val targetH = (960f * (aspectH / aspectW.coerceAtLeast(1f))).roundToInt().coerceIn(300, 960)
    val fullBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(fullBmp)

    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxX = Float.MIN_VALUE
    var maxY = Float.MIN_VALUE

    for (st in strokes) {
        val strokePx = (st.widthNorm * min(targetW, targetH)).coerceAtLeast(4f)
        val half = strokePx * 0.7f
        val paint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            color = st.colorInt
            style = AndroidPaint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
        }
        val path = AndroidPath()
        val pts = st.points
        val startX = pts.first().x * targetW
        val startY = pts.first().y * targetH
        path.moveTo(startX, startY)
        minX = min(minX, startX - half)
        minY = min(minY, startY - half)
        maxX = max(maxX, startX + half)
        maxY = max(maxY, startY + half)

        for (i in 1 until pts.size) {
            val prevX = pts[i - 1].x * targetW
            val prevY = pts[i - 1].y * targetH
            val curX = pts[i].x * targetW
            val curY = pts[i].y * targetH
            path.quadTo(prevX, prevY, (prevX + curX) * 0.5f, (prevY + curY) * 0.5f)
            minX = min(minX, curX - half)
            minY = min(minY, curY - half)
            maxX = max(maxX, curX + half)
            maxY = max(maxY, curY + half)
        }
        val endX = pts.last().x * targetW
        val endY = pts.last().y * targetH
        path.lineTo(endX, endY)
        canvas.drawPath(path, paint)
    }

    if (minX >= maxX || minY >= maxY) {
        fullBmp.recycle()
        return null
    }
    val pad = 18
    val cropL = (minX.roundToInt() - pad).coerceIn(0, targetW - 1)
    val cropT = (minY.roundToInt() - pad).coerceIn(0, targetH - 1)
    val cropR = (maxX.roundToInt() + pad).coerceIn(cropL + 1, targetW)
    val cropB = (maxY.roundToInt() + pad).coerceIn(cropT + 1, targetH)
    val cropped = Bitmap.createBitmap(fullBmp, cropL, cropT, cropR - cropL, cropB - cropT)
    if (cropped !== fullBmp) fullBmp.recycle()
    return cropped
}
