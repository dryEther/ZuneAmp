package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.model.PredictiveCacheUiState
import com.example.model.QueueRunwayItem
import com.example.model.QuickMix
import com.example.model.Track
import com.example.model.TrackBufferVisualState
import com.example.ui.animation.zuneTilt
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneAmber
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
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

/**
 * Compact, Zune-styled Home Quickplay DJ & Predictive Cache Deck.
 *
 * Surfaces live instant-start cache readiness, one-tap station warming, Sonic Adventure launch,
 * and instant Guest DJ switching directly on the Home hub without adding verbose descriptions.
 */
@Composable
fun HomeQuickplayCommandDeck(
    predictiveState: PredictiveCacheUiState,
    activeDjMode: DjMode,
    isGuestDjEnabled: Boolean,
    onOpenPredictiveSheet: () -> Unit,
    onToggleWarmAll: () -> Unit,
    onSelectDjMode: (DjMode) -> Unit,
    onLaunchSmartShuffle: () -> Unit,
    onOpenSonicAdventure: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val skinMode = ZuneThemeColorController.activeSkinMode
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val accentPrimary = if (isDune) DuneSpiceOrange else ZunePink
    val accentInstant = if (isDune) DunePoisonBlue else ZuneCyan
    val pillShape = if (isDune) CutCornerShape(8.dp) else RoundedCornerShape(10.dp)

    val pulseAlpha = if (predictiveState.isWarming) {
        val transition = rememberInfiniteTransition(label = "predictive_warm_pulse")
        val anim by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750),
                repeatMode = RepeatMode.Reverse
            ),
            label = "predictive_warm_alpha"
        )
        anim
    } else {
        1f
    }

    val summaryLabel = when {
        predictiveState.isWarming && predictiveState.activeMixTitle.isNotBlank() ->
            stringResource(R.string.home_dj_deck_warming, predictiveState.activeMixTitle)
        predictiveState.queueLookaheadCount > 0 ->
            stringResource(
                R.string.home_dj_deck_ready_summary,
                predictiveState.queueReadyCount,
                predictiveState.queueLookaheadCount,
                predictiveState.instantReadyStationCount
            )
        predictiveState.instantReadyStationCount > 0 ->
            stringResource(R.string.home_dj_deck_stations_instant, predictiveState.instantReadyStationCount)
        predictiveState.wifiBlockedOnCellular ->
            stringResource(R.string.home_dj_deck_wifi_paused)
        else ->
            stringResource(R.string.home_dj_deck_predictive_ready)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp)
            .testTag("home_quickplay_command_deck"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Row 1: Instant Cache Telemetry Pill + Quick Warm + Sonic Adventure
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(pillShape)
                    .clickable(onClick = onOpenPredictiveSheet)
                    .testTag("home_predictive_cache_pill"),
                contentAlignment = Alignment.CenterStart
            ) {
                Surface(
                    shape = pillShape,
                    color = ZuneSurfaceVariant,
                    border = BorderStroke(
                        width = 1.dp,
                        color = when {
                            predictiveState.isWarming -> accentInstant.copy(alpha = 0.65f)
                            predictiveState.queueReadyCount > 0 || predictiveState.instantReadyStationCount > 0 ->
                                ZuneGreen.copy(alpha = 0.4f)
                            else -> ZuneSurfaceHighlight
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (predictiveState.wifiBlockedOnCellular && !predictiveState.isWarming) {
                                    Icons.Default.Wifi
                                } else {
                                    Icons.Default.Bolt
                                },
                                contentDescription = stringResource(R.string.home_dj_deck_open_cache_cd),
                                tint = when {
                                    predictiveState.isWarming -> accentInstant
                                    predictiveState.wifiBlockedOnCellular -> ZuneAmber
                                    else -> ZuneGreen
                                },
                                modifier = Modifier
                                    .size(16.dp)
                                    .alpha(pulseAlpha)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = summaryLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneTextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (predictiveState.queueLyricsReadyCount > 0) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Default.Lyrics,
                                contentDescription = null,
                                tint = PlexGold,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = null,
                            tint = ZuneTextTertiary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            IconButton(
                onClick = onToggleWarmAll,
                modifier = Modifier.testTag("home_quick_warm_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(pillShape)
                        .background(
                            if (predictiveState.isWarming) accentInstant.copy(alpha = 0.22f)
                            else ZuneSurfaceVariant
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (predictiveState.isWarming) Icons.Default.Pause else Icons.Default.Bolt,
                        contentDescription = if (predictiveState.isWarming) {
                            stringResource(R.string.predictive_sheet_stop_warming)
                        } else {
                            stringResource(R.string.predictive_sheet_warm_all)
                        },
                        tint = if (predictiveState.isWarming) accentInstant else PlexGold,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            if (onOpenSonicAdventure != null) {
                IconButton(
                    onClick = onOpenSonicAdventure,
                    modifier = Modifier.testTag("home_open_sonic_adventure_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(pillShape)
                            .background(ZuneSurfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Explore,
                            contentDescription = stringResource(R.string.home_dj_deck_sonic_adventure_cd),
                            tint = accentPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // Row 2: One-Tap Smart Shuffle & Guest DJ Quick Strip
        val djModes = listOf(
            DjMode.DJ_STRETCH,
            DjMode.DJ_GEMINI,
            DjMode.DJ_FREEZE,
            DjMode.DJ_TWOFER,
            DjMode.DJ_GROUPIE,
            DjMode.DJ_CONTEMPO,
            DjMode.DJ_DOPPELGANGER
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("home_guest_dj_strip")
        ) {
            item(key = "home_smart_shuffle_chip") {
                CompactDeckChip(
                    label = stringResource(R.string.home_dj_deck_smart_shuffle),
                    icon = Icons.Default.Shuffle,
                    selected = false,
                    accentColor = PlexGold,
                    shape = pillShape,
                    onClick = onLaunchSmartShuffle,
                    testTag = "home_dj_smart_mix_chip"
                )
            }
            if (isGuestDjEnabled) {
                if (activeDjMode != DjMode.OFF) {
                    item(key = "home_dj_off_chip") {
                        CompactDeckChip(
                            label = stringResource(R.string.home_dj_deck_off),
                            icon = Icons.Default.Close,
                            selected = false,
                            accentColor = ZuneTextSecondary,
                            shape = pillShape,
                            onClick = { onSelectDjMode(DjMode.OFF) },
                            testTag = "home_dj_mode_off_chip"
                        )
                    }
                }
                items(djModes, key = { "home_dj_${it.id}" }) { mode ->
                    val selected = activeDjMode == mode
                    CompactDeckChip(
                        label = mode.displayTitle(skinMode).removePrefix("DJ "),
                        icon = Icons.Default.AutoAwesome,
                        selected = selected,
                        accentColor = accentPrimary,
                        shape = pillShape,
                        onClick = {
                            onSelectDjMode(if (selected) DjMode.OFF else mode)
                        },
                        testTag = "home_dj_mode_${mode.id}_chip"
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactDeckChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    accentColor: Color,
    shape: androidx.compose.ui.graphics.Shape,
    onClick: () -> Unit,
    testTag: String
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .zuneTilt(scaleDown = 0.94f, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = shape,
            color = if (selected) accentColor.copy(alpha = 0.24f) else ZuneSurfaceVariant,
            border = if (selected) BorderStroke(1.dp, accentColor) else null
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) accentColor else ZuneTextSecondary,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) ZuneWhite else ZuneTextSecondary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Power-user modal sheet for inspecting the live Queue Runway (audio buffer + synced lyrics
 * readiness), tuning predictive caching rules, and one-tap warming Home Radio Stations.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PredictiveCacheControlSheet(
    predictiveState: PredictiveCacheUiState,
    queueRunway: List<QueueRunwayItem>,
    radioMixes: List<QuickMix>,
    playbackSettings: PlaybackSettings,
    onDismiss: () -> Unit,
    onUpdateSettings: (PlaybackSettings) -> Unit,
    onWarmAllTopMixes: () -> Unit,
    onCancelWarming: () -> Unit,
    onWarmMix: (QuickMix) -> Unit,
    onPrefetchQueueLyrics: () -> Unit,
    onJumpToQueueIndex: (Int) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val skinMode = ZuneThemeColorController.activeSkinMode
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val accentPrimary = if (isDune) DuneSpiceOrange else ZunePink
    val accentInstant = if (isDune) DunePoisonBlue else ZuneCyan

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ZuneSurface,
        contentColor = ZuneTextPrimary,
        modifier = Modifier.testTag("predictive_cache_control_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .align(Alignment.CenterHorizontally)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.predictive_sheet_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-0.5).sp
                    )
                    if (predictiveState.statusLine.isNotBlank()) {
                        Text(
                            text = predictiveState.statusLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (predictiveState.isWarming) accentInstant else ZuneTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("predictive_sheet_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.predictive_sheet_close_cd),
                        tint = ZuneTextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Top Action Row: Warm Top Mixes / Pause + Warm Queue Lyrics
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (predictiveState.isWarming) accentInstant.copy(alpha = 0.2f) else accentPrimary,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .zuneTilt(
                            scaleDown = 0.96f,
                            onClick = {
                                if (predictiveState.isWarming) onCancelWarming() else onWarmAllTopMixes()
                            }
                        )
                        .testTag("predictive_sheet_warm_all_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = if (predictiveState.isWarming) Icons.Default.Pause else Icons.Default.Bolt,
                            contentDescription = null,
                            tint = if (predictiveState.isWarming) accentInstant else ZuneWhite,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (predictiveState.isWarming) {
                                stringResource(R.string.predictive_sheet_stop_warming)
                            } else {
                                stringResource(R.string.predictive_sheet_warm_all)
                            },
                            style = MaterialTheme.typography.labelLarge,
                            color = if (predictiveState.isWarming) accentInstant else ZuneWhite,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ZuneSurfaceVariant,
                    border = BorderStroke(1.dp, PlexGold.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .zuneTilt(scaleDown = 0.96f, onClick = onPrefetchQueueLyrics)
                        .testTag("predictive_sheet_warm_lyrics_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (predictiveState.isPrefetchingQueueLyrics) {
                            CircularProgressIndicator(
                                color = PlexGold,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(15.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Lyrics,
                                contentDescription = null,
                                tint = PlexGold,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.predictive_sheet_prefetch_lyrics),
                            style = MaterialTheme.typography.labelLarge,
                            color = PlexGold,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Policy Controls Card
                item(key = "predictive_policy_card") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ZuneSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CompactToggleRow(
                                title = stringResource(R.string.predictive_sheet_auto_warm_title),
                                checked = playbackSettings.predictiveRadioCacheEnabled,
                                accentColor = accentPrimary,
                                testTag = "predictive_toggle_auto_warm",
                                onCheckedChange = { enabled ->
                                    onUpdateSettings(playbackSettings.copy(predictiveRadioCacheEnabled = enabled))
                                }
                            )
                            HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.6f))
                            CompactToggleRow(
                                title = stringResource(R.string.predictive_sheet_wifi_only_title),
                                checked = playbackSettings.predictiveCacheWifiOnly,
                                accentColor = accentInstant,
                                testTag = "predictive_toggle_wifi_only",
                                onCheckedChange = { wifiOnly ->
                                    onUpdateSettings(playbackSettings.copy(predictiveCacheWifiOnly = wifiOnly))
                                }
                            )
                            HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.6f))
                            CompactToggleRow(
                                title = stringResource(R.string.predictive_sheet_lyrics_ahead_title),
                                checked = playbackSettings.predictiveLyricsPrefetchEnabled,
                                accentColor = PlexGold,
                                testTag = "predictive_toggle_lyrics_ahead",
                                onCheckedChange = { lyricsEnabled ->
                                    onUpdateSettings(playbackSettings.copy(predictiveLyricsPrefetchEnabled = lyricsEnabled))
                                }
                            )
                            HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.6f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.predictive_sheet_lookahead_label),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ZuneTextPrimary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(3, 6, 10).forEach { depth ->
                                        val isSelected = playbackSettings.predictiveQueueLookaheadTracks == depth
                                        Box(
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .widthIn(min = 48.dp)
                                                .clickable {
                                                    onUpdateSettings(
                                                        playbackSettings.copy(predictiveQueueLookaheadTracks = depth)
                                                    )
                                                }
                                                .testTag("predictive_lookahead_${depth}_chip"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (isSelected) accentPrimary else ZuneDarkBackground,
                                                border = if (!isSelected) BorderStroke(1.dp, ZuneSurfaceHighlight) else null
                                            ) {
                                                Text(
                                                    text = "$depth",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Queue Runway Section
                item(key = "queue_runway_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.predictive_sheet_queue_runway_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light
                        )
                        if (queueRunway.isNotEmpty()) {
                            Text(
                                text = "${predictiveState.queueReadyCount}/${predictiveState.queueLookaheadCount} READY",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneGreen,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                        }
                    }
                }

                if (queueRunway.isEmpty()) {
                    item(key = "queue_runway_empty") {
                        Text(
                            text = stringResource(R.string.predictive_sheet_queue_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                } else {
                    items(queueRunway, key = { "runway_${it.queueIndex}_${it.track.ratingKey.ifBlank { it.track.id }}" }) { item ->
                        QueueRunwayRow(
                            item = item,
                            accentPrimary = accentPrimary,
                            accentInstant = accentInstant,
                            onClick = { onJumpToQueueIndex(item.queueIndex) }
                        )
                    }
                }

                // Quick Station Warming Rows
                if (radioMixes.isNotEmpty()) {
                    item(key = "stations_readiness_header") {
                        Text(
                            text = stringResource(R.string.radio_stations_section_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                    items(radioMixes.take(6), key = { "sheet_mix_${it.id}" }) { mix ->
                        val readiness = predictiveState.readinessByMixId[mix.id]
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ZuneSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mix.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val meta = when {
                                        readiness == null -> "${mix.tracks.size} tracks"
                                        readiness.allLocal -> stringResource(R.string.radio_station_local_badge)
                                        readiness.isWarming -> stringResource(R.string.radio_station_warming_badge)
                                        else -> "${readiness.readyCount}/${readiness.totalCount} instant"
                                    }
                                    Text(
                                        text = meta,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            readiness?.isWarming == true -> accentInstant
                                            readiness?.leadTrackReady == true -> ZuneGreen
                                            else -> ZuneTextTertiary
                                        }
                                    )
                                }
                                IconButton(
                                    onClick = { onWarmMix(mix) },
                                    modifier = Modifier.testTag("predictive_sheet_warm_mix_${mix.id}")
                                ) {
                                    Icon(
                                        imageVector = if (readiness != null && readiness.readyCount >= readiness.totalCount && readiness.totalCount > 0) {
                                            Icons.Default.CheckCircle
                                        } else {
                                            Icons.Default.Bolt
                                        },
                                        contentDescription = stringResource(R.string.radio_station_warm_cd, mix.title),
                                        tint = if (readiness?.isWarming == true) accentInstant
                                        else if (readiness != null && readiness.readyCount >= readiness.totalCount && readiness.totalCount > 0) ZuneGreen
                                        else PlexGold,
                                        modifier = Modifier.size(20.dp)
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

@Composable
private fun CompactToggleRow(
    title: String,
    checked: Boolean,
    accentColor: Color,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = ZuneTextPrimary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ZuneWhite,
                checkedTrackColor = accentColor,
                uncheckedTrackColor = ZuneDarkBackground
            )
        )
    }
}

@Composable
private fun QueueRunwayRow(
    item: QueueRunwayItem,
    accentPrimary: Color,
    accentInstant: Color,
    onClick: () -> Unit
) {
    val badgeText: String
    val badgeColor: Color
    when {
        item.track.isLocalDevice -> {
            badgeText = stringResource(R.string.predictive_sheet_badge_local)
            badgeColor = accentInstant
        }
        item.bufferState == TrackBufferVisualState.ORIGINAL_OR_OFFLINE -> {
            badgeText = stringResource(R.string.predictive_sheet_badge_full)
            badgeColor = ZuneGreen
        }
        item.bufferState == TrackBufferVisualState.HIGH_READY ||
            item.bufferState == TrackBufferVisualState.SURVIVAL_READY -> {
            badgeText = stringResource(R.string.predictive_sheet_badge_prefix)
            badgeColor = PlexGold
        }
        item.bufferState == TrackBufferVisualState.BUFFERING -> {
            badgeText = stringResource(R.string.radio_station_warming_badge)
            badgeColor = accentInstant
        }
        else -> {
            badgeText = stringResource(R.string.predictive_sheet_badge_live)
            badgeColor = ZuneTextTertiary
        }
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (item.isCurrent) accentPrimary.copy(alpha = 0.16f) else ZuneSurfaceVariant,
        border = if (item.isCurrent) BorderStroke(1.dp, accentPrimary.copy(alpha = 0.5f)) else null,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .testTag("queue_runway_item_${item.queueIndex}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (item.isCurrent) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = accentPrimary,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZuneWhite,
                    fontWeight = if (item.isCurrent) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.track.artist,
                    style = MaterialTheme.typography.labelSmall,
                    color = ZuneTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.hasLyrics) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = PlexGold.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = stringResource(R.string.predictive_sheet_badge_lyrics),
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexGold,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = badgeColor.copy(alpha = 0.18f)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }
    }
}
