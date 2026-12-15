package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.remote.LrcParser
import com.example.data.remote.LyricsDisplayMode
import com.example.data.remote.LyricsScriptDetector
import com.example.data.remote.LyricsTranslationState
import com.example.data.remote.SyncedLyricLine
import com.example.model.ArtistBioState
import com.example.model.Track
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlin.math.abs
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * In-memory per-track lyric sync offset store (milliseconds) shared between
 * [ZuneSyncedLyricsViewer] and [ZuneLiveLyricTeleprompterCard] during a session.
 *
 * Convention:
 * `offsetMs = actualPlaybackPositionMs - targetLineTimestampMs`
 * `effectiveLyricPositionMs = (actualPlaybackPositionMs - offsetMs).coerceAtLeast(0L)`
 */
object LyricsSyncOffsetStore {
    private val offsetsByTrackKey = ConcurrentHashMap<String, Long>()

    fun getOffsetMs(trackKey: String): Long {
        if (trackKey.isBlank()) return 0L
        return offsetsByTrackKey[trackKey] ?: 0L
    }

    fun setOffsetMs(trackKey: String, offsetMs: Long) {
        if (trackKey.isBlank()) return
        if (offsetMs == 0L) {
            offsetsByTrackKey.remove(trackKey)
        } else {
            offsetsByTrackKey[trackKey] = offsetMs
        }
    }

    fun clearOffset(trackKey: String) {
        if (trackKey.isBlank()) return
        offsetsByTrackKey.remove(trackKey)
    }

    fun clearAll() {
        offsetsByTrackKey.clear()
    }
}

/**
 * Computes the timing deviation offset (in milliseconds) needed so that [actualPositionMs]
 * maps directly onto [targetLineTimestampMs].
 */
fun computeLyricSyncOffsetMs(
    actualPositionMs: Long,
    targetLineTimestampMs: Long
): Long {
    return actualPositionMs.coerceAtLeast(0L) - targetLineTimestampMs.coerceAtLeast(0L)
}

/**
 * Applies a manual lyric sync [offsetMs] to the raw audio playback clock [actualPositionMs]
 * to produce the effective lyric timeline position used for line highlighting and auto-scroll.
 */
fun applyLyricSyncOffsetMs(
    actualPositionMs: Long,
    offsetMs: Long
): Long {
    return (actualPositionMs - offsetMs).coerceAtLeast(0L)
}

/**
 * Converts a lyric line's original LRC timestamp into the corresponding audio seek position
 * while respecting an active manual [offsetMs].
 */
fun computeSeekPositionForSyncedLine(
    lineTimestampMs: Long,
    offsetMs: Long,
    durationMs: Long
): Long {
    val adjusted = (lineTimestampMs + offsetMs).coerceAtLeast(0L)
    return if (durationMs > 0L) adjusted.coerceAtMost(durationMs) else adjusted
}

/**
 * Formats a lyric sync offset in milliseconds into a compact human-readable label (e.g. "+1.5s", "-0.8s").
 */
fun formatLyricSyncOffsetLabel(offsetMs: Long): String {
    if (offsetMs == 0L) return "0.0s"
    val sign = if (offsetMs > 0L) "+" else "-"
    val seconds = abs(offsetMs) / 1000.0
    return "$sign${String.format(Locale.US, "%.1f", seconds)}s"
}

private enum class LyricsBioSubTab {
    LYRICS,
    BIO
}

/**
 * High-frame-rate interpolated playback clock for real-time lyric synchronization.
 * Advances smoothly at display refresh rate when `isPlaying && !isBuffering` and snaps cleanly
 * on seeks or track changes, returning quantized 80ms buckets to avoid unnecessary recomposition.
 */
