package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.ScreenLockLandscape
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TabletAndroid
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.PlaybackSettings
import com.example.ui.screens.AppleDivider
import com.example.ui.screens.AppleSectionHeader
import com.example.ui.screens.AppleSettingIcon
import com.example.ui.screens.AppleToggleRow
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneWhite
import com.example.widget.ZuneCompactWidgetProvider
import com.example.widget.ZuneExpandedWidgetProvider
import com.example.widget.ZuneWidgetStateStore

/**
 * Tucked cleanly inside Settings → System & Controls, providing a live Zune Metro widget
 * preview, one-tap Home Screen Widget pinning (Compact 4x1 Bar & Expanded 4x2 Card),
 * widget display toggles, Dock/Car Mode wake lock control, and Tablet Persistent Now Playing
 * side pane settings.
 */
@Composable
fun SettingsWidgetsAndDisplayCard(
    playbackSettings: PlaybackSettings,
    onUpdatePlaybackSettings: ((PlaybackSettings) -> Unit)?,
    onPinCompactWidget: (() -> Boolean)? = null,
    onPinExpandedWidget: (() -> Boolean)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pinFeedbackMessage by remember { mutableStateOf<String?>(null) }
    val requestedText = stringResource(R.string.settings_widget_pin_requested)
    val manualHintText = stringResource(R.string.settings_widget_pin_manual_hint)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_widgets_display_section")
    ) {
        AppleSectionHeader(title = stringResource(R.string.settings_widgets_display_header))

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_widgets_display_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Home Screen Widget live Zune preview + pinning row
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppleSettingIcon(
                            icon = Icons.Default.Widgets,
                            backgroundColor = ZunePink
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.settings_widget_pin_title),
                                style = MaterialTheme.typography.bodyLarge,
                                color = ZuneTextPrimary,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = stringResource(R.string.settings_widget_pin_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    ZuneMetroWidgetLivePreview(
                        playbackSettings = playbackSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_widget_live_preview")
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                val accepted = onPinCompactWidget?.invoke()
                                    ?: ZuneWidgetStateStore.requestPinWidget(
                                        context,
                                        ZuneCompactWidgetProvider::class.java
                                    )
                                pinFeedbackMessage = if (accepted) requestedText else manualHintText
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ZunePink,
                                contentColor = ZuneWhite
                            ),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("settings_pin_compact_widget_btn")
                        ) {
                            Text(
                                text = stringResource(R.string.settings_widget_pin_compact),
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                val accepted = onPinExpandedWidget?.invoke()
                                    ?: ZuneWidgetStateStore.requestPinWidget(
                                        context,
                                        ZuneExpandedWidgetProvider::class.java
                                    )
                                pinFeedbackMessage = if (accepted) requestedText else manualHintText
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                ZunePink.copy(alpha = 0.7f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("settings_pin_expanded_widget_btn")
                        ) {
                            Text(
                                text = stringResource(R.string.settings_widget_pin_expanded),
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }

                    if (!pinFeedbackMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(ZuneSurfaceHighlight.copy(alpha = 0.55f))
                                .border(1.dp, ZuneCyan.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("settings_widget_pin_feedback")
                        ) {
                            Text(
                                text = pinFeedbackMessage.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneCyan
                            )
                        }
                    }
                }

                AppleDivider()

                AppleToggleRow(
                    icon = Icons.Default.DirectionsCar,
                    iconColor = ZuneCyan,
                    title = stringResource(R.string.settings_widget_car_mode_title),
                    subtitle = stringResource(R.string.settings_widget_car_mode_subtitle),
                    checked = playbackSettings.widgetShowCarModeAction,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(widgetShowCarModeAction = enabled)
                        )
                    },
                    switchTestTag = "settings_widget_car_mode_switch"
                )

                AppleDivider()

                AppleToggleRow(
                    icon = Icons.Default.GraphicEq,
                    iconColor = ZuneOrange,
                    title = stringResource(R.string.settings_widget_audio_badge_title),
                    subtitle = stringResource(R.string.settings_widget_audio_badge_subtitle),
                    checked = playbackSettings.widgetShowAudioModeBadge,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(widgetShowAudioModeBadge = enabled)
                        )
                    },
                    switchTestTag = "settings_widget_audio_badge_switch"
                )

                AppleDivider()

                AppleToggleRow(
                    icon = Icons.Default.ScreenLockLandscape,
                    iconColor = PlexGold,
                    title = stringResource(R.string.settings_dock_wake_lock_title),
                    subtitle = stringResource(R.string.settings_dock_wake_lock_subtitle),
                    checked = playbackSettings.keepScreenOnDockMode,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(keepScreenOnDockMode = enabled)
                        )
                    },
                    switchTestTag = "settings_dock_wake_lock_switch"
                )

                AppleDivider()

                AppleToggleRow(
                    icon = Icons.Default.TabletAndroid,
                    iconColor = ZuneGreen,
                    title = stringResource(R.string.settings_tablet_side_pane_title),
                    subtitle = stringResource(R.string.settings_tablet_side_pane_subtitle),
                    checked = playbackSettings.tabletPersistentNowPlayingPaneEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(tabletPersistentNowPlayingPaneEnabled = enabled)
                        )
                    },
                    switchTestTag = "settings_tablet_side_pane_switch"
                )
            }
        }
    }
}

