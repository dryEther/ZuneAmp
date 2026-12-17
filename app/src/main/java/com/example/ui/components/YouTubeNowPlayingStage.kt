package com.example.ui.components

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.R
import com.example.data.remote.YouTubeVideoResult
import com.example.data.remote.YouTubeVideoSearchClient
import com.example.data.remote.YouTubeVideoSearchState
import com.example.model.Track
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import java.util.Locale

private val ALLOWED_YOUTUBE_HOSTS = setOf(
    "youtube.com",
    "www.youtube.com",
    "m.youtube.com",
    "youtube-nocookie.com",
    "www.youtube-nocookie.com",
    "youtu.be",
    "consent.youtube.com",
    "com.aistudio.zuneamp.pxmp"
)

private const val MAX_AUTO_FAILOVER_ATTEMPTS = 5
private const val RENDERER_ERROR_KILLED = -1
private const val RENDERER_ERROR_CRASHED = -2

/**
 * Fallback [WebViewClient] installed during WebView teardown and renderer-gone cleanup so that
 * Chromium's AwBrowserTerminator never receives `false` from the default [WebViewClient] and
 * terminates the host application process if the renderer dies mid-teardown.
 */
internal object SafeTerminatedWebViewClient : WebViewClient() {
    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?
    ): Boolean {
        if (view != null) {
            runCatching {
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
        }
        return true
    }
}

/**
 * Live playback synchronization snapshot reported by the embedded YouTube IFrame player
 * so the Now Playing progress bar and transport controls stay tightly synced with the video.
 */
@Immutable
data class YouTubePlaybackSyncState(
    val videoId: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isReady: Boolean = false,
    val hasReportedTime: Boolean = false
)

/**
 * Full-bleed, center-cropped YouTube video canvas rendered behind the entire Now Playing screen
 * when Immersive Video Background mode is enabled. In portrait orientation, the 16:9 video is
 * cleanly center-cropped to fill vertically edge-to-edge; in landscape orientation, the video
 * covers nearly the entire widescreen backdrop.
 */
