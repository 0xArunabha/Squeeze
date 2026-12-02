package dev.squeeze.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.squeeze.app.HistoryStore
import dev.squeeze.app.InputOrigin
import dev.squeeze.app.LifetimeStats
import dev.squeeze.app.ProcessedDocRecord
import dev.squeeze.app.SizeUtils
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SOURCE_DISPLAY_ORDER = listOf(
    InputOrigin.SCANNER,
    InputOrigin.LAN_DROP,
    InputOrigin.PDF_FILES,
    InputOrigin.GALLERY,
    InputOrigin.SHARED_APP,
    InputOrigin.MIXED,
)

@Composable
fun ProcessedDocsSection(
    stats: LifetimeStats,
    docs: List<ProcessedDocRecord>,
    onPreviewDoc: (ProcessedDocRecord, File) -> Unit,
    onShareDoc: (ProcessedDocRecord, File) -> Unit,
    onSaveDoc: (ProcessedDocRecord, File) -> Unit,
    onDeleteDoc: (ProcessedDocRecord) -> Unit,
    onClearAll: () -> Unit,
    onStartSqueezing: () -> Unit,
) {
    var selectedOrigin by remember { mutableStateOf<InputOrigin?>(null) }
    var groupBySource by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    val originCounts = remember(docs) {
        docs.groupingBy { it.origin }.eachCount()
    }

    val filteredDocs = remember(docs, selectedOrigin, query) {
        val q = query.trim().lowercase()
        docs.filter { rec ->
            val matchesOrigin = selectedOrigin == null || rec.origin == selectedOrigin
            val matchesQuery = q.isEmpty() ||
                rec.outputName.lowercase().contains(q) ||
                rec.originDetail.lowercase().contains(q) ||
                rec.sourceNames.any { it.lowercase().contains(q) } ||
                rec.note.lowercase().contains(q)
            matchesOrigin && matchesQuery
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 1. Lifetime stats + clear header
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            "Processed Records",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Organized by source & original files",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (docs.isNotEmpty() || stats.totalJobs > 0) {
                        TextButton(onClick = onClearAll) {
                            Text("Clear all")
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RecordStatCard(
                        value = SizeUtils.formatSize(stats.totalSavedBytes),
                        label = "Total saved",
                        highlighted = true,
                        modifier = Modifier.weight(1f),
                    )
                    RecordStatCard(
                        value = "${docs.size}",
                        label = "Saved docs",
                        highlighted = false,
                        modifier = Modifier.weight(1f),
                    )
                    RecordStatCard(
                        value = "${stats.totalJobs}",
                        label = "Batches",
                        highlighted = false,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (docs.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.Start,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        "No processed documents yet",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Squeezed photos, scanned pages, PDFs, LAN Drop uploads, and shared files are archived here with what source they came from.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onStartSqueezing) {
                        Text("Go to Compress", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            return
        }

        // 2. Filter & Organize Controls
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text("Search processed or source filename") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Clear search")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedOrigin == null,
                        onClick = { selectedOrigin = null },
                        label = { Text("All (${docs.size})") },
                    )
                    SOURCE_DISPLAY_ORDER.forEach { origin ->
                        val count = originCounts[origin] ?: 0
                        if (count > 0) {
                            FilterChip(
                                selected = selectedOrigin == origin,
                                onClick = {
                                    selectedOrigin = if (selectedOrigin == origin) null else origin
                                },
                                leadingIcon = {
                                    Icon(
                                        iconForOrigin(origin),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text("${origin.shortLabel} ($count)") },
                            )
                        }
                    }
                }

                if (selectedOrigin == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Organize list",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = groupBySource,
                                onClick = { groupBySource = true },
                                leadingIcon = {
                                    Icon(Icons.Rounded.ViewAgenda, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text("By source") },
                            )
                            FilterChip(
                                selected = !groupBySource,
                                onClick = { groupBySource = false },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Rounded.ViewList, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text("Latest") },
                            )
                        }
                    }
                }
            }
        }

        // 3. Matching Document Records
        if (filteredDocs.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "No processed docs match \"$query\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(18.dp),
                )
            }
        } else if (groupBySource && selectedOrigin == null) {
            val grouped = remember(filteredDocs) {
                SOURCE_DISPLAY_ORDER.mapNotNull { origin ->
                    val items = filteredDocs.filter { it.origin == origin }
                    if (items.isNotEmpty()) origin to items else null
                }
            }
            grouped.forEach { (origin, items) ->
                val groupSaved = items.sumOf { it.savedBytes }
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Icon(
                                        imageVector = iconForOrigin(origin),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier
                                            .padding(6.dp)
                                            .size(16.dp),
                                    )
                                }
                                Text(
                                    origin.groupTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            val savedNote = if (groupSaved > 0L) " • -${SizeUtils.formatSize(groupSaved)}" else ""
                            Text(
                                "${items.size} doc${if (items.size == 1) "" else "s"}$savedNote",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items.forEach { rec ->
                                ProcessedDocRow(
                                    record = rec,
                                    formattedTime = formatter.format(Date(rec.timestampMs)),
                                    onPreview = onPreviewDoc,
                                    onShare = onShareDoc,
                                    onSave = onSaveDoc,
                                    onDelete = onDeleteDoc,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val headerText = selectedOrigin?.groupTitle ?: "All Processed Documents"
                    Text(
                        headerText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                    filteredDocs.forEach { rec ->
                        ProcessedDocRow(
                            record = rec,
                            formattedTime = formatter.format(Date(rec.timestampMs)),
                            onPreview = onPreviewDoc,
                            onShare = onShareDoc,
                            onSave = onSaveDoc,
                            onDelete = onDeleteDoc,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessedDocRow(
    record: ProcessedDocRecord,
    formattedTime: String,
    onPreview: (ProcessedDocRecord, File) -> Unit,
    onShare: (ProcessedDocRecord, File) -> Unit,
    onSave: (ProcessedDocRecord, File) -> Unit,
    onDelete: (ProcessedDocRecord) -> Unit,
) {
    val archivedFile = remember(record.id, record.archivedPath) {
        HistoryStore.existingFileFor(record)
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .tactilePress(
                enabled = archivedFile != null,
                pressedScale = 0.985f,
            ) {
                archivedFile?.let { onPreview(record, it) }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (archivedFile != null) {
                MediaThumbnail(
                    file = archivedFile,
                    isPdf = record.isPdf,
                    size = 46.dp,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (record.isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.width(10.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = record.outputName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (record.savedPct > 0) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                "-${record.savedPct}%",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                // Explicit source lineage: Origin badge + original input filename(s)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            record.originDetail.ifBlank { record.origin.shortLabel },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            maxLines = 1,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "from",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        record.sourceSummary(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val sizeText = if (record.inputBytes > 0L) {
                    "${SizeUtils.formatSize(record.inputBytes)} → ${SizeUtils.formatSize(record.outputBytes)}"
                } else {
                    SizeUtils.formatSize(record.outputBytes)
                }
                val savedTag = if (record.savedToDownloads) " • Saved" else ""
                Text(
                    "$formattedTime • $sizeText$savedTag",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (archivedFile != null) {
                IconButton(
                    onClick = { onShare(record, archivedFile) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        Icons.Rounded.Share,
                        contentDescription = "Share ${record.outputName}",
                        modifier = Modifier.size(17.dp),
                    )
                }
                IconButton(
                    onClick = { onSave(record, archivedFile) },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = if (record.savedToDownloads) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                        contentDescription = "Save ${record.outputName}",
                        tint = if (record.savedToDownloads) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            IconButton(
                onClick = { onDelete(record) },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove record",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

@Composable
private fun RecordStatCard(
    value: String,
    label: String,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        shape = RoundedCornerShape(16.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

private fun iconForOrigin(origin: InputOrigin): ImageVector = when (origin) {
    InputOrigin.SCANNER -> Icons.Rounded.DocumentScanner
    InputOrigin.GALLERY -> Icons.Rounded.PhotoLibrary
    InputOrigin.PDF_FILES -> Icons.Rounded.PictureAsPdf
    InputOrigin.LAN_DROP -> Icons.Rounded.Wifi
    InputOrigin.SHARED_APP -> Icons.Rounded.Share
    InputOrigin.MIXED -> Icons.Rounded.Layers
}