/**
 * Live Zune HD / Metro visual preview inside Settings showing the atmospheric ambient orbs,
 * panoramic lowercase watermark, vertical magenta-to-orange rail, sharp album tile, and
 * reactive Car Mode & Audio Mode Badge toggles.
 */
@Composable
private fun ZuneMetroWidgetLivePreview(
    playbackSettings: PlaybackSettings,
    modifier: Modifier = Modifier
) {
    val isDune = playbackSettings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
    val primaryAccent = if (isDune) Color(0xFFE87A24) else ZunePink
    val secondaryAccent = if (isDune) Color(0xFF2EB9FF) else ZuneOrange
    val baseObsidian = if (isDune) Color(0xFF100B08) else Color(0xFF07090F)
    val artistTint = if (isDune) Color(0xFFFFB870) else Color(0xFFFF66B5)
    val audioBadgeLabel = remember(playbackSettings) {
        ZuneWidgetStateStore.resolveAudioModeBadge(playbackSettings)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(baseObsidian)
            .border(
                width = 1.dp,
                color = if (isDune) primaryAccent.copy(alpha = 0.35f) else ZuneWhite.copy(alpha = 0.16f),
                shape = RoundedCornerShape(8.dp)
            )
    ) {
        // Atmospheric ambient orbs + subtle gradient depth matching ZuneWidgetBackdropRenderer
        Canvas(modifier = Modifier.matchParentSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryAccent.copy(alpha = 0.38f), Color.Transparent),
                    center = Offset(size.width * 0.16f, size.height * 0.32f),
                    radius = size.height * 0.95f
                ),
                radius = size.height * 0.95f,
                center = Offset(size.width * 0.16f, size.height * 0.32f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(secondaryAccent.copy(alpha = 0.28f), Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.18f),
                    radius = size.height * 0.78f
                ),
                radius = size.height * 0.78f,
                center = Offset(size.width * 0.88f, size.height * 0.18f)
            )
        }

        // Oversized ultra-light panoramic lowercase Zune Metro watermark
        Text(
            text = stringResource(R.string.widget_preview_sample_artist),
            color = ZuneWhite.copy(alpha = 0.08f),
            fontSize = 42.sp,
            fontWeight = FontWeight.Thin,
            letterSpacing = (-1.5).sp,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 2.dp, end = 4.dp)
        )

        // Signature vertical Zune magenta-to-orange (or Dune spice-to-blue) left rail
        Box(modifier = Modifier.matchParentSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(Brush.verticalGradient(listOf(primaryAccent, secondaryAccent)))
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 13.dp, top = 10.dp, end = 12.dp, bottom = 9.dp)
        ) {
            // Top editorial artwork + metadata row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Sharp Zune square artwork tile mockup
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    primaryAccent.copy(alpha = 0.9f),
                                    Color(0xFF1A1024),
                                    secondaryAccent.copy(alpha = 0.85f)
                                )
                            )
                        )
                        .border(1.dp, ZuneWhite.copy(alpha = 0.25f), RoundedCornerShape(3.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = ZuneWhite,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.widget_pivot_now_playing),
                            color = ZuneWhite.copy(alpha = 0.68f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Light,
                            letterSpacing = 0.5.sp
                        )
                        if (playbackSettings.widgetShowAudioModeBadge) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(primaryAccent.copy(alpha = 0.22f))
                                    .border(0.75.dp, primaryAccent.copy(alpha = 0.65f), RoundedCornerShape(3.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                                    .testTag("settings_widget_preview_audio_badge")
                            ) {
                                Text(
                                    text = audioBadgeLabel,
                                    color = artistTint,
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.6.sp
                                )
                            }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = "3/12",
                            color = ZuneWhite.copy(alpha = 0.52f),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Light
                        )
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = stringResource(R.string.widget_preview_sample_title),
                        color = ZuneWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.widget_preview_sample_artist),
                        color = artistTint,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Light,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Gradient hairline divider above transport deck
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(primaryAccent.copy(alpha = 0.65f), secondaryAccent.copy(alpha = 0.35f), Color.Transparent)
                        )
                    )
            )

            Spacer(modifier = Modifier.height(7.dp))

            // Transport deck preview row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(ZuneWhite.copy(alpha = 0.1f))
                        .border(0.5.dp, ZuneWhite.copy(alpha = 0.16f), RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Favorite,
                        contentDescription = null,
                        tint = primaryAccent,
                        modifier = Modifier.size(14.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = null,
                        tint = ZuneWhite.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 34.dp, height = 28.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(Brush.linearGradient(listOf(primaryAccent, secondaryAccent)))
                            .border(0.75.dp, ZuneWhite.copy(alpha = 0.35f), RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Pause,
                            contentDescription = null,
                            tint = ZuneWhite,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = null,
                        tint = ZuneWhite.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (playbackSettings.widgetShowCarModeAction) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ZuneWhite.copy(alpha = 0.1f))
                            .border(0.5.dp, ZuneWhite.copy(alpha = 0.16f), RoundedCornerShape(4.dp))
                            .testTag("settings_widget_preview_car_mode"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.DirectionsCar,
                            contentDescription = null,
                            tint = ZuneCyan,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.size(28.dp))
                }
            }
        }

        // Bottom live glowing progress hairline
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.5.dp)
                .background(ZuneWhite.copy(alpha = 0.12f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.62f)
                    .fillMaxSize()
                    .background(Brush.horizontalGradient(listOf(primaryAccent, secondaryAccent)))
            )
        }
    }
}