@Composable
fun YouTubeImmersiveVideoBackground(
    track: Track,
    videoState: YouTubeVideoSearchState,
    initialStartPositionMs: Long,
    externalSeekCounter: Int,
    externalSeekPositionMs: Long,
    externalPlayPauseCounter: Int,
    externalPlayRequested: Boolean,
    onSearch: (query: String?, forceRefresh: Boolean) -> Unit,
    onSelectVideo: (videoId: String, saveAsDefault: Boolean) -> Unit,
    onVideoPlaybackStarted: () -> Unit,
    onVideoProgressChanged: (YouTubePlaybackSyncState) -> Unit,
    onVideoEnded: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedVideo = remember(videoState.results, videoState.selectedVideoId) {
        videoState.results.firstOrNull { it.videoId == videoState.selectedVideoId }
            ?: videoState.results.firstOrNull()
    }

    var failedVideoIds by remember(track.id) { mutableStateOf<Set<String>>(emptySet()) }
    var autoFailoverCount by remember(track.id) { mutableIntStateOf(0) }
    var triedFallbackQuery by remember(track.id) { mutableStateOf(false) }
    var retriedNoCookieForId by remember(track.id) { mutableStateOf<String?>(null) }
    var useNoCookieForCurrent by remember(selectedVideo?.videoId) { mutableStateOf(false) }
    var rendererRetryGeneration by remember(selectedVideo?.videoId) { mutableIntStateOf(0) }
    var rendererRetryPending by remember(selectedVideo?.videoId) { mutableStateOf(false) }
    var rendererPermanentlyFailed by remember(selectedVideo?.videoId) { mutableStateOf(false) }
    var isVideoActiveFrame by remember(selectedVideo?.videoId) { mutableStateOf(false) }

    LaunchedEffect(rendererRetryPending) {
        if (rendererRetryPending) {
            kotlinx.coroutines.delay(500L)
            rendererRetryGeneration += 1
            rendererRetryPending = false
        }
    }

    val startSeconds = remember(track.id, selectedVideo?.videoId) {
        val posSec = (initialStartPositionMs / 1000L).toInt().coerceAtLeast(0)
        val durSec = (track.durationMs / 1000L).toInt()
        when {
            posSec <= 0 -> 0
            durSec <= 0 -> posSec
            posSec < (durSec - 3).coerceAtLeast(1) -> posSec
            else -> 0
        }
    }

    val handleEmbedError: (Int) -> Unit = { code ->
        val currentId = selectedVideo?.videoId
        if (code == RENDERER_ERROR_CRASHED) {
            // Renderer process crashed (e.g. virtual GPU/codec crash): do not auto-respawn in a loop;
            // immediately fall back to the full-bleed artwork backdrop cleanly.
            rendererRetryPending = false
            rendererPermanentlyFailed = true
        } else if (code == RENDERER_ERROR_KILLED) {
            // OS reclaimed renderer process (not a hard crash): wait briefly and retry once before artwork fallback
            if (rendererRetryGeneration == 0 && !rendererRetryPending) {
                rendererRetryPending = true
            } else if (!rendererRetryPending) {
                rendererPermanentlyFailed = true
            }
        } else if (currentId != null) {
            if ((code == 153 || code == 150) && retriedNoCookieForId != currentId) {
                retriedNoCookieForId = currentId
                useNoCookieForCurrent = true
            } else {
                val updatedFailed = failedVideoIds + currentId
                failedVideoIds = updatedFailed
                val nextCandidate = videoState.results.firstOrNull {
                    it.videoId !in updatedFailed && it.isEmbeddable
                } ?: videoState.results.firstOrNull { it.videoId !in updatedFailed }

                if (nextCandidate != null && autoFailoverCount < MAX_AUTO_FAILOVER_ATTEMPTS) {
                    autoFailoverCount += 1
                    onSelectVideo(nextCandidate.videoId, false)
                } else if (!triedFallbackQuery) {
                    triedFallbackQuery = true
                    val fallbackQuery = YouTubeVideoSearchClient.buildEmbedFriendlyFallbackQuery(
                        track.title,
                        track.artist
                    )
                    onSearch(fallbackQuery, true)
                }
            }
        }
    }

    var immersiveWebViewReady by remember(selectedVideo?.videoId) { mutableStateOf(false) }
    LaunchedEffect(selectedVideo?.videoId) {
        immersiveWebViewReady = false
        kotlinx.coroutines.delay(120L)
        immersiveWebViewReady = true
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF050507))
            .testTag("youtube_immersive_background_layer")
    ) {
        // Cropped video/track thumbnail underneath prevents black flashes during load or GPU renderer recovery
        val fallbackBackdropUrl = selectedVideo?.thumbnailUrl?.takeIf { it.isNotBlank() } ?: track.thumbUrl
        if (fallbackBackdropUrl.isNotBlank() && (!isVideoActiveFrame || rendererPermanentlyFailed || rendererRetryPending || !immersiveWebViewReady)) {
            AsyncImage(
                model = fallbackBackdropUrl,
                contentDescription = selectedVideo?.title ?: track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (selectedVideo != null && immersiveWebViewReady && !rendererPermanentlyFailed && !rendererRetryPending) {
            androidx.compose.runtime.key(rendererRetryGeneration) {
                YouTubeIFrameWebViewPlayer(
                    videoId = selectedVideo.videoId,
                    initialStartSeconds = startSeconds,
                    useNoCookieDomain = useNoCookieForCurrent,
                    isImmersiveBackground = true,
                    seekRequestCounter = externalSeekCounter,
                    requestedSeekPositionMs = externalSeekPositionMs,
                    playPauseCommandCounter = externalPlayPauseCounter,
                    requestedPlayState = externalPlayRequested,
                    onPlaybackStarted = {
                        isVideoActiveFrame = true
                        onVideoPlaybackStarted()
                    },
                    onPlayerReady = {},
                    onProgressChanged = onVideoProgressChanged,
                    onVideoEnded = onVideoEnded,
                    onEmbedError = handleEmbedError,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/**
 * Icon-driven, foreground-only YouTube Music Video theater embedded inside Now Playing.
 *
 * Key behaviors:
 * - All actions use clean, tactile icon-only controls (Switch Video, Audio, Sync, Immersive Mode, Open External).
 * - Selects the most-viewed playable official music video by default, and persists any video
 *   the user picks from the list as the new saved default for that song.
 * - Bidirectionally synchronizes playback progress & Play/Pause with Now Playing's progress bar.
 * - Supports Immersive Video Background mode where the 16:9 video is cropped full-bleed across
 *   the Now Playing background and this stage becomes a transparent icon-only control overlay.
 */
@Composable
fun YouTubeNowPlayingStage(
    track: Track,
    videoState: YouTubeVideoSearchState,
    trackPositionMs: Long,
    isPlexAudioPlaying: Boolean,
    accentColor: Color,
    isImmersiveBackgroundActive: Boolean,
    isStageVisible: Boolean = true,
    externalSeekCounter: Int,
    externalSeekPositionMs: Long,
    externalPlayPauseCounter: Int,
    externalPlayRequested: Boolean,
    onSearch: (query: String?, forceRefresh: Boolean) -> Unit,
    onSelectVideo: (videoId: String, saveAsDefault: Boolean) -> Unit,
    onVideoPlaybackStarted: () -> Unit,
    onVideoProgressChanged: (YouTubePlaybackSyncState) -> Unit,
    onVideoEnded: () -> Unit,
    onToggleImmersiveBackground: () -> Unit,
    onRequestSyncVideoToTrack: () -> Unit,
    onReturnToAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var showVideoPicker by remember(track.id) { mutableStateOf(false) }
    var queryDraft by remember(track.id) {
        mutableStateOf(
            videoState.query.ifBlank {
                YouTubeVideoSearchClient.buildSmartSearchQuery(track.title, track.artist)
            }
        )
    }

    LaunchedEffect(videoState.query) {
        if (videoState.query.isNotBlank()) {
            queryDraft = videoState.query
        }
    }

    // Track per-song auto-failover state so embed-blocked videos silently advance to playable ones
    var failedVideoIds by remember(track.id) { mutableStateOf<Set<String>>(emptySet()) }
    var autoFailoverCount by remember(track.id) { mutableIntStateOf(0) }
    var triedFallbackQuery by remember(track.id) { mutableStateOf(false) }
    var isAutoSwitching by remember(track.id) { mutableStateOf(false) }
    var retriedNoCookieForId by remember(track.id) { mutableStateOf<String?>(null) }

    val selectedVideo = remember(videoState.results, videoState.selectedVideoId) {
        videoState.results.firstOrNull { it.videoId == videoState.selectedVideoId }
            ?: videoState.results.firstOrNull()
    }

    // Capture the song's position once when entering video mode for a track so playback picks up seamlessly
    val initialSyncSeconds = remember(track.id, isImmersiveBackgroundActive) {
        val posSec = (trackPositionMs / 1000L).toInt()
        val durSec = (track.durationMs / 1000L).toInt()
        if (posSec in 2..((durSec - 6).coerceAtLeast(2))) posSec else 0
    }

    var embedErrorCode by remember(selectedVideo?.videoId) { mutableStateOf<Int?>(null) }
    var useNoCookieForCurrent by remember(selectedVideo?.videoId) { mutableStateOf(false) }
    var webViewRetryGeneration by remember(selectedVideo?.videoId) { mutableIntStateOf(0) }
    var webViewRetryPending by remember(selectedVideo?.videoId) { mutableStateOf(false) }

    LaunchedEffect(webViewRetryPending) {
        if (webViewRetryPending) {
            kotlinx.coroutines.delay(500L)
            webViewRetryGeneration += 1
            webViewRetryPending = false
        }
    }

    LaunchedEffect(videoState.isSearching, videoState.results, videoState.errorMessage) {
        if (!videoState.isSearching && (videoState.results.isEmpty() || videoState.errorMessage != null)) {
            isAutoSwitching = false
        }
    }

    val nextPlayableAlternate = remember(videoState.results, selectedVideo?.videoId, failedVideoIds) {
        val blocked = failedVideoIds + listOfNotNull(selectedVideo?.videoId)
        videoState.results.firstOrNull { it.videoId !in blocked && it.isEmbeddable }
            ?: videoState.results.firstOrNull { it.videoId !in blocked }
    }

    val handlePlayerError: (Int) -> Unit = { code ->
        val currentId = selectedVideo?.videoId
        if (code == RENDERER_ERROR_CRASHED) {
            // Renderer process crashed (didCrash = true): stop immediately and show clean Reload / Open in YouTube UI
            webViewRetryPending = false
            isAutoSwitching = false
            embedErrorCode = RENDERER_ERROR_CRASHED
        } else if (code == RENDERER_ERROR_KILLED) {
            // OS reclaimed renderer under memory pressure: retry once after a brief cooldown
            if (webViewRetryGeneration == 0 && !webViewRetryPending) {
                embedErrorCode = null
                webViewRetryPending = true
            } else if (!webViewRetryPending) {
                isAutoSwitching = false
                embedErrorCode = RENDERER_ERROR_KILLED
            }
        } else if (currentId != null) {
            if ((code == 153 || code == 150) && retriedNoCookieForId != currentId) {
                retriedNoCookieForId = currentId
                useNoCookieForCurrent = true
                embedErrorCode = null
            } else {
                val updatedFailed = failedVideoIds + currentId
                failedVideoIds = updatedFailed

                val nextCandidate = videoState.results.firstOrNull {
                    it.videoId !in updatedFailed && it.isEmbeddable
                } ?: videoState.results.firstOrNull { it.videoId !in updatedFailed }

                if (nextCandidate != null && autoFailoverCount < MAX_AUTO_FAILOVER_ATTEMPTS) {
                    autoFailoverCount += 1
                    isAutoSwitching = true
                    embedErrorCode = null
                    // Auto-failover switches playback without overwriting the user's saved default
                    onSelectVideo(nextCandidate.videoId, false)
                } else if (!triedFallbackQuery) {
                    triedFallbackQuery = true
                    isAutoSwitching = true
                    embedErrorCode = null
                    val fallbackQuery = YouTubeVideoSearchClient.buildEmbedFriendlyFallbackQuery(
                        track.title,
                        track.artist
                    )
                    queryDraft = fallbackQuery
                    onSearch(fallbackQuery, true)
                } else {
                    isAutoSwitching = false
                    embedErrorCode = code
                }
            }
        } else {
            isAutoSwitching = false
            embedErrorCode = code
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (isImmersiveBackgroundActive) {
                    Modifier.background(Color.Transparent)
                } else {
                    Modifier.background(
                        Brush.radialGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.20f),
                                Color(0xFF09090B).copy(alpha = 0.94f)
                            )
                        )
                    )
                }
            )
            .testTag("youtube_now_playing_stage")
    ) {
        // =====================================================================
        // IMMERSIVE THEATER LAYER (Uncluttered video canvas + Icon-only actions)
        // =====================================================================
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 1. Minimal Floating Top Video Header (hidden in immersive mode so center video shines)
            if (!isImmersiveBackgroundActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (embedErrorCode != null) ZuneOrange
                                    else if (videoState.isSearching || isAutoSwitching) ZuneCyan
                                    else ZuneGreen
                                )
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selectedVideo?.title ?: track.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val metaLine = when {
                                videoState.isSearching -> stringResource(R.string.youtube_searching)
                                isAutoSwitching -> stringResource(R.string.youtube_auto_switching)
                                selectedVideo != null -> buildString {
                                    if (selectedVideo.channelName.isNotBlank()) append(selectedVideo.channelName)
                                    if (selectedVideo.viewCountText.isNotBlank()) {
                                        if (isNotEmpty()) append(" • ")
                                        append(selectedVideo.viewCountText)
                                    }
                                    if (selectedVideo.durationLabel.isNotBlank()) {
                                        if (isNotEmpty()) append(" • ")
                                        append(selectedVideo.durationLabel)
                                    }
                                }
                                else -> track.artist
                            }
                            if (metaLine.isNotBlank()) {
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneTextSecondary,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Icon-only Video Switcher / Picker trigger
                    VideoStageIconAction(
                        icon = Icons.Default.VideoLibrary,
                        contentDescription = stringResource(R.string.youtube_switch_video),
                        tint = ZuneWhite,
                        containerColor = Color.White.copy(alpha = 0.10f),
                        borderColor = Color.White.copy(alpha = 0.18f),
                        onClick = { showVideoPicker = true },
                        testTag = "youtube_open_picker_button"
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(1.dp))
            }

            // 2. Hero Cinematic 16:9 Video Canvas (Transparent open window when Immersive Background is ON)
            if (isImmersiveBackgroundActive) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    if (videoState.isSearching && selectedVideo == null) {
                        CircularProgressIndicator(
                            color = accentColor,
                            strokeWidth = 2.2.dp,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF09090B))
                            .border(
                                width = 1.dp,
                                brush = Brush.linearGradient(
                                    listOf(
                                        accentColor.copy(alpha = 0.45f),
                                        Color.White.copy(alpha = 0.14f)
                                    )
                                ),
                                shape = RoundedCornerShape(16.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            videoState.isSearching && selectedVideo == null -> {
                                ImmersiveVideoLoadingView(
                                    track = track,
                                    accentColor = accentColor,
                                    statusLabel = if (isAutoSwitching) {
                                        stringResource(R.string.youtube_auto_switching)
                                    } else {
                                        stringResource(R.string.youtube_searching)
                                    }
                                )
                            }

                            selectedVideo != null -> {
                                var inlineWebViewReady by remember(selectedVideo.videoId, isImmersiveBackgroundActive) {
                                    mutableStateOf(false)
                                }
                                LaunchedEffect(selectedVideo.videoId, isImmersiveBackgroundActive, isStageVisible) {
                                    if (isStageVisible && !isImmersiveBackgroundActive) {
                                        kotlinx.coroutines.delay(120L)
                                        inlineWebViewReady = true
                                    } else {
                                        inlineWebViewReady = false
                                    }
                                }

                                val isRendererFailed = embedErrorCode == RENDERER_ERROR_KILLED ||
                                    embedErrorCode == RENDERER_ERROR_CRASHED
                                if (isStageVisible && inlineWebViewReady && !webViewRetryPending && !isRendererFailed) {
                                    androidx.compose.runtime.key(webViewRetryGeneration) {
                                        YouTubeIFrameWebViewPlayer(
                                            videoId = selectedVideo.videoId,
                                            initialStartSeconds = initialSyncSeconds,
                                            useNoCookieDomain = useNoCookieForCurrent,
                                            isImmersiveBackground = false,
                                            seekRequestCounter = externalSeekCounter,
                                            requestedSeekPositionMs = externalSeekPositionMs,
                                            playPauseCommandCounter = externalPlayPauseCounter,
                                            requestedPlayState = externalPlayRequested,
                                            onPlaybackStarted = {
                                                isAutoSwitching = false
                                                embedErrorCode = null
                                                onVideoPlaybackStarted()
                                            },
                                            onPlayerReady = {
                                                isAutoSwitching = false
                                            },
                                            onProgressChanged = onVideoProgressChanged,
                                            onVideoEnded = onVideoEnded,
                                            onEmbedError = handlePlayerError,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                } else {
                                    ImmersiveVideoLoadingView(
                                        track = track,
                                        accentColor = accentColor,
                                        statusLabel = stringResource(R.string.youtube_auto_switching)
                                    )
                                }

                                // Subtle auto-switching indicator if skipping a label-restricted upload
                                if (isAutoSwitching && embedErrorCode == null) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.72f),
                                        shape = RoundedCornerShape(20.dp),
                                        border = BorderStroke(1.dp, ZuneCyan.copy(alpha = 0.4f)),
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(bottom = 12.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                color = ZuneCyan,
                                                strokeWidth = 1.8.dp,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = stringResource(R.string.youtube_auto_switching),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneWhite,
                                                fontSize = 10.sp
                                            )
                                        }
                                    }
                                }

                                // Only shown if ALL auto-failover attempts + fallback search are blocked
                                if (embedErrorCode != null) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        AsyncImage(
                                            model = selectedVideo.thumbnailUrl,
                                            contentDescription = selectedVideo.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = 0.80f))
                                                .padding(14.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.OndemandVideo,
                                                    contentDescription = stringResource(R.string.youtube_embed_blocked_title),
                                                    tint = ZuneOrange,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.youtube_embed_blocked_title),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = ZuneWhite,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (embedErrorCode == RENDERER_ERROR_KILLED || embedErrorCode == RENDERER_ERROR_CRASHED) {
                                                        VideoStageIconAction(
                                                            icon = Icons.Default.Refresh,
                                                            contentDescription = stringResource(R.string.youtube_retry_search),
                                                            tint = ZuneWhite,
                                                            containerColor = accentColor.copy(alpha = 0.28f),
                                                            borderColor = accentColor.copy(alpha = 0.7f),
                                                            onClick = {
                                                                embedErrorCode = null
                                                                webViewRetryGeneration += 1
                                                            },
                                                            testTag = "youtube_reload_renderer_button"
                                                        )
                                                    } else if (nextPlayableAlternate != null) {
                                                        VideoStageIconAction(
                                                            icon = Icons.Default.SkipNext,
                                                            contentDescription = stringResource(R.string.youtube_try_next),
                                                            tint = ZuneWhite,
                                                            containerColor = accentColor.copy(alpha = 0.28f),
                                                            borderColor = accentColor.copy(alpha = 0.7f),
                                                            onClick = {
                                                                embedErrorCode = null
                                                                onSelectVideo(nextPlayableAlternate.videoId, false)
                                                            },
                                                            testTag = "youtube_try_next_button"
                                                        )
                                                    } else {
                                                        VideoStageIconAction(
                                                            icon = Icons.Default.VideoLibrary,
                                                            contentDescription = stringResource(R.string.youtube_switch_video),
                                                            tint = ZuneWhite,
                                                            containerColor = accentColor.copy(alpha = 0.28f),
                                                            borderColor = accentColor.copy(alpha = 0.7f),
                                                            onClick = { showVideoPicker = true },
                                                            testTag = "youtube_error_search_other_button"
                                                        )
                                                    }
                                                    VideoStageIconAction(
                                                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                                                        contentDescription = stringResource(R.string.youtube_open_in_app),
                                                        tint = ZuneWhite,
                                                        containerColor = Color.White.copy(alpha = 0.14f),
                                                        borderColor = Color.White.copy(alpha = 0.24f),
                                                        onClick = {
                                                            openYouTubeVideoExternally(
                                                                context = context,
                                                                videoId = selectedVideo.videoId,
                                                                startSeconds = (trackPositionMs / 1000L).toInt().coerceAtLeast(0)
                                                            )
                                                        },
                                                        testTag = "youtube_error_open_external_button"
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            videoState.errorMessage != null -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    Text(
                                        text = videoState.errorMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        VideoStageIconAction(
                                            icon = Icons.Default.Refresh,
                                            contentDescription = stringResource(R.string.youtube_retry_search),
                                            tint = ZuneWhite,
                                            containerColor = accentColor.copy(alpha = 0.22f),
                                            borderColor = accentColor.copy(alpha = 0.6f),
                                            onClick = { onSearch(queryDraft.trim().ifBlank { null }, true) },
                                            testTag = "youtube_retry_search_button"
                                        )
                                        VideoStageIconAction(
                                            icon = Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = stringResource(R.string.youtube_open_in_app),
                                            tint = ZuneWhite,
                                            containerColor = Color.White.copy(alpha = 0.12f),
                                            borderColor = Color.White.copy(alpha = 0.22f),
                                            onClick = {
                                                openYouTubeSearchExternally(
                                                    context,
                                                    queryDraft.ifBlank {
                                                        YouTubeVideoSearchClient.buildSmartSearchQuery(
                                                            track.title,
                                                            track.artist
                                                        )
                                                    }
                                                )
                                            },
                                            testTag = "youtube_open_search_external_button"
                                        )
                                    }
                                }
                            }

                            else -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(16.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.OndemandVideo,
                                        contentDescription = stringResource(R.string.youtube_no_results),
                                        tint = ZuneTextTertiary,
                                        modifier = Modifier.size(32.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.youtube_no_results),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Icon-Only Floating Action Bar (Audio | Sync | Immersive Background | Switch (when immersive) | Open External)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VideoStageIconAction(
                    icon = Icons.Default.Headphones,
                    contentDescription = stringResource(R.string.youtube_switch_to_audio),
                    tint = ZuneWhite,
                    containerColor = if (!isPlexAudioPlaying) accentColor.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
                    borderColor = if (!isPlexAudioPlaying) accentColor.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.18f),
                    onClick = onReturnToAudio,
                    testTag = "youtube_resume_song_button"
                )

                if (isImmersiveBackgroundActive) {
                    VideoStageIconAction(
                        icon = Icons.Default.VideoLibrary,
                        contentDescription = stringResource(R.string.youtube_switch_video),
                        tint = ZuneWhite,
                        containerColor = Color.Black.copy(alpha = 0.36f),
                        borderColor = Color.White.copy(alpha = 0.20f),
                        onClick = { showVideoPicker = true },
                        testTag = "youtube_open_picker_button"
                    )
                }

                if (selectedVideo != null) {
                    VideoStageIconAction(
                        icon = Icons.Default.Sync,
                        contentDescription = stringResource(
                            R.string.youtube_sync_to_song,
                            formatVideoTimestamp(trackPositionMs)
                        ),
                        tint = ZuneCyan,
                        containerColor = ZuneCyan.copy(alpha = 0.16f),
                        borderColor = ZuneCyan.copy(alpha = 0.45f),
                        onClick = {
                            onRequestSyncVideoToTrack()
                            onVideoPlaybackStarted()
                        },
                        testTag = "youtube_sync_to_song_button"
                    )

                    VideoStageIconAction(
                        icon = if (isImmersiveBackgroundActive) Icons.Default.FullscreenExit else Icons.Default.FitScreen,
                        contentDescription = stringResource(
                            if (isImmersiveBackgroundActive) {
                                R.string.youtube_immersive_disable_cd
                            } else {
                                R.string.youtube_immersive_enable_cd
                            }
                        ),
                        tint = if (isImmersiveBackgroundActive) PlexGold else ZuneWhite,
                        containerColor = if (isImmersiveBackgroundActive) {
                            PlexGold.copy(alpha = 0.24f)
                        } else {
                            Color.White.copy(alpha = 0.10f)
                        },
                        borderColor = if (isImmersiveBackgroundActive) {
                            PlexGold.copy(alpha = 0.72f)
                        } else {
                            Color.White.copy(alpha = 0.18f)
                        },
                        onClick = onToggleImmersiveBackground,
                        testTag = "youtube_immersive_mode_button"
                    )

                    VideoStageIconAction(
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = stringResource(R.string.youtube_open_in_app),
                        tint = ZuneWhite,
                        containerColor = Color.White.copy(alpha = 0.10f),
                        borderColor = Color.White.copy(alpha = 0.18f),
                        onClick = {
                            openYouTubeVideoExternally(
                                context = context,
                                videoId = selectedVideo.videoId,
                                startSeconds = (trackPositionMs / 1000L).toInt().coerceAtLeast(0)
                            )
                        },
                        testTag = "youtube_open_external_button"
                    )
                }
            }
        }

        // =====================================================================
        // SLIDE-OVER SEARCH & ALTERNATE VIDEO PICKER DRAWER (On Demand)
        // =====================================================================
        AnimatedVisibility(
            visible = showVideoPicker,
            enter = fadeIn() + slideInVertically { it / 4 },
            exit = fadeOut() + slideOutVertically { it / 4 },
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF0A0A0E).copy(alpha = 0.96f))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("youtube_picker_overlay"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.youtube_picker_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(
                        onClick = {
                            keyboardController?.hide()
                            showVideoPicker = false
                        },
                        modifier = Modifier.testTag("youtube_close_picker_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.youtube_close_picker),
                            tint = ZuneWhite,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Editable Search Pill
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = stringResource(R.string.youtube_search_action),
                        tint = ZuneTextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (queryDraft.isBlank()) {
                            Text(
                                text = stringResource(R.string.youtube_search_placeholder),
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextTertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = queryDraft,
                            onValueChange = { queryDraft = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = ZuneWhite,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            cursorBrush = SolidColor(accentColor),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboardController?.hide()
                                    failedVideoIds = emptySet()
                                    autoFailoverCount = 0
                                    onSearch(queryDraft.trim(), true)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("youtube_search_input")
                        )
                    }
                    if (queryDraft.isNotEmpty()) {
                        IconButton(
                            onClick = { queryDraft = "" },
                            modifier = Modifier.testTag("youtube_search_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.youtube_clear_search),
                                tint = ZuneTextTertiary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            keyboardController?.hide()
                            failedVideoIds = emptySet()
                            autoFailoverCount = 0
                            onSearch(queryDraft.trim().ifBlank { null }, true)
                        },
                        modifier = Modifier.testTag("youtube_search_submit_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.youtube_search_action),
                            tint = accentColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Quick Version Refinement Chips
                val cleanBaseQuery = remember(track.id) {
                    YouTubeVideoSearchClient.cleanMusicMetadata(track.title) + " " +
                        YouTubeVideoSearchClient.cleanMusicMetadata(track.artist)
                            .split(",", "&", ";")
                            .firstOrNull()
                            .orEmpty()
                            .trim()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val quickVariants = listOf(
                        stringResource(R.string.youtube_filter_official) to "official music video",
                        stringResource(R.string.youtube_filter_lyric) to "lyric video",
                        stringResource(R.string.youtube_filter_live) to "live performance",
                        stringResource(R.string.youtube_filter_acoustic) to "acoustic"
                    )
                    quickVariants.forEach { (label, suffix) ->
                        val active = queryDraft.contains(suffix, ignoreCase = true)
                        Surface(
                            color = if (active) accentColor.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.06f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                1.dp,
                                if (active) accentColor.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.12f)
                            ),
                            modifier = Modifier
                                .clickable {
                                    keyboardController?.hide()
                                    val refined = "${cleanBaseQuery.trim()} $suffix".trim()
                                    queryDraft = refined
                                    failedVideoIds = emptySet()
                                    autoFailoverCount = 0
                                    onSearch(refined, true)
                                }
                                .testTag("youtube_filter_${suffix.replace(' ', '_')}")
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) ZuneWhite else ZuneTextSecondary,
                                fontSize = 10.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Visual Alternate Video List (tapping any video saves it as the new default for this song)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("youtube_results_list"),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(
                        items = videoState.results,
                        key = { it.videoId }
                    ) { item ->
                        val isSelected = item.videoId == selectedVideo?.videoId
                        val isSavedDefault = item.videoId == videoState.savedDefaultVideoId
                        YouTubeVideoResultRow(
                            result = item,
                            isSelected = isSelected,
                            isSavedDefault = isSavedDefault,
                            isKnownBlocked = item.videoId in failedVideoIds || !item.isEmbeddable,
                            accentColor = accentColor,
                            onClick = {
                                embedErrorCode = null
                                isAutoSwitching = false
                                onSelectVideo(item.videoId, true)
                                showVideoPicker = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoStageIconAction(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    containerColor: Color,
    borderColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = containerColor,
            shape = CircleShape,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = tint,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun ImmersiveVideoLoadingView(
    track: Track,
    accentColor: Color,
    statusLabel: String
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        if (track.thumbUrl.isNotBlank()) {
            AsyncImage(
                model = track.thumbUrl,
                contentDescription = track.album,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(
                color = accentColor,
                strokeWidth = 2.2.dp,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.bodySmall,
                color = ZuneWhite,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
internal fun YouTubeVideoResultRow(
    result: YouTubeVideoResult,
    isSelected: Boolean,
    isSavedDefault: Boolean,
    isKnownBlocked: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    Surface(
        color = if (isSelected) accentColor.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.05f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            width = if (isSelected) 1.dp else 0.6.dp,
            color = if (isSelected) accentColor.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.09f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .testTag("youtube_result_item_${result.videoId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(84.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                AsyncImage(
                    model = result.thumbnailUrl,
                    contentDescription = result.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (result.durationLabel.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color.Black.copy(alpha = 0.80f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = result.durationLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneWhite,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = result.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneWhite,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (isSavedDefault) {
                        Icon(
                            imageVector = Icons.Default.Bookmark,
                            contentDescription = stringResource(R.string.youtube_saved_default_cd),
                            tint = PlexGold,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                val subtitle = buildString {
                    if (result.channelName.isNotBlank()) append(result.channelName)
                    if (result.viewCountText.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append(result.viewCountText)
                    }
                    if (isKnownBlocked) {
                        if (isNotEmpty()) append(" • ")
                        append("YouTube App")
                    }
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isKnownBlocked) ZuneOrange.copy(alpha = 0.85f) else ZuneTextSecondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private class YouTubeWebViewHolder {
    var webView: WebView? = null
    var fullscreenDialog: Dialog? = null
    var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    var lastLoadedKey: String? = null
    var isDestroyed: Boolean = false
}

private class YouTubeJsBridge(
    private val mainHandler: Handler,
    private val getVideoId: () -> String,
    private val onReady: () -> Unit,
    private val onPlaybackStarted: () -> Unit,
    private val onVideoEnded: () -> Unit,
    private val onProgressChanged: (YouTubePlaybackSyncState) -> Unit,
    private val onEmbedError: (Int) -> Unit
) {
    @Volatile
    var disposed: Boolean = false

    @JavascriptInterface
    fun onPlayerReady() {
        if (disposed) return
        mainHandler.post {
            if (!disposed) onReady()
        }
    }

    @JavascriptInterface
    fun onPlayerStateChanged(state: Int) {
        if (disposed) return
        // YT.PlayerState: ENDED=0, PLAYING=1, PAUSED=2, BUFFERING=3
        mainHandler.post {
            if (disposed) return@post
            when (state) {
                1 -> onPlaybackStarted()
                0 -> onVideoEnded()
            }
        }
    }

    @JavascriptInterface
    fun onPlayerProgress(currentMs: Long, durationMs: Long, state: Int) {
        if (disposed) return
        mainHandler.post {
            if (disposed) return@post
            onProgressChanged(
                YouTubePlaybackSyncState(
                    videoId = getVideoId(),
                    positionMs = currentMs.coerceAtLeast(0L),
                    durationMs = durationMs.coerceAtLeast(0L),
                    isPlaying = state == 1,
                    isBuffering = state == 3,
                    isReady = state != -1,
                    hasReportedTime = durationMs > 0L || currentMs > 0L
                )
            )
        }
    }

    @JavascriptInterface
    fun onPlayerError(code: Int) {
        if (disposed) return
        mainHandler.post {
            if (!disposed) onEmbedError(code)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeIFrameWebViewPlayer(
    videoId: String,
    initialStartSeconds: Int,
    useNoCookieDomain: Boolean,
    isImmersiveBackground: Boolean,
    seekRequestCounter: Int,
    requestedSeekPositionMs: Long,
    playPauseCommandCounter: Int,
    requestedPlayState: Boolean,
    onPlaybackStarted: () -> Unit,
    onPlayerReady: () -> Unit,
    onProgressChanged: (YouTubePlaybackSyncState) -> Unit,
    onVideoEnded: () -> Unit,
    onEmbedError: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val latestVideoId by rememberUpdatedState(videoId)
    val latestOnPlaybackStarted by rememberUpdatedState(onPlaybackStarted)
    val latestOnPlayerReady by rememberUpdatedState(onPlayerReady)
    val latestOnProgressChanged by rememberUpdatedState(onProgressChanged)
    val latestOnVideoEnded by rememberUpdatedState(onVideoEnded)
    val latestOnEmbedError by rememberUpdatedState(onEmbedError)

    val holder = remember { YouTubeWebViewHolder() }
    val jsBridge = remember {
        YouTubeJsBridge(
            mainHandler = mainHandler,
            getVideoId = { latestVideoId },
            onReady = { latestOnPlayerReady() },
            onPlaybackStarted = { latestOnPlaybackStarted() },
            onVideoEnded = { latestOnVideoEnded() },
            onProgressChanged = { latestOnProgressChanged(it) },
            onEmbedError = { latestOnEmbedError(it) }
        )
    }

    val teardownWebView: () -> Unit = remember {
        {
            jsBridge.disposed = true
            mainHandler.removeCallbacksAndMessages(null)
            runCatching {
                holder.fullscreenCallback?.onCustomViewHidden()
                holder.fullscreenDialog?.dismiss()
            }
            holder.fullscreenCallback = null
            holder.fullscreenDialog = null
            val wv = holder.webView
            holder.webView = null
            holder.isDestroyed = true
            if (wv != null) {
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.onPause()
                    wv.webChromeClient = null
                    wv.webViewClient = SafeTerminatedWebViewClient
                    wv.removeJavascriptInterface("AndroidYouTubeBridge")
                    (wv.parent as? ViewGroup)?.removeView(wv)
                }
                // Destroy Chromium AwContents on the next main-loop turn after ViewGroup detach finishes;
                // SafeTerminatedWebViewClient ensures any mid-teardown renderer exit is safely absorbed.
                mainHandler.post {
                    runCatching { wv.destroy() }
                }
            }
        }
    }

    // Enforce foreground-only YouTube playback: pause immediately on background/lock
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (holder.isDestroyed) return@LifecycleEventObserver
            val wv = holder.webView ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    runCatching {
                        wv.evaluateJavascript("if (window.zunePauseVideo) window.zunePauseVideo();", null)
                        wv.onPause()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    runCatching { wv.onResume() }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            teardownWebView()
        }
    }

    LaunchedEffect(seekRequestCounter) {
        if (seekRequestCounter > 0 && !holder.isDestroyed) {
            val safeSec = (requestedSeekPositionMs.coerceAtLeast(0L) / 1000.0)
            runCatching {
                holder.webView?.evaluateJavascript(
                    String.format(Locale.US, "if (window.zuneSeekTo) window.zuneSeekTo(%.2f, false);", safeSec),
                    null
                )
            }
        }
    }

    LaunchedEffect(playPauseCommandCounter) {
        if (playPauseCommandCounter > 0 && !holder.isDestroyed) {
            val js = if (requestedPlayState) {
                "if (window.zunePlayVideo) window.zunePlayVideo();"
            } else {
                "if (window.zunePauseVideo) window.zunePauseVideo();"
            }
            runCatching {
                holder.webView?.evaluateJavascript(js, null)
            }
        }
    }

    AndroidView(
        modifier = modifier.testTag(
            if (isImmersiveBackground) "youtube_immersive_iframe_player" else "youtube_iframe_player"
        ),
        factory = { ctx ->
            holder.isDestroyed = false
            jsBridge.disposed = false
            val container = FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(android.graphics.Color.parseColor("#09090B"))
            }
            val createdWebView = runCatching {
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setBackgroundColor(android.graphics.Color.parseColor("#09090B"))
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        runCatching {
                            // Keep important priority while mounted so LMKD/ActivityManager does not waive
                            // and SIGKILL the renderer during transient overlays or Compose transitions.
                            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                        }
                    }
                    isHorizontalScrollBarEnabled = false
                    isVerticalScrollBarEnabled = false
                    if (isImmersiveBackground) {
                        isClickable = false
                        isFocusable = false
                        isFocusableInTouchMode = false
                        setOnTouchListener { _, _ -> false }
                    }
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = false
                        allowFileAccess = false
                        allowContentAccess = false
                        setSupportZoom(false)
                        mediaPlaybackRequiresUserGesture = false
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        cacheMode = WebSettings.LOAD_DEFAULT
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        builtInZoomControls = false
                        displayZoomControls = false
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                            offscreenPreRaster = false
                        }
                        // Remove Android WebView "; wv)" marker so YouTube serves the standard mobile player cleanly
                        userAgentString = userAgentString.replace("; wv)", ")")
                    }
                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun getDefaultVideoPoster(): Bitmap {
                            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                                eraseColor(android.graphics.Color.parseColor("#09090B"))
                            }
                        }

                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null || isImmersiveBackground || holder.isDestroyed) return
                            runCatching {
                                holder.fullscreenCallback?.onCustomViewHidden()
                                holder.fullscreenDialog?.dismiss()
                            }
                            holder.fullscreenCallback = callback

                            val dialog = Dialog(ctx, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
                                val root = FrameLayout(ctx).apply {
                                    setBackgroundColor(android.graphics.Color.BLACK)
                                    addView(
                                        view,
                                        FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                    )
                                }
                                setContentView(root)
                                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                                setOnDismissListener {
                                    runCatching { holder.fullscreenCallback?.onCustomViewHidden() }
                                    holder.fullscreenCallback = null
                                    holder.fullscreenDialog = null
                                }
                            }
                            holder.fullscreenDialog = dialog
                            runCatching { dialog.show() }
                        }

                        override fun onHideCustomView() {
                            runCatching { holder.fullscreenDialog?.dismiss() }
                            holder.fullscreenDialog = null
                            holder.fullscreenCallback = null
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val uri = request?.url ?: return false
                            val host = uri.host?.lowercase(Locale.US).orEmpty()
                            val path = uri.path?.lowercase(Locale.US).orEmpty()
                            // Allow internal YouTube embed iframe frames; hand off sign-in or full watch redirects to the YouTube app
                            if (host in ALLOWED_YOUTUBE_HOSTS &&
                                (path.startsWith("/embed/") || host == "com.aistudio.zuneamp.pxmp" || host == "consent.youtube.com")
                            ) {
                                return false
                            }
                            if (isImmersiveBackground) return true
                            if (!isAllowedExternalWebUri(uri)) return true
                            runCatching {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                            return true
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: RenderProcessGoneDetail?
                        ): Boolean {
                            val didCrash = detail?.didCrash() ?: true
                            holder.isDestroyed = true
                            if (holder.webView === view) {
                                holder.webView = null
                            }
                            if (view != null) {
                                // Android WebView contract: synchronously detach and destroy the dead WebView
                                // while returning true so AwBrowserTerminator keeps the host app process alive.
                                runCatching {
                                    view.webChromeClient = null
                                    view.webViewClient = SafeTerminatedWebViewClient
                                    view.removeJavascriptInterface("AndroidYouTubeBridge")
                                    (view.parent as? ViewGroup)?.removeView(view)
                                    view.destroy()
                                }
                            }
                            if (!jsBridge.disposed) {
                                val errorCode = if (didCrash) RENDERER_ERROR_CRASHED else RENDERER_ERROR_KILLED
                                mainHandler.post {
                                    if (!jsBridge.disposed) latestOnEmbedError(errorCode)
                                }
                            }
                            return true
                        }
                    }
                    addJavascriptInterface(jsBridge, "AndroidYouTubeBridge")
                }
            }.getOrNull()

            if (createdWebView != null) {
                container.addView(createdWebView)
                holder.webView = createdWebView
            } else if (!jsBridge.disposed) {
                mainHandler.post {
                    if (!jsBridge.disposed) latestOnEmbedError(-1)
                }
            }
            container
        },
        update = { _ ->
            if (holder.isDestroyed) return@AndroidView
            val webView = holder.webView ?: return@AndroidView
            val loadKey = "$videoId|$useNoCookieDomain|$isImmersiveBackground"
            if (holder.lastLoadedKey != loadKey && YouTubeVideoSearchClient.isValidVideoId(videoId)) {
                holder.lastLoadedKey = loadKey
                val html = YouTubeVideoSearchClient.buildSafeEmbedHtml(
                    videoId = videoId,
                    startSeconds = initialStartSeconds,
                    autoplay = true,
                    useNoCookieDomain = useNoCookieDomain,
                    isImmersiveBackground = isImmersiveBackground
                )
                runCatching {
                    webView.loadDataWithBaseURL(
                        YouTubeVideoSearchClient.APP_EMBED_ORIGIN,
                        html,
                        "text/html",
                        "UTF-8",
                        null
                    )
                }.onFailure {
                    if (!jsBridge.disposed) {
                        mainHandler.post {
                            if (!jsBridge.disposed) latestOnEmbedError(-1)
                        }
                    }
                }
            }
        },
        onRelease = {
            teardownWebView()
        }
    )
}

private fun openYouTubeVideoExternally(
    context: Context,
    videoId: String,
    startSeconds: Int = 0
) {
    if (!YouTubeVideoSearchClient.isValidVideoId(videoId)) return
    val url = if (startSeconds > 2) {
        "https://www.youtube.com/watch?v=$videoId&t=${startSeconds}s"
    } else {
        "https://www.youtube.com/watch?v=$videoId"
    }
    val uri = Uri.parse(url)
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

private fun openYouTubeSearchExternally(context: Context, query: String) {
    val encoded = Uri.encode(query.trim())
    val uri = Uri.parse("https://www.youtube.com/results?search_query=$encoded")
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

internal fun isAllowedExternalWebUri(uri: Uri?): Boolean {
    if (uri == null) return false
    val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
    if (scheme != "https" && scheme != "http") return false
    return !uri.host.isNullOrBlank()
}

internal fun formatVideoTimestamp(positionMs: Long): String {
    val totalSeconds = (positionMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