@Composable
fun rememberSyncedLyricsClockBucket(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean
): Long {
    var interpolatedMs by remember { mutableLongStateOf(positionMs.coerceAtLeast(0L)) }
    val latestPositionMs by rememberUpdatedState(positionMs)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestIsBuffering by rememberUpdatedState(isBuffering)

    LaunchedEffect(positionMs) {
        if (!latestIsPlaying || latestIsBuffering || abs(positionMs - interpolatedMs) > 650L) {
            interpolatedMs = positionMs.coerceAtLeast(0L)
        }
    }

    LaunchedEffect(isPlaying, isBuffering) {
        if (!isPlaying || isBuffering) {
            interpolatedMs = latestPositionMs.coerceAtLeast(0L)
            return@LaunchedEffect
        }
        var anchorPositionMs = latestPositionMs.coerceAtLeast(0L)
        var lastObservedExternalPositionMs = latestPositionMs
        var anchorRealtimeMs = 0L

        while (latestIsPlaying && !latestIsBuffering) {
            val nowRealtimeMs = android.os.SystemClock.elapsedRealtime()
            if (anchorRealtimeMs == 0L || latestPositionMs != lastObservedExternalPositionMs) {
                val external = latestPositionMs.coerceAtLeast(0L)
                anchorPositionMs = if (
                    anchorRealtimeMs != 0L &&
                    external > interpolatedMs - 300L &&
                    external < interpolatedMs
                ) {
                    interpolatedMs
                } else {
                    external
                }
                lastObservedExternalPositionMs = latestPositionMs
                anchorRealtimeMs = nowRealtimeMs
            }
            val elapsedMs = (nowRealtimeMs - anchorRealtimeMs).coerceIn(0L, 1200L)
            val maxDur = latestDurationMs.coerceAtLeast(1L)
            interpolatedMs = (anchorPositionMs + elapsedMs).coerceIn(0L, maxDur)
            kotlinx.coroutines.delay(160L)
        }
    }

    val bucket by remember {
        derivedStateOf { interpolatedMs / 80L }
    }
    return bucket
}

