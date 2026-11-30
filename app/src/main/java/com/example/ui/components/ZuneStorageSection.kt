package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.storage.StorageMetricsSnapshot
import com.example.data.storage.ZuneStorageManager
import com.example.ui.theme.DefaultZuneOrange
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneThemeColorController
import com.example.ui.theme.ZuneWhite
import java.util.Locale

fun formatStorageBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.1f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.0f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}

/**
 * Dedicated settings section for Smart Caching, Offline Downloads, and Storage Volume (SD Card) selection.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZuneStorageSection(
    metrics: StorageMetricsSnapshot,
    onSelectVolume: (String) -> Unit,
    onSetSmartCacheLimitMb: (Int) -> Unit,
    onSetOfflineDownloadLimitMb: (Int) -> Unit,
    onToggleAggressiveSmartCache: (Boolean) -> Unit,
    onToggleDownloadOverWifiOnly: (Boolean) -> Unit,
    onClearSmartCache: () -> Unit,
    onClearAllDownloads: () -> Unit,
    alwaysTranscodeOnMobileData: Boolean = true,
    mobileDataMaxBitrateKbps: Int = 128,
    onToggleAlwaysTranscodeOnMobileData: ((Boolean) -> Unit)? = null,
    onSelectMobileDataMaxBitrateKbps: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val animatedPrimary by animateColorAsState(
        targetValue = ZuneThemeColorController.targetPalette.primaryAccent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "storage_card_accent"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_storage_section_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = ZuneSurface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // Header: Title & Active Volume Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(animatedPrimary.copy(alpha = 0.20f))
                        .border(1.dp, animatedPrimary.copy(alpha = 0.40f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (metrics.selectedVolumeId.contains("sdcard")) Icons.Default.SdCard else Icons.Default.Storage,
                        contentDescription = "Storage Management",
                        tint = animatedPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Smart Cache & Offline Storage",
                        style = MaterialTheme.typography.titleMedium,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Drive: ${metrics.selectedVolumeName} (${formatStorageBytes(metrics.volumeFreeBytes)} free)",
                        style = MaterialTheme.typography.bodySmall,
                        color = animatedPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // =========================================================================
            // 1. STORAGE VOLUME PICKER (Shown ONLY when External / Secondary Storage exists)
            // =========================================================================
            if (metrics.hasExternalOrSecondaryStorage) {
                Text(
                    text = "STORAGE LOCATION",
                    style = MaterialTheme.typography.labelSmall,
                    color = ZuneTextSecondary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                Spacer(modifier = Modifier.height(8.dp))

                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("storage_volume_picker_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    metrics.availableVolumes.forEach { volume ->
                        val isSelected = volume.id == metrics.selectedVolumeId
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectVolume(volume.id) }
                                .testTag("storage_vol_${volume.id}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) ZuneSurfaceHighlight else ZuneSurfaceVariant,
                            border = if (isSelected) {
                                androidx.compose.foundation.BorderStroke(1.5.dp, animatedPrimary)
                            } else null
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (volume.isRemovable || volume.isSecondaryOrExternal) {
                                        Icons.Default.SdCard
                                    } else {
                                        Icons.Default.SdStorage
                                    },
                                    contentDescription = null,
                                    tint = if (isSelected) animatedPrimary else ZuneTextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = volume.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Text(
                                        text = "${formatStorageBytes(volume.freeBytes)} free",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextTertiary,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))
            }

            // =========================================================================
            // 2. VISUAL STORAGE USAGE BREAKDOWN BAR
            // =========================================================================
            val totalBytes = metrics.volumeTotalBytes.coerceAtLeast(1L)
            val cacheFraction = (metrics.smartCacheBytes.toFloat() / totalBytes).coerceIn(0.01f, 1f)
            val downloadFraction = (metrics.offlineDownloadsBytes.toFloat() / totalBytes).coerceIn(0.01f, 1f)
            val freeFraction = (metrics.volumeFreeBytes.toFloat() / totalBytes).coerceIn(0f, 1f)

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Storage Space Breakdown",
                        style = MaterialTheme.typography.labelMedium,
                        color = ZuneTextSecondary
                    )
                    Text(
                        text = "Total: ${formatStorageBytes(metrics.volumeTotalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextTertiary
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Multi-colored Storage Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(ZuneSurfaceVariant)
                        .testTag("storage_usage_bar")
                ) {
                    // Smart Cache Segment (Primary Accent)
                    Box(
                        modifier = Modifier
                            .weight(cacheFraction.coerceAtLeast(0.005f))
                            .height(14.dp)
                            .background(animatedPrimary)
                    )
                    // Offline Downloads Segment (Gold)
                    Box(
                        modifier = Modifier
                            .weight(downloadFraction.coerceAtLeast(0.005f))
                            .height(14.dp)
                            .background(PlexGold)
                    )
                    // Free / Available Space Segment (Dark/Surface)
                    Box(
                        modifier = Modifier
                            .weight(freeFraction.coerceAtLeast(0.01f))
                            .height(14.dp)
                            .background(ZuneSurfaceHighlight.copy(alpha = 0.4f))
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Legend
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    StorageLegendItem(
                        color = animatedPrimary,
                        label = "Smart Cache",
                        value = formatStorageBytes(metrics.smartCacheBytes)
                    )
                    StorageLegendItem(
                        color = PlexGold,
                        label = "Downloads",
                        value = "${formatStorageBytes(metrics.offlineDownloadsBytes)} (${metrics.downloadedTrackCount})"
                    )
                    StorageLegendItem(
                        color = ZuneTextTertiary,
                        label = "Free Space",
                        value = formatStorageBytes(metrics.volumeFreeBytes)
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.5f), thickness = 0.5.dp)
            Spacer(modifier = Modifier.height(16.dp))

            // =========================================================================
            // 3. AGGRESSIVE SMART PRE-CACHING & QUOTA
            // =========================================================================
            StorageToggleRow(
                icon = Icons.Default.Bolt,
                iconColor = animatedPrimary,
                title = "Aggressive Smart Pre-Caching",
                subtitle = if (metrics.aggressiveSmartCacheEnabled) {
                    "Pre-buffers upcoming tracks up to ${metrics.smartCacheLimitMb.let { if (it <= 0) "Unlimited" else if (it >= 1024) "${it / 1024} GB" else "$it MB" }}"
                } else {
                    "Off — Only buffers the currently playing track"
                },
                checked = metrics.aggressiveSmartCacheEnabled,
                onCheckedChange = onToggleAggressiveSmartCache,
                switchTestTag = "toggle_aggressive_cache_switch"
            )

            AnimatedVisibility(visible = metrics.aggressiveSmartCacheEnabled) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Text(
                        text = "SMART CACHE LIMIT",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextSecondary,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                    Text(
                        text = "Maximum space used to pre-buffer upcoming tracks",
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextTertiary
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    val cacheLimits = remember {
                        listOf(
                            ZuneStorageManager.LIMIT_500_MB to "500 MB",
                            ZuneStorageManager.LIMIT_1_GB to "1 GB",
                            ZuneStorageManager.LIMIT_2_GB to "2 GB",
                            ZuneStorageManager.LIMIT_5_GB to "5 GB",
                            ZuneStorageManager.LIMIT_10_GB to "10 GB",
                            ZuneStorageManager.LIMIT_UNLIMITED to "Unlimited"
                        )
                    }

                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cache_limit_chips"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        cacheLimits.forEach { (mb, label) ->
                            val isSelected = metrics.smartCacheLimitMb == mb
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSetSmartCacheLimitMb(mb) },
                                label = { Text(label, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = animatedPrimary,
                                    selectedLabelColor = ZuneWhite,
                                    containerColor = ZuneSurfaceVariant,
                                    labelColor = ZuneTextSecondary
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.testTag("cache_limit_$mb")
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.5f), thickness = 0.5.dp)
            Spacer(modifier = Modifier.height(12.dp))

            // =========================================================================
            // 4. OFFLINE DOWNLOADS & NETWORK RULE
            // =========================================================================
            StorageToggleRow(
                icon = Icons.Default.Wifi,
                iconColor = ZuneCyan,
                title = "Download over Wi-Fi Only",
                subtitle = "Restrict permanent offline downloads to Wi-Fi networks",
                checked = metrics.downloadOverWifiOnly,
                onCheckedChange = onToggleDownloadOverWifiOnly,
                switchTestTag = "toggle_wifi_only_downloads_switch"
            )

            if (onToggleAlwaysTranscodeOnMobileData != null) {
                Spacer(modifier = Modifier.height(8.dp))

                StorageToggleRow(
                    icon = Icons.Default.CloudSync,
                    iconColor = ZuneGreen,
                    title = "Automatic Server-Side Transcoding on Mobile Data",
                    subtitle = if (alwaysTranscodeOnMobileData) {
                        "Transcode non-offline tracks server-side to ${mobileDataMaxBitrateKbps} kbps Ogg Opus on mobile data for consistent playback without excessive data usage"
                    } else {
                        "Off — Stream original un-transcoded quality even over mobile data"
                    },
                    checked = alwaysTranscodeOnMobileData,
                    onCheckedChange = onToggleAlwaysTranscodeOnMobileData,
                    switchTestTag = "storage_mobile_data_transcode_switch"
                )

                AnimatedVisibility(visible = alwaysTranscodeOnMobileData) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp, bottom = 4.dp)
                            .testTag("storage_mobile_data_bitrate_panel")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "MOBILE DATA TRANSCODE BITRATE",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextSecondary,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.5.sp
                            )
                            Text(
                                text = "${mobileDataMaxBitrateKbps} kbps Ogg",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneGreen,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val mobileBitrates = listOf(64, 96, 128, 192, 256)
                            mobileBitrates.forEach { kbps ->
                                val isSelected = mobileDataMaxBitrateKbps == kbps
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (isSelected) ZuneGreen.copy(alpha = 0.22f)
                                            else ZuneSurfaceVariant
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) ZuneGreen else Color.White.copy(alpha = 0.1f),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable {
                                            onSelectMobileDataMaxBitrateKbps?.invoke(kbps)
                                        }
                                        .padding(vertical = 8.dp)
                                        .testTag("storage_mobile_data_bitrate_${kbps}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${kbps}k",
                                        color = if (isSelected) ZuneGreen else ZuneTextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "OFFLINE DOWNLOADS LIMIT",
                style = MaterialTheme.typography.labelSmall,
                color = ZuneTextSecondary,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
            Text(
                text = "Budget for permanent offline albums and tracks",
                style = MaterialTheme.typography.bodySmall,
                color = ZuneTextTertiary
            )
            Spacer(modifier = Modifier.height(8.dp))

            val downloadLimits = remember {
                listOf(
                    ZuneStorageManager.LIMIT_1_GB to "1 GB",
                    ZuneStorageManager.LIMIT_2_GB to "2 GB",
                    ZuneStorageManager.LIMIT_5_GB to "5 GB",
                    ZuneStorageManager.LIMIT_10_GB to "10 GB",
                    ZuneStorageManager.LIMIT_20_GB to "20 GB",
                    ZuneStorageManager.LIMIT_UNLIMITED to "Unlimited"
                )
            }

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("download_limit_chips"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                downloadLimits.forEach { (mb, label) ->
                    val isSelected = metrics.offlineDownloadLimitMb == mb
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSetOfflineDownloadLimitMb(mb) },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = PlexGold,
                            selectedLabelColor = ZuneWhite,
                            containerColor = ZuneSurfaceVariant,
                            labelColor = ZuneTextSecondary
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("download_limit_$mb")
                    )
                }
            }

            // =========================================================================
            // 5. STORAGE CLEANUP ACTIONS (Only shown when cached or downloaded bytes exist)
            // =========================================================================
            val hasCacheToClear = metrics.smartCacheBytes > 0L
            val hasDownloadsToClear = metrics.offlineDownloadsBytes > 0L || metrics.downloadedTrackCount > 0
            AnimatedVisibility(visible = hasCacheToClear || hasDownloadsToClear) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.5f), thickness = 0.5.dp)
                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (hasCacheToClear) {
                            OutlinedButton(
                                onClick = onClearSmartCache,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_clear_smart_cache"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZuneTextPrimary)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = ZuneTextSecondary
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Clear Cache", fontSize = 12.sp)
                            }
                        }

                        if (hasDownloadsToClear) {
                            OutlinedButton(
                                onClick = onClearAllDownloads,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("btn_clear_all_downloads"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZunePink)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteSweep,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = ZunePink
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Delete Downloads", fontSize = 12.sp, color = ZunePink)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageLegendItem(
    color: Color,
    label: String,
    value: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Column {
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = ZuneTextTertiary, fontSize = 10.sp)
            Text(text = value, style = MaterialTheme.typography.labelSmall, color = ZuneWhite, fontWeight = FontWeight.Bold, fontSize = 11.sp)
        }
    }
}

@Composable
private fun StorageToggleRow(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTestTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(iconColor.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconColor,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = ZuneWhite
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ZuneTextSecondary,
                fontSize = 11.sp,
                lineHeight = 14.sp
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTestTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = ZuneWhite,
                checkedTrackColor = iconColor,
                uncheckedTrackColor = ZuneSurfaceVariant
            )
        )
    }
}
