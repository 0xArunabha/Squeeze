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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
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
import dev.squeeze.app.PdfGeometryHelper
import dev.squeeze.app.PdfPageEdit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

private data class OrganizerPageEntry(
    val uid: Int,
    val pageIndex: Int,
    val extraRotationDeg: Int = 0,
)

@Composable
fun PdfPagePickerDialog(
    item: InputItem,
    initialSpec: String,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    PdfPageOrganizerDialog(
        item = item,
        initialSpec = initialSpec,
        allowTransforms = false,
        title = "Select & Reorder Pages",
        confirmLabelPrefix = "Apply",
        onDismiss = onDismiss,
        onApplyEdits = { edits ->
            val spec = if (edits.isEmpty()) initialSpec else ""
            val total = edits.maxOfOrNull { it.sourcePageIndex }?.plus(1) ?: 0
            val formatted = if (total > 0) {
                PageRangeParser.formatIndices(edits.map { it.sourcePageIndex }, total)
            } else {
                spec
            }
            onApply(formatted)
        },
        onFormatIndices = { indices, total ->
            onApply(PageRangeParser.formatIndices(indices, total))
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfPageOrganizerDialog(
    item: InputItem,
    initialSpec: String = "",
    allowTransforms: Boolean = true,
    title: String = "Organize Pages",
    confirmLabelPrefix: String = "Export",
    onDismiss: () -> Unit,
    onApplyEdits: (List<PdfPageEdit>) -> Unit,
    onFormatIndices: ((List<Int>, Int) -> Unit)? = null,
) {
    val context = LocalContext.current
    var totalPages by remember(item.id) { mutableIntStateOf(0) }
    var loadError by remember(item.id) { mutableStateOf<String?>(null) }
    var renderFile by remember(item.id) { mutableStateOf<File?>(null) }
    var tempUnlocked by remember(item.id) { mutableStateOf<File?>(null) }
    var nextUid by remember(item.id) { mutableIntStateOf(1) }
    val selectedEntries = remember(item.id) { mutableStateListOf<OrganizerPageEntry>() }
    val pageRotations = remember(item.id) { mutableStateMapOf<Int, Int>() }
    var focusedUid by remember(item.id) { mutableStateOf<Int?>(null) }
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
                selectedEntries.clear()
                pageRotations.clear()
                var uidCursor = 1
                pair.second.forEach { idx ->
                    selectedEntries.add(OrganizerPageEntry(uid = uidCursor++, pageIndex = idx))
                }
                nextUid = uidCursor
                focusedUid = selectedEntries.firstOrNull()?.uid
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
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (totalPages > 0) "${selectedEntries.size} of $totalPages pages" else item.name,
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
                            selected = selectedEntries.map { it.pageIndex } == (0 until totalPages).toList() &&
                                selectedEntries.all { it.extraRotationDeg == 0 },
                            onClick = {
                                selectedEntries.clear()
                                var cursor = nextUid
                                (0 until totalPages).forEach { idx ->
                                    selectedEntries.add(OrganizerPageEntry(uid = cursor++, pageIndex = idx))
                                }
                                nextUid = cursor
                                focusedUid = selectedEntries.firstOrNull()?.uid
                            },
                            label = { Text("Reset all") },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                selectedEntries.clear()
                                var cursor = nextUid
                                (0 until totalPages).filter { it % 2 == 0 }.forEach { idx ->
                                    selectedEntries.add(
                                        OrganizerPageEntry(
                                            uid = cursor++,
                                            pageIndex = idx,
                                            extraRotationDeg = pageRotations[idx] ?: 0,
                                        ),
                                    )
                                }
                                nextUid = cursor
                                focusedUid = selectedEntries.firstOrNull()?.uid
                            },
                            label = { Text("Odd") },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                val evens = (0 until totalPages).filter { it % 2 == 1 }
                                if (evens.isNotEmpty()) {
                                    selectedEntries.clear()
                                    var cursor = nextUid
                                    evens.forEach { idx ->
                                        selectedEntries.add(
                                            OrganizerPageEntry(
                                                uid = cursor++,
                                                pageIndex = idx,
                                                extraRotationDeg = pageRotations[idx] ?: 0,
                                            ),
                                        )
                                    }
                                    nextUid = cursor
                                    focusedUid = selectedEntries.firstOrNull()?.uid
                                }
                            },
                            label = { Text("Even") },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                val rev = selectedEntries.reversed()
                                selectedEntries.clear()
                                selectedEntries.addAll(rev)
                            },
                            label = { Text("Reverse") },
                        )
                        if (allowTransforms) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    for (i in selectedEntries.indices) {
                                        val cur = selectedEntries[i]
                                        val nextRot = PdfGeometryHelper.normalizeRotation(cur.extraRotationDeg + 90)
                                        selectedEntries[i] = cur.copy(extraRotationDeg = nextRot)
                                        pageRotations[cur.pageIndex] = nextRot
                                    }
                                },
                                label = { Text("Rotate All 90°") },
                            )
                        }
                    }
                }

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

                                    val matchingIndices = selectedEntries.indices.filter { selectedEntries[it].pageIndex == pageIdx }
                                    val firstOrderPos = matchingIndices.firstOrNull() ?: -1
                                    val isSelected = firstOrderPos >= 0
                                    val focusedEntry = selectedEntries.firstOrNull { it.uid == focusedUid }
                                    val isFocused = focusedEntry?.pageIndex == pageIdx
                                    val displayRot = if (isFocused) {
                                        focusedEntry?.extraRotationDeg ?: 0
                                    } else if (isSelected) {
                                        selectedEntries[firstOrderPos].extraRotationDeg
                                    } else {
                                        pageRotations[pageIdx] ?: 0
                                    }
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
                                                    if (!isFocused) {
                                                        focusedUid = selectedEntries[firstOrderPos].uid
                                                    } else if (selectedEntries.size > 1) {
                                                        selectedEntries.removeAt(firstOrderPos)
                                                        focusedUid = selectedEntries.firstOrNull()?.uid
                                                    }
                                                } else {
                                                    val newEntry = OrganizerPageEntry(
                                                        uid = nextUid++,
                                                        pageIndex = pageIdx,
                                                        extraRotationDeg = pageRotations[pageIdx] ?: 0,
                                                    )
                                                    selectedEntries.add(newEntry)
                                                    focusedUid = newEntry.uid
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
                                                    .graphicsLayer {
                                                        alpha = thumbAlpha
                                                        rotationZ = displayRot.toFloat()
                                                    },
                                            )
                                        } else {
                                            Text(
                                                "p.${pageIdx + 1}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }

                                        val rotSuffix = if (displayRot != 0) " • ${displayRot}°" else ""
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = 5.dp),
                                        ) {
                                            Text(
                                                "${pageIdx + 1}$rotSuffix",
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }

                                        if (isSelected) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = CircleShape,
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(5.dp)
                                                    .size(22.dp)
                                                    .clickable { focusedUid = selectedEntries[firstOrderPos].uid },
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Text(
                                                        if (matchingIndices.size > 1) "${firstOrderPos + 1}×${matchingIndices.size}" else "${firstOrderPos + 1}",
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

                // Active page bar: move earlier/later, rotate 90°, duplicate, or delete
                val focusedPos = selectedEntries.indexOfFirst { it.uid == focusedUid }
                if (focusedPos >= 0) {
                    val active = selectedEntries[focusedPos]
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
                                buildString {
                                    append("Page ${active.pageIndex + 1} (pos ${focusedPos + 1}")
                                    if (active.extraRotationDeg != 0) append(", ${active.extraRotationDeg}°")
                                    append(")")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (allowTransforms) {
                                    IconButton(
                                        onClick = {
                                            val nextRot = PdfGeometryHelper.normalizeRotation(active.extraRotationDeg + 90)
                                            selectedEntries[focusedPos] = active.copy(extraRotationDeg = nextRot)
                                            pageRotations[active.pageIndex] = nextRot
                                        },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(AppIcons.AutoMirrored.Rounded.RotateRight, contentDescription = "Rotate 90°")
                                    }
                                    IconButton(
                                        onClick = {
                                            val dup = OrganizerPageEntry(
                                                uid = nextUid++,
                                                pageIndex = active.pageIndex,
                                                extraRotationDeg = active.extraRotationDeg,
                                            )
                                            selectedEntries.add(focusedPos + 1, dup)
                                            focusedUid = dup.uid
                                        },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(Icons.Rounded.Add, contentDescription = "Duplicate page")
                                    }
                                }
                                if (selectedEntries.size > 1) {
                                    IconButton(
                                        onClick = {
                                            if (focusedPos > 0) {
                                                val moved = selectedEntries.removeAt(focusedPos)
                                                selectedEntries.add(focusedPos - 1, moved)
                                            }
                                        },
                                        enabled = focusedPos > 0,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Move earlier")
                                    }
                                    IconButton(
                                        onClick = {
                                            if (focusedPos < selectedEntries.lastIndex) {
                                                val moved = selectedEntries.removeAt(focusedPos)
                                                selectedEntries.add(focusedPos + 1, moved)
                                            }
                                        },
                                        enabled = focusedPos < selectedEntries.lastIndex,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Move later")
                                    }
                                    IconButton(
                                        onClick = {
                                            selectedEntries.removeAt(focusedPos)
                                            focusedUid = selectedEntries.getOrNull(
                                                focusedPos.coerceAtMost(selectedEntries.lastIndex),
                                            )?.uid
                                        },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(AppIcons.Rounded.DeleteOutline, contentDescription = "Remove page")
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        if (onFormatIndices != null && totalPages > 0 && selectedEntries.all { it.extraRotationDeg == 0 }) {
                            onFormatIndices(selectedEntries.map { it.pageIndex }, totalPages)
                        } else {
                            onApplyEdits(
                                selectedEntries.map {
                                    PdfPageEdit(
                                        sourcePageIndex = it.pageIndex,
                                        extraRotationDegrees = it.extraRotationDeg,
                                    )
                                },
                            )
                        }
                    },
                    enabled = selectedEntries.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("$confirmLabelPrefix (${selectedEntries.size} pages)", fontWeight = FontWeight.Bold)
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