/**
 * Real-time synchronized lyrics viewer for the Zune HD 'Now Playing' screen.
 * Features:
 * - Instant 0ms cached display or parallel-raced LRCLIB / Plex Server LRC synchronization
 * - Auto-centering `LazyColumn` that tracks the active lyric line smoothly during playback
 * - Hardware-accelerated `Modifier.graphicsLayer` scale/opacity transitions and live line progress fill
 * - Tap-to-seek on any lyric line with timestamp indicators
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZuneSyncedLyricsViewer(
    track: Track,
    syncedLines: List<SyncedLyricLine>,
    plainLyrics: String,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isLoadingLyrics: Boolean,
    lyricsSource: String,
    audioSignalPathLabel: String,
    isBitPerfectActive: Boolean,
    onSeekTo: (Long) -> Unit,
    onRefreshLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    translationState: LyricsTranslationState = LyricsTranslationState(),
    onTranslateLyrics: () -> Unit = {},
    onSelectTranslationMode: (LyricsDisplayMode) -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onDismissTranslationNotice: () -> Unit = {},
    artistBioState: ArtistBioState = ArtistBioState(),
    artistBackdropUrl: String? = null,
    onRefreshArtistBio: () -> Unit = {},
    lyricSyncOffsetMs: Long = 0L,
    onUpdateLyricSyncOffset: (Long) -> Unit = {}
) {
    var activeSubTab by remember { mutableStateOf(LyricsBioSubTab.LYRICS) }
    var isResyncMode by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val scriptAnalysis = remember(syncedLines, plainLyrics) {
        LyricsScriptDetector.analyzeLines(syncedLines, plainLyrics)
    }
    val trackKey = remember(track.id, track.ratingKey) {
        track.ratingKey.ifBlank { track.id }
    }
    LaunchedEffect(trackKey) {
        isResyncMode = false
    }
    val activeTranslationForTrack = remember(translationState, trackKey) {
        if (translationState.trackKey.isBlank() || translationState.trackKey == trackKey) {
            translationState
        } else {
            LyricsTranslationState(trackKey = trackKey)
        }
    }
    val showTranslationControl = scriptAnalysis.hasNonEnglishScript || activeTranslationForTrack.hasTranslation
    val clockBucket = rememberSyncedLyricsClockBucket(
        positionMs = positionMs,
        durationMs = durationMs,
        isPlaying = isPlaying,
        isBuffering = isBuffering
    )

    val effectiveSyncedLines = remember(
        syncedLines,
        activeTranslationForTrack.displayMode,
        activeTranslationForTrack.englishSyncedLines
    ) {
        if (activeTranslationForTrack.displayMode == LyricsDisplayMode.ENGLISH_TRANSLATION &&
            activeTranslationForTrack.englishSyncedLines.isNotEmpty() &&
            syncedLines.isEmpty()
        ) {
            activeTranslationForTrack.englishSyncedLines
        } else {
            syncedLines
        }
    }

    val effectiveLyricPositionMs by remember(clockBucket, lyricSyncOffsetMs) {
        derivedStateOf {
            applyLyricSyncOffsetMs(
                actualPositionMs = clockBucket * 80L,
                offsetMs = lyricSyncOffsetMs
            )
        }
    }

    val activeSyncedIndex by remember(effectiveSyncedLines, effectiveLyricPositionMs) {
        derivedStateOf {
            if (effectiveSyncedLines.isEmpty()) -1
            else LrcParser.findActiveLineIndex(effectiveSyncedLines, effectiveLyricPositionMs)
        }
    }

    val activeLineProgress by remember(effectiveSyncedLines, activeSyncedIndex, effectiveLyricPositionMs, durationMs) {
        derivedStateOf {
            if (effectiveSyncedLines.isEmpty() || activeSyncedIndex < 0) 0f
            else {
                val raw = LrcParser.computeLineProgress(
                    lines = effectiveSyncedLines,
                    activeIndex = activeSyncedIndex,
                    positionMs = effectiveLyricPositionMs,
                    trackDurationMs = durationMs
                )
                // Quantize to 25 steps so only the active item's draw layer updates smoothly
                ((raw * 25f).toInt() / 25f).coerceIn(0f, 1f)
            }
        }
    }

    val listState = rememberLazyListState()

    // Smoothly auto-scroll the LazyColumn to keep the active lyric line comfortably in view,
    // pausing automatically while manual resync mode is engaged.
    LaunchedEffect(activeSyncedIndex, effectiveSyncedLines.size, isResyncMode, lyricSyncOffsetMs) {
        if (!isResyncMode && effectiveSyncedLines.isNotEmpty() && activeSyncedIndex >= 0 && !listState.isScrollInProgress) {
            val viewportHeightPx = listState.layoutInfo.viewportSize.height
            val targetIdx = if (viewportHeightPx in 1..260) {
                activeSyncedIndex
            } else {
                (activeSyncedIndex - 1).coerceAtLeast(0)
            }
            runCatching {
                listState.animateScrollToItem(index = targetIdx, scrollOffset = 0)
            }
        }
    }

    Surface(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp)),
        color = ZuneSurfaceVariant.copy(alpha = 0.88f),
        border = BorderStroke(
            1.dp,
            Color.White.copy(alpha = 0.15f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Sleek single-line Audio Stream Telemetry bar (maximizes vertical lyrics reading room)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (isBitPerfectActive) ZuneCyan else PlexGold)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = audioSignalPathLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isBitPerfectActive) ZuneCyan else ZuneTextSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("now_playing_signal_path_badge")
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                ZuneAudioBadge(bitrate = track.bitrate)
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Sub-Tab Switcher: LYRICS | ARTIST BIO
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.28f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val lyricsSelected = activeSubTab == LyricsBioSubTab.LYRICS
                val bioSelected = activeSubTab == LyricsBioSubTab.BIO

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (lyricsSelected) {
                                Brush.horizontalGradient(
                                    listOf(ZunePink.copy(alpha = 0.34f), ZuneOrange.copy(alpha = 0.28f))
                                )
                            } else {
                                Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = if (lyricsSelected) ZunePink.copy(alpha = 0.55f) else Color.Transparent,
                            shape = RoundedCornerShape(9.dp)
                        )
                        .clickable { activeSubTab = LyricsBioSubTab.LYRICS }
                        .testTag("lyrics_bio_subtab_lyrics")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = if (lyricsSelected) ZunePinkGlow else ZuneTextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.lyrics_bio_subtab_lyrics),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (lyricsSelected) ZuneWhite else ZuneTextSecondary,
                            fontWeight = if (lyricsSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            letterSpacing = 1.sp,
                            fontSize = 10.sp
                        )
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (bioSelected) {
                                Brush.horizontalGradient(
                                    listOf(ZuneCyan.copy(alpha = 0.30f), PlexGold.copy(alpha = 0.24f))
                                )
                            } else {
                                Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = if (bioSelected) ZuneCyan.copy(alpha = 0.55f) else Color.Transparent,
                            shape = RoundedCornerShape(9.dp)
                        )
                        .clickable { activeSubTab = LyricsBioSubTab.BIO }
                        .testTag("lyrics_bio_subtab_bio")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = if (bioSelected) ZuneCyan else ZuneTextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.lyrics_bio_subtab_bio),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (bioSelected) ZuneWhite else ZuneTextSecondary,
                            fontWeight = if (bioSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            letterSpacing = 1.sp,
                            fontSize = 10.sp
                        )
                        if (artistBioState.hasBio && !bioSelected) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(ZuneCyan)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            AnimatedContent(
                targetState = activeSubTab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                label = "lyrics_bio_subtab_content"
            ) { subTab ->
                if (subTab == LyricsBioSubTab.BIO) {
                    ArtistBioSubTabContent(
                        track = track,
                        artistBioState = artistBioState,
                        artistBackdropUrl = artistBackdropUrl,
                        audioSignalPathLabel = audioSignalPathLabel,
                        onRefreshArtistBio = onRefreshArtistBio
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
            // Tier 1: Dedicated single-line Sync Status + Source bar (never squashed vertically)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = if (syncedLines.isNotEmpty()) ZuneGreen else ZunePink,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (syncedLines.isNotEmpty()) "REAL-TIME SYNCED LYRICS" else "LYRICS & NOTES",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (syncedLines.isNotEmpty()) ZuneGreen else ZunePink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 1.1.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (lyricsSource.isNotBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = lyricsSource.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextSecondary,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("lyrics_source_badge")
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Tier 2: Balanced horizontal Lyrics action toolbar (clean pills, zero crowding)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showTranslationControl && !activeTranslationForTrack.hasTranslation) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = ZuneCyan.copy(alpha = 0.14f),
                        border = BorderStroke(
                            0.8.dp,
                            ZuneCyan.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier
                            .heightIn(min = 30.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable(enabled = !activeTranslationForTrack.isTranslating) {
                                onTranslateLyrics()
                            }
                            .testTag("translate_lyrics_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (activeTranslationForTrack.isTranslating) {
                                CircularProgressIndicator(
                                    color = ZuneCyan,
                                    strokeWidth = 1.8.dp,
                                    modifier = Modifier.size(12.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Translate,
                                    contentDescription = "Search English Font Lyrics",
                                    tint = ZuneCyan,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (activeTranslationForTrack.isTranslating) "SEARCHING..." else "EN FONT",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneWhite,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                if (effectiveSyncedLines.isNotEmpty()) {
                    val resyncLabel = when {
                        isResyncMode -> "PAUSED"
                        lyricSyncOffsetMs != 0L -> formatLyricSyncOffsetLabel(lyricSyncOffsetMs)
                        else -> "RESYNC"
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = when {
                            isResyncMode -> ZuneOrange.copy(alpha = 0.24f)
                            lyricSyncOffsetMs != 0L -> ZuneCyan.copy(alpha = 0.18f)
                            else -> Color.White.copy(alpha = 0.09f)
                        },
                        border = BorderStroke(
                            0.8.dp,
                            when {
                                isResyncMode -> ZuneOrange
                                lyricSyncOffsetMs != 0L -> ZuneCyan.copy(alpha = 0.65f)
                                else -> Color.White.copy(alpha = 0.22f)
                            }
                        ),
                        modifier = Modifier
                            .heightIn(min = 30.dp)
                            .clip(RoundedCornerShape(50))
                            .clickable { isResyncMode = !isResyncMode }
                            .testTag("lyrics_resync_toggle_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isResyncMode) Icons.Default.Pause else Icons.Default.Timer,
                                contentDescription = stringResource(
                                    if (isResyncMode) R.string.lyrics_resync_resume_cd
                                    else R.string.lyrics_resync_pause_cd
                                ),
                                tint = when {
                                    isResyncMode -> ZuneOrange
                                    lyricSyncOffsetMs != 0L -> ZuneCyan
                                    else -> ZuneWhite
                                },
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = resyncLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = when {
                                    isResyncMode -> ZuneOrange
                                    lyricSyncOffsetMs != 0L -> ZuneCyan
                                    else -> ZuneWhite
                                },
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.6.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = Color.White.copy(alpha = 0.10f),
                    border = BorderStroke(
                        0.8.dp,
                        ZunePink.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier
                        .heightIn(min = 30.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = !isLoadingLyrics) {
                            onRefreshLyrics()
                        }
                        .testTag("refresh_lyrics_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Search Online Lyrics",
                            tint = ZunePinkGlow,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (isLoadingLyrics) "RACING..." else "FAST SYNC",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneWhite,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            if (effectiveSyncedLines.isNotEmpty() && (isResyncMode || lyricSyncOffsetMs != 0L)) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isResyncMode) ZuneOrange.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.34f),
                    border = BorderStroke(
                        0.8.dp,
                        if (isResyncMode) ZuneOrange.copy(alpha = 0.65f) else ZuneCyan.copy(alpha = 0.42f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lyrics_resync_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isResyncMode) {
                                stringResource(R.string.lyrics_resync_banner_instruction)
                            } else {
                                "Sync adjusted (${formatLyricSyncOffsetLabel(lyricSyncOffsetMs)})"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isResyncMode) ZuneWhite else ZuneCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (lyricSyncOffsetMs != 0L) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.12f),
                                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.25f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        onUpdateLyricSyncOffset(0L)
                                        isResyncMode = false
                                    }
                                    .testTag("lyrics_resync_reset_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.lyrics_resync_reset),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneWhite,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.8.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (activeTranslationForTrack.hasTranslation) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lyrics_translation_mode_bar"),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val langLabel = activeTranslationForTrack.detectedScript
                        .ifBlank { scriptAnalysis.detectedScriptLabel }
                        .ifBlank { "NON-EN" }
                        .uppercase()
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color.Black.copy(alpha = 0.35f),
                        border = BorderStroke(0.8.dp, ZuneCyan.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Translate,
                                contentDescription = null,
                                tint = ZuneCyan,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "$langLabel → EN FONT",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneCyan,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                    }

                    LyricsDisplayMode.entries.forEach { mode ->
                        val selected = activeTranslationForTrack.displayMode == mode
                        val modeTag = when (mode) {
                            LyricsDisplayMode.ORIGINAL -> "lyrics_mode_original"
                            LyricsDisplayMode.BILINGUAL -> "lyrics_mode_bilingual"
                            LyricsDisplayMode.ENGLISH_TRANSLATION -> "lyrics_mode_english"
                        }
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (selected) ZuneCyan.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(
                                0.8.dp,
                                if (selected) ZuneCyan else Color.White.copy(alpha = 0.16f)
                            ),
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onSelectTranslationMode(mode) }
                                .testTag(modeTag)
                        ) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) ZuneWhite else ZuneTextSecondary,
                                fontSize = 9.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                letterSpacing = 0.6.sp,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            val noticeText = activeTranslationForTrack.errorMessage
            if (!noticeText.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Black.copy(alpha = 0.48f),
                    border = BorderStroke(0.8.dp, ZuneOrange.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lyrics_translation_notice")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = noticeText,
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextPrimary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (activeTranslationForTrack.needsAiProviderConfig) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = ZunePink.copy(alpha = 0.22f),
                                border = BorderStroke(0.8.dp, ZunePink),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onOpenAiSettings() }
                                    .testTag("lyrics_open_ai_settings_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = "Open AI Provider Settings",
                                        tint = ZuneWhite,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "AI SETTINGS",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneWhite,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = onDismissTranslationNotice,
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("lyrics_dismiss_translation_notice")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss notice",
                                tint = ZuneTextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (isLoadingLyrics && syncedLines.isEmpty() && plainLyrics.isBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = ZunePink,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Racing LRCLIB & Plex server in parallel...",
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary
                    )
                }
            }

            // Main Lyrics Viewport with smooth hardware top/bottom fade edges (prevents harsh mid-line clipping)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        val fadeHeight = 20.dp.toPx().coerceAtMost(size.height * 0.22f)
                        if (fadeHeight > 1f) {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black),
                                    startY = 0f,
                                    endY = fadeHeight
                                ),
                                topLeft = Offset.Zero,
                                size = Size(size.width, fadeHeight),
                                blendMode = BlendMode.DstIn
                            )
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(Color.Black, Color.Transparent),
                                    startY = size.height - fadeHeight,
                                    endY = size.height
                                ),
                                topLeft = Offset(0f, size.height - fadeHeight),
                                size = Size(size.width, fadeHeight),
                                blendMode = BlendMode.DstIn
                            )
                        }
                    }
            ) {
                when {
                    effectiveSyncedLines.isNotEmpty() -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("synced_lyrics_container")
                        ) {
                            itemsIndexed(
                                items = effectiveSyncedLines,
                                key = { idx, line -> "${idx}_${line.timestampMs}" }
                            ) { idx, line ->
                                val isCurrentLine = idx == activeSyncedIndex
                                val isPastLine = idx < activeSyncedIndex
                                val lineFillProgress = if (isCurrentLine) activeLineProgress else 0f

                                SyncedLyricLineRow(
                                    line = line,
                                    translatedText = activeTranslationForTrack.translatedLines.getOrNull(idx),
                                    displayMode = activeTranslationForTrack.displayMode,
                                    isCurrentLine = isCurrentLine,
                                    isPastLine = isPastLine,
                                    lineFillProgress = lineFillProgress,
                                    isResyncMode = isResyncMode,
                                    onSeekTo = { timestamp ->
                                        onSeekTo(
                                            computeSeekPositionForSyncedLine(
                                                lineTimestampMs = timestamp,
                                                offsetMs = lyricSyncOffsetMs,
                                                durationMs = durationMs
                                            )
                                        )
                                    },
                                    onDoubleTapResync = { tappedLine ->
                                        val liveActualMs = (clockBucket * 80L).coerceAtLeast(0L)
                                        val newOffset = computeLyricSyncOffsetMs(
                                            actualPositionMs = liveActualMs,
                                            targetLineTimestampMs = tappedLine.timestampMs
                                        )
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onUpdateLyricSyncOffset(newOffset)
                                        isResyncMode = false
                                    }
                                )
                            }
                        }
                    }

                    plainLyrics.isNotBlank() -> {
                        val plainOriginalLines = remember(plainLyrics) { plainLyrics.lines() }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            when {
                                activeTranslationForTrack.hasTranslation &&
                                    activeTranslationForTrack.displayMode == LyricsDisplayMode.ENGLISH_TRANSLATION -> {
                                    Text(
                                        text = activeTranslationForTrack.translatedPlainText.ifBlank { plainLyrics },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = ZuneTextPrimary,
                                        textAlign = TextAlign.Center,
                                        lineHeight = 26.sp,
                                        modifier = Modifier.testTag("translated_plain_lyrics_text")
                                    )
                                }
                                activeTranslationForTrack.hasTranslation &&
                                    activeTranslationForTrack.displayMode == LyricsDisplayMode.BILINGUAL -> {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("bilingual_plain_lyrics_container"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        plainOriginalLines.forEachIndexed { idx, originalLine ->
                                            if (originalLine.isBlank()) {
                                                Spacer(modifier = Modifier.height(6.dp))
                                            } else {
                                                val translatedLine = activeTranslationForTrack.translatedLines.getOrNull(idx).orEmpty()
                                                Column(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalAlignment = Alignment.CenterHorizontally
                                                ) {
                                                    Text(
                                                        text = originalLine,
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = ZuneTextPrimary,
                                                        textAlign = TextAlign.Center,
                                                        lineHeight = 22.sp
                                                    )
                                                    if (translatedLine.isNotBlank() && translatedLine != originalLine) {
                                                        Text(
                                                            text = translatedLine,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            color = ZuneCyan.copy(alpha = 0.92f),
                                                            textAlign = TextAlign.Center,
                                                            lineHeight = 19.sp
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                else -> {
                                    Text(
                                        text = plainLyrics,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = ZuneTextPrimary,
                                        textAlign = TextAlign.Center,
                                        lineHeight = 26.sp,
                                        modifier = Modifier.testTag("plain_lyrics_text")
                                    )
                                }
                            }
                        }
                    }

                    !isLoadingLyrics -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No local or server lyrics found for this track.\nTap 'FAST SYNC' above to race LRCLIB & Lyrics.ovh.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ZuneTextSecondary,
                                textAlign = TextAlign.Center,
                                lineHeight = 22.sp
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistBioSubTabContent(
    track: Track,
    artistBioState: ArtistBioState,
    artistBackdropUrl: String?,
    audioSignalPathLabel: String,
    onRefreshArtistBio: () -> Unit
) {
    val isMatchingArtist = artistBioState.artistName.equals(track.artist.trim(), ignoreCase = true) ||
        artistBioState.artistName.isBlank()
    val effectiveBio = if (isMatchingArtist) artistBioState else ArtistBioState(artistName = track.artist, isLoading = true)
    val effectiveArtistArt = artistBackdropUrl?.takeIf { it.isNotBlank() }
        ?: track.artistThumbUrl.ifBlank { track.thumbUrl }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("artist_bio_content_container"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Artist identity header + refresh action
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(ZuneDarkBackground)
                        .border(1.dp, ZuneCyan.copy(alpha = 0.45f), CircleShape)
                ) {
                    ZuneArtworkImage(
                        primaryUrl = effectiveArtistArt,
                        contentDescription = track.artist,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        artworkType = ZuneArtworkType.ARTIST,
                        ratingKey = track.ratingKey.ifBlank { track.id },
                        title = track.artist,
                        artistName = track.artist
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.linearGradient(listOf(ZunePink, ZuneCyan))),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = track.artist.take(1).uppercase(),
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.artist.ifBlank { "Unknown Artist" },
                        style = MaterialTheme.typography.titleMedium,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("artist_bio_name_text")
                    )
                    val subtitleMeta = buildList {
                        if (effectiveBio.tagline.isNotBlank()) add(effectiveBio.tagline)
                        if (effectiveBio.country.isNotBlank()) add(effectiveBio.country)
                    }.joinToString(" • ")
                    if (subtitleMeta.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitleMeta,
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneCyan.copy(alpha = 0.90f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (effectiveBio.source.isNotBlank() && effectiveBio.hasBio) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "SOURCE: ${effectiveBio.source.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary,
                            fontSize = 9.sp,
                            letterSpacing = 0.9.sp
                        )
                    }
                }
            }

            IconButton(
                onClick = onRefreshArtistBio,
                modifier = Modifier
                    .size(40.dp)
                    .testTag("artist_bio_refresh_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = stringResource(R.string.artist_bio_refresh_cd),
                    tint = ZuneCyan,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Genre / Style tags if present
        if (effectiveBio.genres.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                effectiveBio.genres.forEach { genre ->
                    Surface(
                        color = ZuneSurfaceHighlight.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.12f))
                    ) {
                        Text(
                            text = genre.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexGold,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // Biography Body / Loading / Empty State
        when {
            effectiveBio.isLoading -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        color = ZuneCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = stringResource(R.string.artist_bio_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary
                    )
                }
            }

            effectiveBio.hasBio -> {
                Text(
                    text = effectiveBio.bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZuneTextPrimary.copy(alpha = 0.92f),
                    lineHeight = 23.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("artist_bio_body_text")
                )
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.artist_bio_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ZuneTextSecondary,
                        textAlign = TextAlign.Center
                    )
                    Surface(
                        color = ZuneCyan.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, ZuneCyan.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onRefreshArtistBio)
                            .testTag("artist_bio_retry_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = ZuneCyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = stringResource(R.string.artist_bio_retry_button),
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // Compact Album & Track Liner Notes card
        Surface(
            color = Color.Black.copy(alpha = 0.24f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.10f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "NOW PLAYING LINER NOTES",
                    style = MaterialTheme.typography.labelSmall,
                    color = PlexGold,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp
                )
                val albumLine = buildString {
                    append(track.album.ifBlank { "Single" })
                    if (track.year > 0) append(" • ${track.year}")
                }
                Text(
                    text = albumLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneWhite,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOfNotNull(
                        track.format.takeIf { it.isNotBlank() }?.uppercase(),
                        track.bitrate.takeIf { it.isNotBlank() },
                        audioSignalPathLabel.takeIf { it.isNotBlank() }
                    ).joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = ZuneTextSecondary,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SyncedLyricLineRow(
    line: SyncedLyricLine,
    translatedText: String? = null,
    displayMode: LyricsDisplayMode = LyricsDisplayMode.ORIGINAL,
    isCurrentLine: Boolean,
    isPastLine: Boolean,
    lineFillProgress: Float,
    isResyncMode: Boolean = false,
    onSeekTo: (Long) -> Unit,
    onDoubleTapResync: (SyncedLyricLine) -> Unit = {}
) {
    val scale by animateFloatAsState(
        targetValue = if (isCurrentLine) 1.0f else 0.96f,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "lyric_line_scale"
    )
    val targetAlpha = when {
        isResyncMode -> 0.96f
        isCurrentLine -> 1.0f
        isPastLine -> 0.45f
        else -> 0.80f
    }

    val timestampLabel = remember(line.timestampMs) {
        formatTime(line.timestampMs)
    }

    val cleanTranslated = translatedText?.trim().orEmpty()
    val primaryLineText = when {
        displayMode == LyricsDisplayMode.ENGLISH_TRANSLATION && cleanTranslated.isNotBlank() -> cleanTranslated
        else -> line.text
    }
    val secondaryEnglishText = if (
        displayMode == LyricsDisplayMode.BILINGUAL &&
        cleanTranslated.isNotBlank() &&
        !cleanTranslated.equals(line.text.trim(), ignoreCase = true)
    ) {
        cleanTranslated
    } else {
        null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                scaleX = scale
                scaleY = scale
                alpha = targetAlpha
            }
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (isResyncMode) {
                    Modifier.border(
                        width = 0.7.dp,
                        color = ZuneOrange.copy(alpha = 0.30f),
                        shape = RoundedCornerShape(12.dp)
                    )
                } else {
                    Modifier
                }
            )
            .drawBehind {
                if (isCurrentLine) {
                    // Subtle glass highlight background
                    drawRoundRect(
                        color = ZunePink.copy(alpha = 0.16f),
                        cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                    )
                    // Real-time karaoke progress fill sweeping across the active line
                    val fillWidth = (size.width * lineFillProgress.coerceIn(0.04f, 1f))
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                ZunePinkGlow.copy(alpha = 0.30f),
                                ZuneOrange.copy(alpha = 0.22f)
                            )
                        ),
                        size = Size(fillWidth, size.height),
                        cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                    )
                    // Left accent indicator bar
                    drawRoundRect(
                        color = ZunePinkGlow,
                        topLeft = Offset(0f, size.height * 0.18f),
                        size = Size(3.5.dp.toPx(), size.height * 0.64f),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
            }
            .combinedClickable(
                onClick = {
                    if (!isResyncMode) {
                        onSeekTo(line.timestampMs)
                    }
                },
                onDoubleClick = {
                    if (isResyncMode) {
                        onDoubleTapResync(line)
                    }
                }
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primaryLineText,
                style = if (isCurrentLine) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyLarge
                },
                color = if (isCurrentLine) ZuneWhite else ZuneTextPrimary,
                fontWeight = if (isCurrentLine) FontWeight.Bold else FontWeight.Medium,
                textAlign = TextAlign.Start,
                lineHeight = 23.sp
            )
            if (secondaryEnglishText != null) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = secondaryEnglishText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isCurrentLine) ZuneCyan else ZuneCyan.copy(alpha = 0.82f),
                    fontWeight = if (isCurrentLine) FontWeight.SemiBold else FontWeight.Normal,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = timestampLabel,
            style = MaterialTheme.typography.labelSmall,
            color = if (isCurrentLine) ZunePinkGlow else ZuneTextSecondary.copy(alpha = 0.65f),
            fontSize = 10.sp,
            fontWeight = if (isCurrentLine) FontWeight.Bold else FontWeight.Normal
        )
    }
}

/**
 * Floating real-time synced lyric teleprompter pill displayed on the Backdrop presentation mode.
 * Updates smoothly with the audio playback clock and opens the full Synced Lyrics Viewer when tapped.
 */
