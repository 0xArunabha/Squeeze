package dev.squeeze.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.squeeze.app.OutputTarget
import dev.squeeze.app.PdfSplitMode
import dev.squeeze.app.ScanFilter
import dev.squeeze.app.SizeUtils
import dev.squeeze.app.WorkflowProfile

private data class WorkflowGroup(
    val title: String,
    val items: List<WorkflowProfile>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkflowsSheet(
    workflows: List<WorkflowProfile>,
    activeWorkflowId: String?,
    onApply: (WorkflowProfile) -> Unit,
    onSaveCurrent: () -> Unit,
    onDeleteCustom: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val grouped = remember(workflows) {
        val custom = workflows.filter { !it.isBuiltIn }
        val builtIns = workflows.filter { it.isBuiltIn }
        val docBuiltIns = builtIns.filter { it.target == OutputTarget.PDF }
        val photoBuiltIns = builtIns.filter { it.target != OutputTarget.PDF }
        buildList {
            if (custom.isNotEmpty()) add(WorkflowGroup("Saved Workflows", custom))
            if (docBuiltIns.isNotEmpty()) add(WorkflowGroup("Documents & PDFs", docBuiltIns))
            if (photoBuiltIns.isNotEmpty()) add(WorkflowGroup("Photos & Sharing", photoBuiltIns))
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        "Workflows",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                FilledTonalButton(
                    onClick = onSaveCurrent,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Save current")
                }
            }

            Text(
                "One-tap recipes organized by saved profiles, document PDFs, and photo sharing.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                grouped.forEach { section ->
                    item(key = "hdr_${section.title}") {
                        Text(
                            text = section.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                        )
                    }
                    items(section.items, key = { it.id }) { wf ->
                        WorkflowRowCard(
                            workflow = wf,
                            selected = wf.id == activeWorkflowId,
                            onSelect = {
                                onApply(wf)
                                onDismiss()
                            },
                            onDelete = { onDeleteCustom(wf.id) },
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun WorkflowRowCard(
    workflow: WorkflowProfile,
    selected: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val summary = remember(workflow) {
        buildString {
            append(workflow.target.label)
            append(" • ${workflow.quality}%")
            append(workflow.maxDim?.let { " • ${it}px" } ?: " • Full")
            workflow.targetMaxBytes?.let { append(" • <= ${SizeUtils.formatSize(it)}") }
            if (workflow.scanFilter != ScanFilter.NONE) append(" • ${workflow.scanFilter.label}")
            if (workflow.searchablePdf) append(" • OCR")
            if (workflow.pdfSplitMode != PdfSplitMode.OFF) append(" • ${workflow.pdfSplitMode.label}")
            if (workflow.watermarkText.isNotBlank()) append(" • ${workflow.watermarkText}")
        }
    }

    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .tactilePress(pressedScale = 0.985f, onClick = onSelect),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    workflow.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (selected) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = "Active",
                    tint = MaterialTheme.colorScheme.primary,
                )
            } else if (!workflow.isBuiltIn) {
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete workflow",
                    )
                }
            }
        }
    }
}
