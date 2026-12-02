package dev.squeeze.app.ui.components

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.squeeze.app.BuildConfig
import dev.squeeze.app.LifetimeStats
import dev.squeeze.app.SavedPreferences
import dev.squeeze.app.SizeUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    prefs: SavedPreferences,
    cacheBytes: Long,
    stats: LifetimeStats,
    onUpdatePrefs: ((SavedPreferences) -> SavedPreferences) -> Unit,
    onOpenHistory: () -> Unit,
    onClearCache: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Preferences",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SettingToggleRow(
                    title = "Material You colors",
                    subtitle = "Match phone wallpaper palette",
                    checked = prefs.useDynamicColor,
                    onCheckedChange = { v -> onUpdatePrefs { it.copy(useDynamicColor = v) } },
                )
            }

            SettingToggleRow(
                title = "Keep EXIF metadata",
                subtitle = "Preserve camera & GPS tags on JPG/WebP",
                checked = prefs.keepExif,
                onCheckedChange = { v -> onUpdatePrefs { it.copy(keepExif = v) } },
            )

            SettingToggleRow(
                title = "Add _min filename suffix",
                subtitle = "Save outputs like photo_min.jpg",
                checked = prefs.appendMinSuffix,
                onCheckedChange = { v -> onUpdatePrefs { it.copy(appendMinSuffix = v) } },
            )

            SettingToggleRow(
                title = "Auto-squeeze on Share",
                subtitle = "Compress & open Share when sent from another app",
                checked = prefs.autoSqueezeIncoming,
                onCheckedChange = { v -> onUpdatePrefs { it.copy(autoSqueezeIncoming = v) } },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        "Processed records",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "${SizeUtils.formatSize(stats.totalSavedBytes)} saved • ${stats.totalFiles} files",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = onOpenHistory,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Open Records")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        "Temporary cache",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        SizeUtils.formatSize(cacheBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = onClearCache,
                    enabled = cacheBytes > 0L,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Clear")
                }
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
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
        )
    }
}