@Composable
fun ZuneLiveLyricTeleprompterCard(
    syncedLines: List<SyncedLyricLine>,
    staticExcerpt: String,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isBuffering: Boolean,
    onOpenLyricsMode: () -> Unit,
    modifier: Modifier = Modifier,
    translationState: LyricsTranslationState = LyricsTranslationState(),
    lyricSyncOffsetMs: Long = 0L
) {
    val clockBucket = rememberSyncedLyricsClockBucket(
        positionMs = positionMs,
        durationMs = durationMs,
        isPlaying = isPlaying,
        isBuffering = isBuffering
    )

    val effectiveLyricPositionMs by remember(clockBucket, lyricSyncOffsetMs) {
        derivedStateOf {
            applyLyricSyncOffsetMs(
                actualPositionMs = clockBucket * 80L,
                offsetMs = lyricSyncOffsetMs
            )
        }
    }

    val activeIndex by remember(syncedLines, effectiveLyricPositionMs) {
        derivedStateOf {
            if (syncedLines.isEmpty()) -1
            else LrcParser.findActiveLineIndex(syncedLines, effectiveLyricPositionMs)
        }
    }

    val lineProgress by remember(syncedLines, activeIndex, effectiveLyricPositionMs, durationMs) {
        derivedStateOf {
            if (syncedLines.isEmpty() || activeIndex < 0) 0f
            else {
                val raw = LrcParser.computeLineProgress(
                    lines = syncedLines,
                    activeIndex = activeIndex,
                    positionMs = effectiveLyricPositionMs,
                    trackDurationMs = durationMs
                )
                ((raw * 20f).toInt() / 20f).coerceIn(0f, 1f)
            }
        }
    }

    if (syncedLines.isEmpty() && staticExcerpt.isBlank()) return

    Box(
        modifier = modifier
            .padding(horizontal = 4.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.46f))
            .drawBehind {
                if (syncedLines.isNotEmpty() && activeIndex >= 0) {
                    val barHeight = 2.5.dp.toPx()
                    drawRect(
                        brush = Brush.horizontalGradient(listOf(ZunePinkGlow, ZuneOrange)),
                        topLeft = Offset(0f, size.height - barHeight),
                        size = Size(size.width * lineProgress.coerceIn(0.05f, 1f), barHeight)
                    )
                }
            }
            .clickable { onOpenLyricsMode() }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        if (syncedLines.isNotEmpty()) {
            val currentIdx = activeIndex.coerceAtLeast(0)
            val originalCurrentLine = syncedLines.getOrNull(currentIdx)?.text.orEmpty()
            val translatedCurrentLine = if (
                translationState.hasTranslation &&
                translationState.displayMode != LyricsDisplayMode.ORIGINAL
            ) {
                translationState.translatedLines.getOrNull(currentIdx).orEmpty()
            } else {
                ""
            }
            val currentLine = if (
                translationState.displayMode == LyricsDisplayMode.ENGLISH_TRANSLATION &&
                translatedCurrentLine.isNotBlank()
            ) {
                translatedCurrentLine
            } else {
                originalCurrentLine
            }
            val nextLine = if (
                translationState.displayMode == LyricsDisplayMode.BILINGUAL &&
                translatedCurrentLine.isNotBlank() &&
                !translatedCurrentLine.equals(originalCurrentLine, ignoreCase = true)
            ) {
                translatedCurrentLine
            } else {
                syncedLines.getOrNull(currentIdx + 1)?.text.orEmpty()
            }

            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(ZuneGreen)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "LIVE SYNCED LYRICS • TAP TO EXPAND",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneGreen,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = currentLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 19.sp
                )
                if (nextLine.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = nextLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (
                            translationState.displayMode == LyricsDisplayMode.BILINGUAL &&
                            translatedCurrentLine.isNotBlank()
                        ) {
                            ZuneCyan.copy(alpha = 0.90f)
                        } else {
                            ZuneTextSecondary.copy(alpha = 0.82f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp
                    )
                }
            }
        } else {
            Text(
                text = "“$staticExcerpt”",
                style = MaterialTheme.typography.bodyMedium,
                color = ZuneWhite.copy(alpha = 0.88f),
                fontStyle = FontStyle.Italic,
                lineHeight = 20.sp
            )
        }
    }
}
