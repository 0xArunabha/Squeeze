package dev.squeeze.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.squeeze.app.InputItem
import dev.squeeze.app.PageRangeParser
import dev.squeeze.app.PdfBoxOptimizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfPagePickerDialog(
    item: InputItem,
    initialSpec: String,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    val context = LocalContext.current
    var totalPages by remember(item.id) { mutableIntStateOf(0) }
    var loadError by remember(item.id) { mutableStateOf<String?>(null) }
    var renderFile by remember(item.id) { mutableStateOf<File?>(null) }
    var tempUnlocked by remember(item.id) { mutableStateOf<File?>(null) }
    val selectedOrder = remember(item.id) { mutableStateListOf<Int>() }
    var activePageIndex by remember(item.id) { mutableStateOf<Int?>(null) }
    val thumbs = remember(item.id) { mutableStateMapOf<Int, Bitmap>() }
    val renderMutex = remember(item.id) { Mutex() }

    LaunchedEffect(item.id, item.pdfPassword) {
        withContext(Dispatchers.IO) {
            runCatching {
                val targetFile = if (item.pdfPassword != null) {
                    PdfBoxOptimizer.createUnlockedTempPdf(context, item.stagedFile, item.pdfPassword).also {
                        tempUnlocked = it
                    }
                } else {
                    item.stagedFile
                }
                val count = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { it.pageCount }
                }
                val initialIndices = runCatching {
                    PageRangeParser.parse(initialSpec, count)
                }.getOrElse { (0 until count).toList() }
                targetFile to (count to initialIndices)
            }.onSuccess { (file, pair) ->
                renderFile = file
                totalPages = pair.first
                selectedOrder.clear()
                selectedOrder.addAll(pair.second)
                activePageIndex = selectedOrder.firstOrNull()
            }.onFailure { err ->
                loadError = err.message ?: "Unable to read PDF pages"
            }
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            tempUnlocked?.delete()
            thumbs.clear()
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
                            "Select & Reorder Pages",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (totalPages > 0) "${selectedOrder.size} of $totalPages selected" else item.name,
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

                if (totalPages > 0) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = selectedOrder.size == totalPages && selectedOrder == (0 until totalPages).toList(),
                            onClick = {
                                selectedOrder.clear()
                                selectedOrder.addAll(0 until totalPages)
                            },
                            label = { Text("All") },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                selectedOrder.clear()
                                selectedOrder.addAll((0 until totalPages).filter { it % 2 == 0 })
                                activePageIndex = selectedOrder.firstOrNull()
                            },
                            label = { Text("Odd") },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                val evens = (0 until totalPages).filter { it % 2 == 1 }
                                if (evens.isNotEmpty()) {
                                    selectedOrder.clear()
                                    selectedOrder.addAll(evens)
                                    activePageIndex = selectedOrder.firstOrNull()
                                }
                            },
                            label = { Text("Even") },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                val rev = selectedOrder.reversed()
                                selectedOrder.clear()
                                selectedOrder.addAll(rev)
                            },
                            label = { Text("Reverse") },
                        )
                    }
                }

                // Grid of rendered page thumbnails
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        loadError != null -> Text(
                            loadError!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )

                        totalPages == 0 || renderFile == null -> CircularProgressIndicator()

                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                contentPadding = PaddingValues(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(totalPages, key = { it }) { pageIdx ->
                                    LaunchedEffect(pageIdx, renderFile) {
                                        if (thumbs.containsKey(pageIdx)) return@LaunchedEffect
                                        val rendered = withContext(Dispatchers.IO) {
                                            renderMutex.withLock {
                                                renderPageThumb(renderFile!!, pageIdx)
                                            }
                                        }
                                        if (rendered != null) {
                                            thumbs[pageIdx] = rendered
                                        }
                                    }

                                    val orderPos = selectedOrder.indexOf(pageIdx)
                                    val isSelected = orderPos >= 0
                                    val isFocused = activePageIndex == pageIdx
                                    val bmp = thumbs[pageIdx]
                                    val tileScale by animateFloatAsState(
                                        targetValue = if (isSelected) 1f else 0.94f,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                            stiffness = Spring.StiffnessMedium,
                                        ),
                                        label = "pageTileScale",
                                    )
                                    val thumbAlpha by animateFloatAsState(
                                        targetValue = when {
                                            bmp == null || bmp.isRecycled -> 0f
                                            isSelected -> 1f
                                            else -> 0.42f
                                        },
                                        animationSpec = tween(durationMillis = 160),
                                        label = "pageThumbAlpha",
                                    )

                                    Box(
                                        modifier = Modifier
                                            .animateItem()
                                            .graphicsLayer {
                                                scaleX = tileScale
                                                scaleY = tileScale
                                            }
                                            .aspectRatio(0.74f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .then(
                                                if (isFocused) {
                                                    Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp))
                                                } else if (isSelected) {
                                                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .clickable {
                                                if (isSelected) {
                                                    if (selectedOrder.size > 1) {
                                                        selectedOrder.remove(pageIdx)
                                                        if (activePageIndex == pageIdx) {
                                                            activePageIndex = selectedOrder.firstOrNull()
                                                        }
                                                    }
                                                } else {
                                                    selectedOrder.add(pageIdx)
                                                    activePageIndex = pageIdx
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (bmp != null && !bmp.isRecycled) {
                                            Image(
                                                bitmap = bmp.asImageBitmap(),
                                                contentDescription = "Page ${pageIdx + 1}",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(4.dp)
                                                    .graphicsLayer { alpha = thumbAlpha },
                                            )
                                        } else {
                                            Text(
                                                "p.${pageIdx + 1}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }

                                        // Page number pill (bottom)
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = 5.dp),
                                        ) {
                                            Text(
                                                "${pageIdx + 1}",
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }

                                        // Selection order badge (top-end)
                                        if (isSelected) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = CircleShape,
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(5.dp)
                                                    .size(22.dp)
                                                    .clickable { activePageIndex = pageIdx },
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        "${orderPos + 1}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onPrimary,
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

                // Reorder active selected page bar
                val focused = activePageIndex
                val focusedPos = if (focused != null) selectedOrder.indexOf(focused) else -1
                if (focused != null && focusedPos >= 0 && selectedOrder.size > 1) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Page ${focused + 1} (position ${focusedPos + 1})",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Row {
                                IconButton(
                                    onClick = {
                                        if (focusedPos > 0) {
                                            val itemVal = selectedOrder.removeAt(focusedPos)
                                            selectedOrder.add(focusedPos - 1, itemVal)
                                        }
                                    },
                                    enabled = focusedPos > 0,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Move earlier")
                                }
                                IconButton(
                                    onClick = {
                                        if (focusedPos < selectedOrder.lastIndex) {
                                            val itemVal = selectedOrder.removeAt(focusedPos)
                                            selectedOrder.add(focusedPos + 1, itemVal)
                                        }
                                    },
                                    enabled = focusedPos < selectedOrder.lastIndex,
                                    modifier = Modifier.size(34.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Move later")
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        val spec = if (totalPages > 0) {
                            PageRangeParser.formatIndices(selectedOrder.toList(), totalPages)
                        } else {
                            initialSpec
                        }
                        onApply(spec)
                    },
                    enabled = selectedOrder.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Apply (${selectedOrder.size} pages)", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun renderPageThumb(file: File, pageIdx: Int): Bitmap? {
    return runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                renderer.openPage(pageIdx).use { page ->
                    val longest = max(page.width, page.height).coerceAtLeast(1)
                    val scale = 220f / longest.toFloat()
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
