package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.player.UsbDacSignalSnapshot
import com.example.model.DeviceAudioProfile
import com.example.model.PlaybackSettings
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

/**
 * Single-toggle "Auto EQ per Device" settings card with live active output telemetry
 * and an expandable drawer to inspect or reset remembered device profiles.
 */
@Composable
fun AutoEqPerDeviceCard(
    settings: PlaybackSettings,
    usbDacSnapshot: UsbDacSignalSnapshot,
    savedProfiles: List<DeviceAudioProfile>,
    onToggleEnabled: (Boolean) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onClearAllProfiles: () -> Unit,
    modifier: Modifier = Modifier
) {
    var expandedDevices by remember { mutableStateOf(false) }

    val activeProfileSummary = remember(
        settings.parametricEq,
        settings.zuneEffectLevel,
        settings.replayGainMode,
        settings.bitPerfectStreamingEnabled
    ) {
        DeviceAudioProfile.fromPlaybackSettings(
            deviceKey = usbDacSnapshot.activeDeviceKey,
            displayName = usbDacSnapshot.activeDeviceName,
            deviceTypeLabel = usbDacSnapshot.activeDeviceTypeLabel,
            settings = settings
        ).toSummaryLabel()
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("auto_eq_per_device_card")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (settings.autoEqPerDeviceEnabled) ZuneCyan.copy(alpha = 0.16f)
                                else ZuneSurfaceVariant
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = stringResource(R.string.auto_eq_per_device_title),
                            tint = if (settings.autoEqPerDeviceEnabled) ZuneCyan else ZuneTextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.auto_eq_per_device_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.auto_eq_per_device_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            lineHeight = 16.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = settings.autoEqPerDeviceEnabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = ZuneWhite,
                        checkedTrackColor = ZuneCyan,
                        uncheckedThumbColor = ZuneTextSecondary,
                        uncheckedTrackColor = ZuneSurfaceVariant
                    ),
                    modifier = Modifier.testTag("auto_eq_per_device_switch")
                )
            }

            AnimatedVisibility(visible = settings.autoEqPerDeviceEnabled) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    // Active output status pill
                    Surface(
                        color = ZuneSurfaceVariant.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ZuneCyan.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(ZuneGreen)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(
                                        R.string.auto_eq_active_output_label,
                                        usbDacSnapshot.activeDeviceName
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = activeProfileSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneCyan,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    if (savedProfiles.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { expandedDevices = !expandedDevices }
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                                .testTag("auto_eq_saved_devices_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.auto_eq_saved_devices_count, savedProfiles.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneTextSecondary,
                                fontWeight = FontWeight.Medium
                            )
                            Icon(
                                imageVector = if (expandedDevices) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = stringResource(R.string.auto_eq_saved_devices_cd),
                                tint = ZuneTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        AnimatedVisibility(visible = expandedDevices) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                savedProfiles.forEach { profile ->
                                    val isCurrent = profile.deviceKey == usbDacSnapshot.activeDeviceKey
                                    val deviceIcon = when {
                                        profile.deviceKey.startsWith("usb_dac") -> Icons.Default.Usb
                                        profile.deviceKey.startsWith("builtin_speaker") -> Icons.Default.Speaker
                                        else -> Icons.Default.Headphones
                                    }
                                    Surface(
                                        color = if (isCurrent) ZuneSurfaceHighlight else ZuneSurfaceVariant.copy(alpha = 0.5f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = if (isCurrent) BorderStroke(1.dp, ZunePink.copy(alpha = 0.45f)) else null,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = deviceIcon,
                                                contentDescription = null,
                                                tint = if (isCurrent) ZunePink else ZuneTextSecondary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = profile.displayName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = ZuneWhite,
                                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${profile.deviceTypeLabel} • ${profile.toSummaryLabel()}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZuneTextTertiary,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            IconButton(
                                                onClick = { onDeleteProfile(profile.deviceKey) },
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .testTag("auto_eq_delete_${profile.deviceKey}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = stringResource(R.string.auto_eq_reset_device_cd),
                                                    tint = ZuneTextTertiary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                if (savedProfiles.size > 1) {
                                    HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        TextButton(
                                            onClick = onClearAllProfiles,
                                            modifier = Modifier.testTag("auto_eq_clear_all_button")
                                        ) {
                                            Text(
                                                text = stringResource(R.string.auto_eq_clear_all),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneTextSecondary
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
    }
}
