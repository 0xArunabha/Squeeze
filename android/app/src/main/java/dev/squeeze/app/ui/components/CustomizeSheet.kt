package dev.squeeze.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.squeeze.app.OutputTarget
import dev.squeeze.app.PdfSplitMode
import dev.squeeze.app.SavedPreferences
import dev.squeeze.app.ScanFilter
import dev.squeeze.app.SizeUtils
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CustomizeSheet(
    prefs: SavedPreferences,
    globalScanFilter: ScanFilter,
    customPdfName: String,
    outputPdfPassword: String,
    hasPdfInput: Boolean,
    hasInputs: Boolean,
    defaultPdfNamePlaceholder: String,
    isProcessing: Boolean,
    isSuggestingName: Boolean,
    onUpdatePrefs: ((SavedPreferences) -> SavedPreferences) -> Unit,
    onUpdateScanFilter: (ScanFilter) -> Unit,
    onPdfNameChange: (String) -> Unit,
    onSuggestPdfName: () -> Unit,
    onPasswordChange: (String) -> Unit,
    onOpenCustomBudget: () -> Unit,
    onOpenCustomWatermark: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var sliderQuality by remember(prefs.quality) { mutableFloatStateOf(prefs.quality.toFloat()) }
    var showPassword by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        "Customize Output",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                TextButton(onClick = onDismiss) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {

            // 1. Quality, Resolution & Size Limit
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("Compression")
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Quality",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            if (prefs.target == OutputTarget.PNG && sliderQuality.roundToInt() >= 95) {
                                "Lossless"
                            } else {
                                "${sliderQuality.roundToInt()}%"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = sliderQuality,
                        onValueChange = { sliderQuality = it },
                        onValueChangeFinished = {
                            val committed = sliderQuality.roundToInt()
                            if (committed != prefs.quality) {
                                onUpdatePrefs { it.copy(quality = committed) }
                            }
                        },
                        valueRange = 25f..95f,
                        enabled = !isProcessing,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Max edge", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    val dimOptions = listOf<Pair<String, Int?>>(
                        "Full" to null,
                        "1920px" to 1920,
                        "1280px" to 1280,
                        "800px" to 800,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        dimOptions.forEach { (label, dim) ->
                            FilterChip(
                                selected = prefs.maxDim == dim,
                                onClick = { onUpdatePrefs { it.copy(maxDim = dim) } },
                                enabled = !isProcessing,
                                label = { Text(label) },
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Target max size", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    val presets = listOf<Pair<String, Long?>>(
                        "Off" to null,
                        "200 KB" to 200_000L,
                        "500 KB" to 500_000L,
                        "1 MB" to 1_000_000L,
                        "2 MB" to 2_000_000L,
                        "5 MB" to 5_000_000L,
                    )
                    val isCustomBudget = prefs.targetMaxBytes != null &&
                        presets.none { it.second == prefs.targetMaxBytes }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        presets.forEach { (label, bytes) ->
                            FilterChip(
                                selected = prefs.targetMaxBytes == bytes,
                                onClick = { onUpdatePrefs { it.copy(targetMaxBytes = bytes) } },
                                enabled = !isProcessing,
                                label = { Text(label) },
                            )
                        }
                        FilterChip(
                            selected = isCustomBudget,
                            onClick = onOpenCustomBudget,
                            enabled = !isProcessing,
                            label = {
                                Text(
                                    if (isCustomBudget) {
                                        SizeUtils.formatSize(prefs.targetMaxBytes!!)
                                    } else {
                                        "Custom..."
                                    },
                                )
                            },
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

            // 2. Scan Filter & Watermark
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel("Scan Look & Stamp")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ScanFilter.entries.forEach { sf ->
                        FilterChip(
                            selected = globalScanFilter == sf,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onUpdateScanFilter(sf)
                            },
                            enabled = !isProcessing,
                            label = { Text(sf.label) },
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Watermark stamp", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    val wmPresets = listOf("", "FOR KYC ONLY", "CONFIDENTIAL", "COPY")
                    val isCustomWm = prefs.watermarkText.isNotBlank() && prefs.watermarkText !in wmPresets
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        wmPresets.forEach { preset ->
                            FilterChip(
                                selected = prefs.watermarkText == preset,
                                onClick = { onUpdatePrefs { it.copy(watermarkText = preset) } },
                                enabled = !isProcessing,
                                label = { Text(if (preset.isEmpty()) "Off" else preset) },
                            )
                        }
                        FilterChip(
                            selected = isCustomWm,
                            onClick = onOpenCustomWatermark,
                            enabled = !isProcessing,
                            label = {
                                Text(if (isCustomWm) prefs.watermarkText.take(16) else "Custom...")
                            },
                        )
                    }
                }
            }

            // 3. Reusable PDF Defaults
            if (hasPdfInput || prefs.target == OutputTarget.PDF || prefs.target == OutputTarget.AUTO) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionLabel("PDF Options")

                    SheetToggleRow(
                        title = "Searchable PDF (OCR)",
                        subtitle = "Embed offline selectable text on photos & scanned PDF pages",
                        checked = prefs.searchablePdf,
                        enabled = !isProcessing,
                        onCheckedChange = { v -> onUpdatePrefs { it.copy(searchablePdf = v) } },
                    )

                    SheetToggleRow(
                        title = "Flatten PDFs",
                        subtitle = "Render every page as compressed scan images",
                        checked = prefs.flattenPdf,
                        enabled = !isProcessing,
                        onCheckedChange = { v -> onUpdatePrefs { it.copy(flattenPdf = v) } },
                    )

                    val showSplitControls = prefs.target == OutputTarget.PDF ||
                        (hasPdfInput && prefs.target == OutputTarget.AUTO && !prefs.flattenPdf)
                    if (showSplitControls) {
                        val availableModes = if (prefs.target == OutputTarget.PDF) {
                            listOf(PdfSplitMode.OFF, PdfSplitMode.UNDER_CAP)
                        } else {
                            PdfSplitMode.entries
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "Split PDF mode",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                availableModes.forEach { mode ->
                                    FilterChip(
                                        selected = prefs.pdfSplitMode == mode,
                                        onClick = {
                                            onUpdatePrefs { cur ->
                                                val nextBudget = if (mode == PdfSplitMode.UNDER_CAP && cur.targetMaxBytes == null) {
                                                    2_000_000L
                                                } else {
                                                    cur.targetMaxBytes
                                                }
                                                cur.copy(pdfSplitMode = mode, targetMaxBytes = nextBudget)
                                            }
                                        },
                                        enabled = !isProcessing,
                                        label = {
                                            val suffix = if (mode == PdfSplitMode.UNDER_CAP && prefs.targetMaxBytes != null) {
                                                " (${SizeUtils.formatSize(prefs.targetMaxBytes)})"
                                            } else {
                                                ""
                                            }
                                            Text("${mode.label}$suffix")
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 4. Current Batch File Name & Password Lock (per-batch rather than global defaults)
            if (prefs.target == OutputTarget.PDF || (hasPdfInput && prefs.target == OutputTarget.AUTO)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SectionLabel("This Batch Export")
                        Text(
                            "Cleared when you clear the queue.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (prefs.target == OutputTarget.PDF) {
                        OutlinedTextField(
                            value = customPdfName,
                            onValueChange = onPdfNameChange,
                            enabled = !isProcessing,
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            label = { Text("PDF file name") },
                            placeholder = { Text(defaultPdfNamePlaceholder) },
                            trailingIcon = {
                                if (hasInputs) {
                                    IconButton(
                                        enabled = !isProcessing && !isSuggestingName,
                                        onClick = onSuggestPdfName,
                                    ) {
                                        if (isSuggestingName) {
                                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Rounded.AutoAwesome, contentDescription = "Auto-name from OCR")
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    OutlinedTextField(
                        value = outputPdfPassword,
                        onValueChange = onPasswordChange,
                        enabled = !isProcessing,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        label = { Text("Protect output PDF with password") },
                        visualTransformation = if (showPassword) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle password",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun SheetToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
