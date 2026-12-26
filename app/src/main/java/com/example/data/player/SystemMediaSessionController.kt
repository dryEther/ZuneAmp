package com.example.data.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.Rating
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState as AndroidPlaybackState
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import com.example.MainActivity
import com.example.R
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.RepeatMode
import com.example.model.Track
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

data class SystemMediaSessionSnapshot(
    val isSessionActive: Boolean = false,
    val isServiceBound: Boolean = false,
    val isNotificationPosted: Boolean = false,
    val isLockScreenInfoVisible: Boolean = false,
    val isWatchControlActive: Boolean = false,
    val publishedTitle: String = "",
    val publishedArtist: String = "",
    val publishedAlbum: String = "",
    val publishedGenre: String = "",
    val publishedDurationMs: Long = 0L,
    val publishedPositionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val smartShuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val isFavorite: Boolean = false,
    val wearOsQueueCount: Int = 0,
    val activeQueueItemId: Long = 0L,
    val watchCustomActions: List<String> = emptyList(),
    val lastRemoteCommand: String = "Ready",
    val remoteCommandCount: Int = 0,
    val hasAudioFocus: Boolean = false,
    val isAudioFocusDucked: Boolean = false,
    val resumeOnAudioFocusGain: Boolean = false,
    val lastAudioFocusState: String = "IDLE",
    val persistentPlexClientId: String = "",
    val persistentPlexSessionId: String = ""
)

/**
 * Manages the Android System Media Notification (`Notification.MediaStyle`),
 * Lock Screen playback metadata (`MediaMetadata` & visibility), and Smartwatch / Wear OS /
 * Bluetooth AVRCP remote control integration (`android.media.session.MediaSession` +
 * `ZuneMediaSessionService`).
 */
class SystemMediaSessionController(
    private val context: Context,
    private val onPlayPauseToggle: () -> Unit,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onSkipNext: () -> Unit,
    private val onSkipPrevious: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onToggleShuffle: () -> Unit,
    private val onToggleRepeat: () -> Unit,
    private val onToggleFavorite: () -> Unit,
    private val onStopPlayback: () -> Unit,
    private val onSkipToQueueIndex: ((Int) -> Unit)? = null,
    private val onDuckVolume: ((Boolean) -> Unit)? = null,
    private val onPlayTrackFromSearch: ((String) -> Boolean)? = null,
    private val onPlayAutoResolution: ((AutoPlayResolution) -> Unit)? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val playbackAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .build()

    private var localAudioFocusRequest: AudioFocusRequest? = null
    private var localHasAudioFocus: Boolean = false
    private var localIsDucked: Boolean = false
    private var localResumeOnFocusGain: Boolean = false
    @Volatile
    private var isHandingOffAudioFocusToService: Boolean = false
    @Volatile
    private var activeFocusOwnerIsService: Boolean = false

    private val fallbackAudioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        // Once ZuneMediaSessionService owns audio focus (or during handoff), ignore any stale
        // AUDIOFOCUS_LOSS delivered to the superseded fallback listener so first-tap playback never auto-pauses.
        if (isHandingOffAudioFocusToService || activeFocusOwnerIsService) return@OnAudioFocusChangeListener
        handleDirectAudioFocusChange(focusChange)
    }

    private val httpClient: OkHttpClient = getSharedArtworkHttpClient()

    private val artworkCache = object : android.util.LruCache<String, Bitmap>(16) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }
    private var artworkLoadJob: Job? = null
    private var widgetUpdateJob: Job? = null

    val persistentPlexClientIdentifier: String =
        com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context)

    val persistentPlexMediaSessionId: String =
        com.example.data.local.PlexServerStorage.getOrCreatePersistentMediaSessionId(context)

    val mediaSession: MediaSession = getOrCreatePersistentMediaSession(context)

    private val _sessionSnapshot = MutableStateFlow(
        SystemMediaSessionSnapshot(
            persistentPlexClientId = persistentPlexClientIdentifier,
            persistentPlexSessionId = persistentPlexMediaSessionId
        )
    )
    val sessionSnapshot: StateFlow<SystemMediaSessionSnapshot> = _sessionSnapshot.asStateFlow()

    private var lastPlaybackState: PlaybackState = PlaybackState()
    private var lastSettings: PlaybackSettings = PlaybackSettings()
    private var lastNotifiedSignature: String = ""
    private var lastQueueSignature: String = ""
    private var lastMetadataSignature: String = ""
    private var lastExtrasSignature: String = ""
    private var cachedSessionExtras: Bundle = Bundle()
    internal var lastPublishedPlaybackState: AndroidPlaybackState? = null
        private set
    internal var lastPublishedSessionExtras: Bundle? = null
        private set
    @Volatile
    private var autoBrowseSnapshot: AutoBrowseSnapshot = AutoBrowseSnapshot()

    fun updateAutoBrowseSnapshot(snapshot: AutoBrowseSnapshot) {
        autoBrowseSnapshot = snapshot
        attachedService?.notifyLibraryBrowseTreeUpdated()
    }

    private fun mergedAutoBrowseSnapshot(): AutoBrowseSnapshot {
        val state = lastPlaybackState
        return autoBrowseSnapshot.copy(
            currentTrack = state.currentTrack ?: autoBrowseSnapshot.currentTrack,
            queue = state.queue.ifEmpty { autoBrowseSnapshot.queue }
        )
    }

    val sessionCallback = object : MediaSession.Callback() {
        override fun onPrepare() {
            recordRemoteCommand("MediaSession: Prepare")
            attachedService?.notifyLibraryBrowseTreeUpdated()
        }

        override fun onPrepareFromMediaId(mediaId: String?, extras: Bundle?) {
            recordRemoteCommand("MediaSession: Prepare MediaId")
            if (!mediaId.isNullOrBlank()) {
                // Pre-validate browse snapshot without forcing unwanted autoplay
                AndroidAutoBrowseTree.resolvePlayRequest(mediaId, mergedAutoBrowseSnapshot())
            }
        }

        override fun onPrepareFromSearch(query: String?, extras: Bundle?) {
            recordRemoteCommand("MediaSession: Prepare Search")
            if (!query.isNullOrBlank()) {
                AndroidAutoBrowseTree.searchNodes(query, mergedAutoBrowseSnapshot(), maxResults = 5)
            }
        }

        override fun onPlay() {
            requestAudioFocus()
            recordRemoteCommand("MediaSession: Play")
            onPlay.invoke()
        }

        override fun onPause() {
            localResumeOnFocusGain = false
            attachedService?.clearResumeOnAudioFocusGain()
            recordRemoteCommand("MediaSession: Pause")
            onPause.invoke()
        }

        override fun onSkipToNext() {
            requestAudioFocus()
            recordRemoteCommand("Watch/Lock: Skip Next")
            onSkipNext.invoke()
        }

        override fun onSkipToPrevious() {
            requestAudioFocus()
            recordRemoteCommand("Watch/Lock: Skip Previous")
            onSkipPrevious.invoke()
        }

        override fun onFastForward() {
            val effectiveDur = lastPlaybackState.durationMs.takeIf { it > 0L }
                ?: lastPlaybackState.currentTrack?.durationMs
                ?: Long.MAX_VALUE
            val targetPos = (lastPlaybackState.positionMs + FAST_FORWARD_STEP_MS).coerceAtMost(effectiveDur)
            recordRemoteCommand("Bluetooth/AVRCP: Fast Forward +10s")
            onSeekTo.invoke(targetPos.coerceAtLeast(0L))
        }

        override fun onRewind() {
            val targetPos = (lastPlaybackState.positionMs - REWIND_STEP_MS).coerceAtLeast(0L)
            recordRemoteCommand("Bluetooth/AVRCP: Rewind -10s")
            onSeekTo.invoke(targetPos)
        }

        override fun onSeekTo(pos: Long) {
            recordRemoteCommand("Lock/Notification: Seek to ${pos / 1000}s")
            onSeekTo.invoke(pos.coerceAtLeast(0L))
        }

        override fun onStop() {
            abandonAudioFocus()
            recordRemoteCommand("Notification: Stop")
            onStopPlayback.invoke()
        }

        override fun onSkipToQueueItem(id: Long) {
            requestAudioFocus()
            val targetIndex = id.toInt()
            recordRemoteCommand("Wear OS Queue: Play Item #${targetIndex + 1}")
            onSkipToQueueIndex?.invoke(targetIndex)
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            if (mediaId.isNullOrBlank()) return
            requestAudioFocus()
            val merged = mergedAutoBrowseSnapshot()
            val autoResolution = AndroidAutoBrowseTree.resolvePlayRequest(mediaId, merged)
            if (autoResolution != null && onPlayAutoResolution != null) {
                recordRemoteCommand(autoResolution.label)
                onPlayAutoResolution.invoke(autoResolution)
                return
            }
            val queue = lastPlaybackState.queue
            val matchedIndex = queue.indexOfFirst {
                it.ratingKey == mediaId || it.id == mediaId
            }
            if (matchedIndex >= 0) {
                recordRemoteCommand("Wear OS Browser: Play ${queue[matchedIndex].title}")
                onSkipToQueueIndex?.invoke(matchedIndex)
            }
        }

        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            requestAudioFocus()
            val trimmed = query?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                recordRemoteCommand("Bluetooth/Voice: Resume Playback")
                onPlay.invoke()
                return
            }
            val queue = lastPlaybackState.queue
            val matchedIndex = queue.indexOfFirst { track ->
                track.title.contains(trimmed, ignoreCase = true) ||
                    track.artist.contains(trimmed, ignoreCase = true) ||
                    track.album.contains(trimmed, ignoreCase = true) ||
                    track.genre.contains(trimmed, ignoreCase = true)
            }
            if (matchedIndex >= 0 && onSkipToQueueIndex != null) {
                recordRemoteCommand("Bluetooth/Voice Search: Play ${queue[matchedIndex].title}")
                onSkipToQueueIndex.invoke(matchedIndex)
            } else if (onPlayTrackFromSearch?.invoke(trimmed) == true) {
                recordRemoteCommand("Bluetooth/Voice Search: Play $trimmed")
            } else {
                val merged = mergedAutoBrowseSnapshot()
                val firstMatch = AndroidAutoBrowseTree.searchNodes(trimmed, merged, maxResults = 1).firstOrNull()
                val resolved = firstMatch?.let { AndroidAutoBrowseTree.resolvePlayRequest(it.mediaId, merged) }
                if (resolved != null && onPlayAutoResolution != null) {
                    recordRemoteCommand("Auto Voice Search: ${resolved.label}")
                    onPlayAutoResolution.invoke(resolved)
                } else {
                    recordRemoteCommand("Bluetooth/Voice Search: Fallback Play ($trimmed)")
                    onPlay.invoke()
                }
            }
        }

        override fun onSetRating(rating: Rating) {
            recordRemoteCommand("Wear OS/Lock: Set Heart Rating")
            onToggleFavorite.invoke()
        }

        override fun onCustomAction(action: String, extras: Bundle?) {
            if (!lastSettings.watchControlEnabled) return
            when (action) {
                ACTION_WATCH_SHUFFLE -> {
                    recordRemoteCommand("Watch: Toggle Shuffle")
                    onToggleShuffle.invoke()
                }
                ACTION_WATCH_REPEAT -> {
                    recordRemoteCommand("Watch: Cycle Repeat")
                    onToggleRepeat.invoke()
                }
                ACTION_WATCH_FAVORITE -> {
                    recordRemoteCommand("Watch: Toggle Heart")
                    onToggleFavorite.invoke()
                }
            }
        }

        override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
            @Suppress("DEPRECATION")
            val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            } else {
                mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
            }
            if (keyEvent != null && keyEvent.action == KeyEvent.ACTION_DOWN) {
                when (keyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> {
                        requestAudioFocus()
                        recordRemoteCommand("Bluetooth/Headset: Play")
                        onPlay.invoke()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        localResumeOnFocusGain = false
                        attachedService?.clearResumeOnAudioFocusGain()
                        recordRemoteCommand("Bluetooth/Headset: Pause")
                        onPause.invoke()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                        if (!isCurrentlyPlayingOrBuffering()) {
                            requestAudioFocus()
                        } else {
                            localResumeOnFocusGain = false
                            attachedService?.clearResumeOnAudioFocusGain()
                        }
                        recordRemoteCommand("Bluetooth/Headset: Play/Pause")
                        onPlayPauseToggle.invoke()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> {
                        requestAudioFocus()
                        recordRemoteCommand("Bluetooth/Headset: Next")
                        onSkipNext.invoke()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                        requestAudioFocus()
                        recordRemoteCommand("Bluetooth/Headset: Previous")
                        onSkipPrevious.invoke()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> {
                        onFastForward()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> {
                        onRewind()
                        return true
                    }
                    KeyEvent.KEYCODE_MEDIA_STOP -> {
                        abandonAudioFocus()
                        recordRemoteCommand("Bluetooth/Headset: Stop")
                        onStopPlayback.invoke()
                        return true
                    }
                }
            }
            return super.onMediaButtonEvent(mediaButtonIntent)
        }
    }

    init {
        ensureNotificationChannel()
        configurePersistentMediaSession(context, mediaSession, playbackAudioAttributes, sessionCallback)
        publishIdleAutomotiveSessionState()
        activeControllerInstance = this
        attachedService?.attachSessionTokenSafely(mediaSession.sessionToken)
    }

    /**
     * Publishes an Android Auto compliant idle `STATE_STOPPED` PlaybackState and Automotive
     * slot-reservation extras so the car dashboard always sees a valid, interactive MediaSession
     * even before the first track begins playing.
     */
    private fun publishIdleAutomotiveSessionState() {
        try {
            val idleExtras = ZuneMediaSessionService.buildDefaultAutomotiveSessionExtras().apply {
                putString(EXTRA_PLEX_CLIENT_IDENTIFIER, persistentPlexClientIdentifier)
                putString(EXTRA_PLEX_MEDIA_SESSION_ID, persistentPlexMediaSessionId)
            }
            cachedSessionExtras = idleExtras
            lastPublishedSessionExtras = idleExtras
            mediaSession.setExtras(idleExtras)
            val idleActions =
                AndroidPlaybackState.ACTION_PLAY or
                    AndroidPlaybackState.ACTION_PAUSE or
                    AndroidPlaybackState.ACTION_STOP or
                    AndroidPlaybackState.ACTION_PLAY_PAUSE or
                    AndroidPlaybackState.ACTION_PREPARE or
                    AndroidPlaybackState.ACTION_PREPARE_FROM_MEDIA_ID or
                    AndroidPlaybackState.ACTION_PREPARE_FROM_SEARCH or
                    AndroidPlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
                    AndroidPlaybackState.ACTION_PLAY_FROM_SEARCH
            val stoppedState = AndroidPlaybackState.Builder()
                .setActions(idleActions)
                .setState(AndroidPlaybackState.STATE_STOPPED, 0L, 0.0f, SystemClock.elapsedRealtime())
                .setExtras(idleExtras)
                .build()
            lastPublishedPlaybackState = stoppedState
            mediaSession.setPlaybackState(stoppedState)
            if (!mediaSession.isActive) {
                mediaSession.isActive = true
            }
        } catch (_: Exception) {}
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ZuneAmp Media Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Android notification window player, lock screen playback info, and smartwatch controls"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    /**
     * Synchronizes the Android `MediaSession`, `ZuneMediaSessionService`, Lock Screen `MediaMetadata`,
     * Wear OS `PlaybackState` + browseable queue, and System Notification Window player with the
     * latest [playbackState] and [settings].
     */
    fun syncState(playbackState: PlaybackState, settings: PlaybackSettings) {
        lastPlaybackState = playbackState
        lastSettings = settings

        val track = playbackState.currentTrack
        val anySystemFeatureEnabled =
            settings.notificationPlayerEnabled ||
                settings.lockScreenInfoEnabled ||
                settings.watchControlEnabled

        if (track == null || !anySystemFeatureEnabled) {
            scheduleWidgetUpdateAsync(
                playbackState = playbackState,
                settings = settings,
                artworkBitmap = if (track != null) artworkCache.get(track.thumbUrl) else null
            )
            cancelNotificationInternal()
            attachedService?.stopForegroundSafely(removeNotification = true)
            if (!anySystemFeatureEnabled) {
                try {
                    if (mediaSession.isActive) {
                        mediaSession.isActive = false
                    }
                } catch (_: Exception) {}
            } else {
                // Keep MediaSession active in STATE_STOPPED with required Android Auto actions
                // so the car dashboard can still discover ZuneAmp and start playback with one tap.
                publishIdleAutomotiveSessionState()
            }
            lastNotifiedSignature = ""
            lastQueueSignature = ""
            lastMetadataSignature = ""
            lastExtrasSignature = ""
            _sessionSnapshot.value = _sessionSnapshot.value.copy(
                isSessionActive = anySystemFeatureEnabled,
                isServiceBound = attachedService != null || ZuneMediaSessionService.isServiceInstanceRunning,
                isNotificationPosted = false,
                isLockScreenInfoVisible = false,
                isWatchControlActive = false
            )
            return
        }

        // Ensure MediaBrowserService is started and bound to our MediaSession token only when not already active
        if (!ZuneMediaSessionService.isServiceInstanceRunning || attachedService == null) {
            ZuneMediaSessionService.ensureServiceStarted(context)
            attachedService?.attachSessionTokenSafely(mediaSession.sessionToken)
        }

        if ((playbackState.isPlaying || playbackState.isBuffering) && !_sessionSnapshot.value.hasAudioFocus) {
            requestAudioFocus()
        }

        try {
            if (!mediaSession.isActive) {
                mediaSession.isActive = true
            }
        } catch (_: Exception) {}

        val effectiveDuration = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs
        val hasCachedArtwork = track.thumbUrl.isNotBlank() && artworkCache.get(track.thumbUrl) != null
        var resolvedArtworkBitmap: Bitmap? = null
        fun getOrResolveArtwork(): Bitmap {
            val existing = resolvedArtworkBitmap
            if (existing != null) return existing
            val bmp = resolveOrGenerateArtwork(track)
            resolvedArtworkBitmap = bmp
            return bmp
        }

        // 1. Broadcast Current Track Metadata to Android System, Lock Screen & Wear OS
        val publishedTitle = if (settings.lockScreenInfoEnabled) {
            track.title.ifBlank { "Unknown Track" }
        } else {
            "ZuneAmp Playback"
        }
        val publishedArtist = if (settings.lockScreenInfoEnabled) {
            track.artist.ifBlank { "Unknown Artist" }
        } else {
            "Lock screen playback info hidden"
        }
        val publishedAlbum = if (settings.lockScreenInfoEnabled) {
            track.album.ifBlank { "ZuneAmp" }
        } else {
            "ZuneAmp"
        }
        val publishedGenre = if (settings.lockScreenInfoEnabled) {
            track.genre.ifBlank { "Music" }
        } else {
            ""
        }

        val trackMediaId = track.ratingKey.ifBlank { track.id }
        val isTrackOfflineReady = track.isLocalDevice ||
            autoBrowseSnapshot.offlineReadyTracks.any { it.ratingKey.ifBlank { it.id } == trackMediaId }

        val metadataSignature = buildString {
            append(trackMediaId)
            append('|').append(publishedTitle)
            append('|').append(publishedArtist)
            append('|').append(publishedAlbum)
            append('|').append(publishedGenre)
            append('|').append(effectiveDuration)
            append('|').append(track.trackIndex)
            append('|').append(playbackState.queue.size)
            append('|').append(track.isFavorite)
            append('|').append(track.year)
            append('|').append(settings.lockScreenInfoEnabled)
            append('|').append(track.thumbUrl)
            append('|').append(hasCachedArtwork)
            append('|').append(isTrackOfflineReady)
        }

        if (metadataSignature != lastMetadataSignature) {
            lastMetadataSignature = metadataSignature
            val artworkBitmap = getOrResolveArtwork()
            val metadataBuilder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, trackMediaId)
                .putString(MediaMetadata.METADATA_KEY_TITLE, publishedTitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, publishedTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, publishedArtist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, publishedArtist)
                .putString(MediaMetadata.METADATA_KEY_AUTHOR, publishedArtist)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, publishedArtist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, publishedAlbum)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION, publishedAlbum)
                .putString(MediaMetadata.METADATA_KEY_GENRE, publishedGenre)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, effectiveDuration)
                .putLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER, track.trackIndex.toLong().coerceAtLeast(1L))
                .putLong(MediaMetadata.METADATA_KEY_NUM_TRACKS, playbackState.queue.size.toLong().coerceAtLeast(1L))
                .putRating(MediaMetadata.METADATA_KEY_USER_RATING, Rating.newHeartRating(track.isFavorite))

            if (isTrackOfflineReady) {
                metadataBuilder.putLong(
                    ZuneMediaSessionService.EXTRA_DOWNLOAD_STATUS,
                    ZuneMediaSessionService.STATUS_DOWNLOADED
                )
            }

            if (track.year > 0 && settings.lockScreenInfoEnabled) {
                metadataBuilder.putLong(MediaMetadata.METADATA_KEY_YEAR, track.year.toLong())
            }

            if (settings.lockScreenInfoEnabled) {
                metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artworkBitmap)
                metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_ART, artworkBitmap)
                metadataBuilder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, artworkBitmap)
                if (track.thumbUrl.isNotBlank()) {
                    val safeArtUri = MediaArtworkProxyProvider
                        .registerAndBuildProxyUri(context, track.thumbUrl)
                    val safeArtUriStr = safeArtUri?.toString()
                    if (safeArtUri != null && !safeArtUriStr.isNullOrBlank()) {
                        MediaArtworkProxyProvider.grantReadPermissionToTrustedMediaHosts(
                            context = context,
                            proxyUri = safeArtUri,
                            connectedCallerPackages = attachedService?.getConnectedBrowserPackages().orEmpty()
                        )
                        metadataBuilder.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, safeArtUriStr)
                        metadataBuilder.putString(MediaMetadata.METADATA_KEY_ART_URI, safeArtUriStr)
                        metadataBuilder.putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, safeArtUriStr)
                    }
                }
            }

            try {
                mediaSession.setMetadata(metadataBuilder.build())
            } catch (_: Exception) {}
        }

        // 2. Expose Up-Next Queue & Session Extras for Wear OS and Android Auto / System Media Controls
        val activeQueueIndex = playbackState.queueIndex.coerceAtLeast(0)
        val effectiveQueue = playbackState.queue.ifEmpty { listOf(track) }
        val queueWindow = effectiveQueue.take(MAX_SESSION_QUEUE_ITEMS)
        val currentQueueSig = buildString {
            append(queueWindow.size).append(':')
            queueWindow.forEach { t -> append(t.ratingKey.ifBlank { t.id }).append(',') }
            append(settings.watchControlEnabled)
        }
        if (currentQueueSig != lastQueueSignature) {
            lastQueueSignature = currentQueueSig
            val sessionQueueItems = queueWindow.mapIndexed { idx, qTrack ->
                val descBuilder = MediaDescription.Builder()
                    .setMediaId(qTrack.ratingKey.ifBlank { qTrack.id })
                    .setTitle(qTrack.title.ifBlank { "Unknown Track" })
                    .setSubtitle(qTrack.artist.ifBlank { "Unknown Artist" })
                    .setDescription(qTrack.album.ifBlank { "ZuneAmp" })
                if (qTrack.thumbUrl.isNotBlank()) {
                    MediaArtworkProxyProvider.registerAndBuildProxyUri(context, qTrack.thumbUrl)?.let { qArtUri ->
                        MediaArtworkProxyProvider.grantReadPermissionToTrustedMediaHosts(
                            context = context,
                            proxyUri = qArtUri,
                            connectedCallerPackages = attachedService?.getConnectedBrowserPackages().orEmpty()
                        )
                        descBuilder.setIconUri(qArtUri)
                    }
                }
                MediaSession.QueueItem(descBuilder.build(), idx.toLong())
            }
            try {
                mediaSession.setQueue(sessionQueueItems)
                mediaSession.setQueueTitle("ZuneAmp Now Playing Queue")
            } catch (_: Exception) {}
            attachedService?.notifyQueueAndMetadataUpdated()
        }

        val currentExtrasSig = buildString {
            append(trackMediaId)
            append('|').append(settings.watchControlEnabled)
            append('|').append(settings.lockScreenInfoEnabled)
            append('|').append(playbackState.shuffle)
            append('|').append(playbackState.smartShuffle)
            append('|').append(playbackState.repeatMode.name)
            append('|').append(track.isFavorite)
            append('|').append(effectiveQueue.size)
            append('|').append(activeQueueIndex)
        }
        if (currentExtrasSig != lastExtrasSignature) {
            lastExtrasSignature = currentExtrasSig
            cachedSessionExtras = ZuneMediaSessionService.buildDefaultAutomotiveSessionExtras().apply {
                putString(ZuneMediaSessionService.PLAYBACK_STATE_EXTRAS_KEY_MEDIA_ID, trackMediaId)
                putBoolean(EXTRA_WEAR_OS_STATE_EXPOSED, settings.watchControlEnabled)
                putBoolean(EXTRA_LOCK_SCREEN_METADATA_ACTIVE, settings.lockScreenInfoEnabled)
                putBoolean(EXTRA_SHUFFLE_ENABLED, playbackState.shuffle)
                putBoolean(EXTRA_SMART_SHUFFLE_ENABLED, playbackState.smartShuffle)
                putString(EXTRA_REPEAT_MODE, playbackState.repeatMode.name)
                putBoolean(EXTRA_FAVORITE_STATE, track.isFavorite)
                putInt(EXTRA_QUEUE_SIZE, effectiveQueue.size)
                putInt(EXTRA_ACTIVE_QUEUE_INDEX, activeQueueIndex)
                putString(EXTRA_PLEX_CLIENT_IDENTIFIER, persistentPlexClientIdentifier)
                putString(EXTRA_PLEX_MEDIA_SESSION_ID, persistentPlexMediaSessionId)
            }
            try {
                lastPublishedSessionExtras = cachedSessionExtras
                mediaSession.setExtras(cachedSessionExtras)
            } catch (_: Exception) {}
        }

        // 3. Update MediaSession PlaybackState & Automotive/Watch Vector Custom Actions
        val sessionStateCode = when {
            playbackState.isBuffering -> AndroidPlaybackState.STATE_BUFFERING
            playbackState.isPlaying -> AndroidPlaybackState.STATE_PLAYING
            else -> AndroidPlaybackState.STATE_PAUSED
        }

        var supportedActions =
            AndroidPlaybackState.ACTION_PLAY or
                AndroidPlaybackState.ACTION_PAUSE or
                AndroidPlaybackState.ACTION_PLAY_PAUSE or
                AndroidPlaybackState.ACTION_SKIP_TO_NEXT or
                AndroidPlaybackState.ACTION_SKIP_TO_PREVIOUS or
                AndroidPlaybackState.ACTION_FAST_FORWARD or
                AndroidPlaybackState.ACTION_REWIND or
                AndroidPlaybackState.ACTION_STOP or
                AndroidPlaybackState.ACTION_PREPARE or
                AndroidPlaybackState.ACTION_PREPARE_FROM_MEDIA_ID or
                AndroidPlaybackState.ACTION_PREPARE_FROM_SEARCH or
                AndroidPlaybackState.ACTION_SKIP_TO_QUEUE_ITEM or
                AndroidPlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
                AndroidPlaybackState.ACTION_PLAY_FROM_SEARCH or
                AndroidPlaybackState.ACTION_SET_RATING

        if (settings.lockScreenInfoEnabled || settings.notificationPlayerEnabled || settings.watchControlEnabled) {
            supportedActions = supportedActions or AndroidPlaybackState.ACTION_SEEK_TO
        }

        val reportedPosMs = playbackState.positionMs.coerceAtLeast(0L)
        val reportedBufferedMs = if (playbackState.bufferedAheadMs > 0L) {
            (reportedPosMs + playbackState.bufferedAheadMs).coerceAtMost(effectiveDuration.coerceAtLeast(reportedPosMs))
        } else {
            reportedPosMs
        }
        val stateBuilder = AndroidPlaybackState.Builder()
            .setActions(supportedActions)
            .setActiveQueueItemId(activeQueueIndex.toLong())
            .setBufferedPosition(reportedBufferedMs)
            .setState(
                sessionStateCode,
                reportedPosMs,
                if (playbackState.isPlaying) 1.0f else 0.0f,
                SystemClock.elapsedRealtime()
            )

        val watchCustomActionLabels = mutableListOf<String>()
        if (settings.watchControlEnabled) {
            val shuffleLabel = when {
                playbackState.shuffle && playbackState.smartShuffle -> "Smart Shuffle: ON"
                playbackState.shuffle -> "Shuffle: ON"
                else -> "Shuffle: OFF"
            }
            val repeatLabel = "Repeat: ${playbackState.repeatMode.name}"
            val favLabel = if (track.isFavorite) "Heart: Loved" else "Heart: Add"

            val shuffleIcon = if (playbackState.shuffle) R.drawable.ic_auto_shuffle_on else R.drawable.ic_auto_shuffle_off
            val repeatIcon = when (playbackState.repeatMode) {
                RepeatMode.ONE -> R.drawable.ic_auto_repeat_one
                RepeatMode.ALL -> R.drawable.ic_auto_repeat_all
                RepeatMode.OFF -> R.drawable.ic_auto_repeat_off
            }
            val favIcon = if (track.isFavorite) R.drawable.ic_auto_heart_on else R.drawable.ic_auto_heart_off

            stateBuilder.addCustomAction(
                AndroidPlaybackState.CustomAction.Builder(
                    ACTION_WATCH_SHUFFLE,
                    shuffleLabel,
                    shuffleIcon
                ).build()
            )
            stateBuilder.addCustomAction(
                AndroidPlaybackState.CustomAction.Builder(
                    ACTION_WATCH_REPEAT,
                    repeatLabel,
                    repeatIcon
                ).build()
            )
            stateBuilder.addCustomAction(
                AndroidPlaybackState.CustomAction.Builder(
                    ACTION_WATCH_FAVORITE,
                    favLabel,
                    favIcon
                ).build()
            )
            watchCustomActionLabels.addAll(listOf(shuffleLabel, repeatLabel, favLabel))
        }

        stateBuilder.setExtras(cachedSessionExtras)

        val builtState = stateBuilder.build()
        lastPublishedPlaybackState = builtState
        try {
            mediaSession.setPlaybackState(builtState)
        } catch (_: Exception) {}

        // 4. Post or Cancel System Notification Window Player & Foreground Service state
        val isNotificationVisible = if (settings.notificationPlayerEnabled) {
            val signature = buildString {
                append(track.ratingKey.ifBlank { track.id })
                append('|').append(publishedTitle)
                append('|').append(publishedArtist)
                append('|').append(publishedAlbum)
                append('|').append(playbackState.isPlaying)
                append('|').append(playbackState.isBuffering)
                append('|').append(playbackState.shuffle)
                append('|').append(playbackState.smartShuffle)
                append('|').append(playbackState.repeatMode)
                append('|').append(track.isFavorite)
                append('|').append(settings.lockScreenInfoEnabled)
                append('|').append(settings.watchControlEnabled)
                append('|').append(hasCachedArtwork)
            }
            if (signature != lastNotifiedSignature) {
                lastNotifiedSignature = signature
                val notification = buildSystemMediaNotification(
                    track = track,
                    playbackState = playbackState,
                    settings = settings,
                    artworkBitmap = getOrResolveArtwork()
                )
                postSystemMediaNotification(
                    notification = notification,
                    keepForegroundAlive = playbackState.isPlaying || playbackState.isBuffering
                )
            }
            true
        } else {
            attachedService?.stopForegroundSafely(removeNotification = true)
            cancelNotificationInternal()
            lastNotifiedSignature = ""
            false
        }

        scheduleWidgetUpdateAsync(
            playbackState = playbackState,
            settings = settings,
            artworkBitmap = resolvedArtworkBitmap ?: artworkCache.get(track.thumbUrl)
        )

        val currentSnap = _sessionSnapshot.value
        _sessionSnapshot.value = SystemMediaSessionSnapshot(
            isSessionActive = true,
            isServiceBound = true,
            isNotificationPosted = isNotificationVisible,
            isLockScreenInfoVisible = settings.lockScreenInfoEnabled,
            isWatchControlActive = settings.watchControlEnabled,
            publishedTitle = publishedTitle,
            publishedArtist = publishedArtist,
            publishedAlbum = publishedAlbum,
            publishedGenre = publishedGenre,
            publishedDurationMs = effectiveDuration,
            publishedPositionMs = playbackState.positionMs.coerceAtLeast(0L),
            isPlaying = playbackState.isPlaying,
            shuffleEnabled = playbackState.shuffle,
            smartShuffleEnabled = playbackState.smartShuffle,
            repeatMode = playbackState.repeatMode,
            isFavorite = track.isFavorite,
            wearOsQueueCount = queueWindow.size,
            activeQueueItemId = activeQueueIndex.toLong(),
            watchCustomActions = watchCustomActionLabels,
            lastRemoteCommand = currentSnap.lastRemoteCommand,
            remoteCommandCount = currentSnap.remoteCommandCount,
            hasAudioFocus = currentSnap.hasAudioFocus,
            isAudioFocusDucked = currentSnap.isAudioFocusDucked,
            resumeOnAudioFocusGain = currentSnap.resumeOnAudioFocusGain,
            lastAudioFocusState = currentSnap.lastAudioFocusState,
            persistentPlexClientId = persistentPlexClientIdentifier,
            persistentPlexSessionId = persistentPlexMediaSessionId
        )
    }

    /**
     * Builds the browseable `MediaBrowser.MediaItem` list for `ZuneMediaSessionService.onLoadChildren`
     * honoring Automotive App UI root constraints (tab count cap & supported flags).
     */
    fun buildBrowserMediaItems(
        parentId: String,
        constraints: AutoRootConstraints = AutoRootConstraints()
    ): List<MediaBrowser.MediaItem> {
        val merged = mergedAutoBrowseSnapshot()
        val nodes = AndroidAutoBrowseTree.buildChildren(parentId, merged, constraints)
        if (nodes.isNotEmpty()) {
            return nodes.map { node -> ZuneMediaSessionService.buildAutoMediaItem(node, context) }
        }
        val state = lastPlaybackState
        val tracksToExpose = when (parentId) {
            ZuneMediaSessionService.MEDIA_RECENT_ROOT_ID -> listOfNotNull(state.currentTrack)
            ZuneMediaSessionService.MEDIA_QUEUE_ROOT_ID -> state.queue.ifEmpty { listOfNotNull(state.currentTrack) }
            else -> emptyList()
        }
        return tracksToExpose.take(MAX_SESSION_QUEUE_ITEMS).mapIndexed { index, trk ->
            ZuneMediaSessionService.buildMediaItem(
                mediaId = trk.ratingKey.ifBlank { trk.id },
                title = trk.title,
                artist = trk.artist,
                album = trk.album,
                thumbUrl = trk.thumbUrl,
                durationMs = trk.durationMs,
                queueIndex = index,
                isFavorite = trk.isFavorite,
                context = context
            )
        }
    }

    fun findBrowserMediaItem(mediaId: String): MediaBrowser.MediaItem? {
        val merged = mergedAutoBrowseSnapshot()
        val node = AndroidAutoBrowseTree.findNodeById(mediaId, merged) ?: return null
        return ZuneMediaSessionService.buildAutoMediaItem(node, context)
    }

    fun searchBrowserMediaItems(query: String): List<MediaBrowser.MediaItem> {
        val merged = mergedAutoBrowseSnapshot()
        val nodes = AndroidAutoBrowseTree.searchNodes(query, merged)
        return nodes.map { node -> ZuneMediaSessionService.buildAutoMediaItem(node, context) }
    }

    private fun buildSystemMediaNotification(
        track: Track,
        playbackState: PlaybackState,
        settings: PlaybackSettings,
        artworkBitmap: Bitmap
    ): Notification {
        ensureNotificationChannel()

        val contentIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            100,
            contentIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevAction = Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_media_previous),
            "Previous",
            createBroadcastPendingIntent(MediaNotificationActionReceiver.ACTION_PREVIOUS, 101)
        ).build()

        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(
                context,
                if (playbackState.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            ),
            if (playbackState.isPlaying) "Pause" else "Play",
            createBroadcastPendingIntent(MediaNotificationActionReceiver.ACTION_PLAY_PAUSE, 102)
        ).build()

        val nextAction = Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_media_next),
            "Next",
            createBroadcastPendingIntent(MediaNotificationActionReceiver.ACTION_NEXT, 103)
        ).build()

        val shuffleAction = Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_menu_sort_by_size),
            if (playbackState.shuffle) "Shuffle On" else "Shuffle Off",
            createBroadcastPendingIntent(MediaNotificationActionReceiver.ACTION_SHUFFLE, 104)
        ).build()

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel),
            "Close",
            createBroadcastPendingIntent(MediaNotificationActionReceiver.ACTION_STOP, 105)
        ).build()

        val mediaStyle = Notification.MediaStyle()
            .setMediaSession(mediaSession.sessionToken)
            .setShowActionsInCompactView(0, 1, 2)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val visibility = if (settings.lockScreenInfoEnabled) {
            Notification.VISIBILITY_PUBLIC
        } else {
            Notification.VISIBILITY_SECRET
        }

        return builder
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setLargeIcon(artworkBitmap)
            .setContentTitle(track.title.ifBlank { "Unknown Track" })
            .setContentText(track.artist.ifBlank { "Unknown Artist" })
            .setSubText(track.album.ifBlank { "ZuneAmp" })
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(createBroadcastPendingIntent(MediaNotificationActionReceiver.ACTION_STOP, 106))
            .setVisibility(visibility)
            .setOngoing(playbackState.isPlaying || playbackState.isBuffering)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setColor(0xFFEC008C.toInt())
            .setStyle(mediaStyle)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(shuffleAction)
            .addAction(stopAction)
            .build()
    }

    private fun postSystemMediaNotification(notification: Notification, keepForegroundAlive: Boolean) {
        attachedService?.promoteOrUpdateForeground(NOTIFICATION_ID, notification, keepForegroundAlive)
        if (!keepForegroundAlive) {
            attachedService?.stopForegroundSafely(removeNotification = false)
        }
        try {
            notificationManager?.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission may not be granted yet on Android 13+; snapshot still tracks state
        } catch (_: Exception) {}
    }

    private fun createBroadcastPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MediaNotificationActionReceiver::class.java).apply {
            this.action = action
            setPackage(context.packageName)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelNotificationInternal() {
        try {
            notificationManager?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
    }

    /**
     * Resolves cached album artwork or generates a crisp Zune HD Metro album artwork Bitmap
     * for the Lock Screen, Notification Window, and Smartwatch display, while fetching remote
     * artwork asynchronously when a valid `thumbUrl` is available.
     */
    private fun resolveOrGenerateArtwork(track: Track): Bitmap {
        val thumbUrl = track.thumbUrl.trim()
        if (thumbUrl.isNotEmpty()) {
            artworkCache.get(thumbUrl)?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { return it }
            if (thumbUrl.startsWith("http://") || thumbUrl.startsWith("https://")) {
                fetchRemoteArtworkAsync(thumbUrl)
            }
        }
        val fallbackKey = "zune_fallback:${track.album.ifBlank { track.title }}:${track.artist}"
        artworkCache.get(fallbackKey)?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { return it }
        val generated = generateZuneMetroArtworkBitmap(track.title, track.artist, track.album)
        artworkCache.put(fallbackKey, generated)
        return generated
    }

    private fun fetchRemoteArtworkAsync(thumbUrl: String) {
        if (artworkLoadJob?.isActive == true) return
        val cleanUrl = thumbUrl.trim()
        if (cleanUrl.isBlank()) return
        artworkLoadJob = scope.launch(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(cleanUrl).build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val body = response.body ?: return@use
                    val contentLen = body.contentLength()
                    if (contentLen > 16L * 1024L * 1024L) return@use
                    val bytes = body.bytes()
                    if (bytes.isEmpty() || bytes.size > 16 * 1024 * 1024) return@use
                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                    val outW = boundsOpts.outWidth
                    val outH = boundsOpts.outHeight
                    if (outW <= 0 || outH <= 0 || outW > 16384 || outH > 16384) return@use
                    var sampleSize = 1
                    val targetDim = 256
                    if (outH > targetDim || outW > targetDim) {
                        val halfHeight = outH / 2
                        val halfWidth = outW / 2
                        while ((halfHeight / sampleSize) >= targetDim && (halfWidth / sampleSize) >= targetDim) {
                            sampleSize *= 2
                        }
                    }
                    val decodeOpts = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.RGB_565
                    }
                    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                        ?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
                        ?: return@use
                    artworkCache.put(cleanUrl, decoded)
                    launch(Dispatchers.Main) {
                        lastNotifiedSignature = ""
                        syncState(lastPlaybackState, lastSettings)
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    private fun generateZuneMetroArtworkBitmap(
        title: String,
        artist: String,
        album: String
    ): Bitmap {
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f,
            0f,
            size.toFloat(),
            size.toFloat(),
            intArrayOf(0xFF1A1025.toInt(), 0xFFEC008C.toInt(), 0xFFFF5500.toInt()),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 28f
            isFakeBoldText = true
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDDFFFFFF.toInt()
            textSize = 18f
        }
        val cleanAlbum = album.ifBlank { title }.take(16).lowercase()
        val cleanArtist = artist.ifBlank { "zuneamp" }.take(20).uppercase()
        canvas.drawText(cleanArtist, 20f, 190f, subPaint)
        canvas.drawText(cleanAlbum, 20f, 224f, textPaint)
        return bitmap
    }

    /**
     * Requests system `AUDIOFOCUS_GAIN` for music playback through the bound [ZuneMediaSessionService]
     * (or directly via [AudioManager] if the service has not attached yet).
     */
    fun requestAudioFocus(): Boolean {
        val service = attachedService
        if (service != null) {
            // If we previously acquired focus via the local fallback AudioFocusRequest before
            // ZuneMediaSessionService finished attaching, abandon that local request FIRST while
            // suppressing fallbackAudioFocusChangeListener so Android AudioManager does NOT fire
            // a self-inflicted AUDIOFOCUS_LOSS that pauses the very track we just started!
            val am = audioManager
            val hadLocalRequest = localAudioFocusRequest != null || (!activeFocusOwnerIsService && localHasAudioFocus)
            isHandingOffAudioFocusToService = true
            activeFocusOwnerIsService = true
            if (hadLocalRequest && am != null) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        localAudioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                    } else {
                        @Suppress("DEPRECATION")
                        am.abandonAudioFocus(fallbackAudioFocusChangeListener)
                    }
                } catch (_: Exception) {}
                localAudioFocusRequest = null
            }
            val granted = try {
                service.requestPlaybackAudioFocus()
            } finally {
                isHandingOffAudioFocusToService = false
            }
            localHasAudioFocus = granted
            localIsDucked = false
            localResumeOnFocusGain = false
            _sessionSnapshot.value = _sessionSnapshot.value.copy(
                hasAudioFocus = granted,
                isAudioFocusDucked = false,
                resumeOnAudioFocusGain = false,
                lastAudioFocusState = if (granted) "AUDIOFOCUS_GAIN" else "AUDIOFOCUS_REQUEST_FAILED"
            )
            return granted
        }

        val am = audioManager
        if (am == null) {
            activeFocusOwnerIsService = false
            localHasAudioFocus = true
            _sessionSnapshot.value = _sessionSnapshot.value.copy(
                hasAudioFocus = true,
                isAudioFocusDucked = false,
                resumeOnAudioFocusGain = false,
                lastAudioFocusState = "AUDIOFOCUS_GAIN"
            )
            return true
        }

        // Short-circuit if we already hold local audio focus on this fallback listener
        if (!activeFocusOwnerIsService && localHasAudioFocus && localAudioFocusRequest != null) {
            return true
        }

        return try {
            activeFocusOwnerIsService = false
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = localAudioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(playbackAudioAttributes)
                    .setAcceptsDelayedFocusGain(true)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(fallbackAudioFocusChangeListener)
                    .build()
                    .also { localAudioFocusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    fallbackAudioFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
            val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ||
                result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
            localHasAudioFocus = granted
            localIsDucked = false
            localResumeOnFocusGain = false
            onDuckVolume?.invoke(false)
            _sessionSnapshot.value = _sessionSnapshot.value.copy(
                hasAudioFocus = granted,
                isAudioFocusDucked = false,
                resumeOnAudioFocusGain = false,
                lastAudioFocusState = if (granted) "AUDIOFOCUS_GAIN" else "AUDIOFOCUS_REQUEST_FAILED"
            )
            granted
        } catch (_: Exception) {
            localHasAudioFocus = true
            true
        }
    }

    /**
     * Abandons audio focus when playback stops or the session is dismissed.
     */
    fun abandonAudioFocus() {
        localHasAudioFocus = false
        localIsDucked = false
        localResumeOnFocusGain = false
        activeFocusOwnerIsService = false
        isHandingOffAudioFocusToService = false
        onDuckVolume?.invoke(false)
        attachedService?.abandonPlaybackAudioFocus()
        val am = audioManager
        if (am != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    localAudioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                    localAudioFocusRequest = null
                } else {
                    @Suppress("DEPRECATION")
                    am.abandonAudioFocus(fallbackAudioFocusChangeListener)
                }
            } catch (_: Exception) {}
        }
        _sessionSnapshot.value = _sessionSnapshot.value.copy(
            hasAudioFocus = false,
            isAudioFocusDucked = false,
            resumeOnAudioFocusGain = false,
            lastAudioFocusState = "ABANDONED"
        )
    }

    /**
     * Entry point for handling system audio focus transitions (`AUDIOFOCUS_GAIN`, `AUDIOFOCUS_LOSS`,
     * `AUDIOFOCUS_LOSS_TRANSIENT`, `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK`).
     */
    fun handleAudioFocusChange(focusChange: Int) {
        val service = attachedService
        if (service != null) {
            service.handleAudioFocusChange(focusChange)
        } else {
            handleDirectAudioFocusChange(focusChange)
        }
    }

    private fun handleDirectAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                val shouldResume = localResumeOnFocusGain
                val wasDucked = localIsDucked
                localHasAudioFocus = true
                localIsDucked = false
                localResumeOnFocusGain = false
                onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = true,
                    isDucked = false,
                    shouldResume = shouldResume,
                    wasDucked = wasDucked
                )
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                localHasAudioFocus = false
                localIsDucked = false
                localResumeOnFocusGain = false
                onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = false,
                    isDucked = false,
                    shouldResume = false,
                    wasDucked = false
                )
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val wasPlaying = isCurrentlyPlayingOrBuffering()
                localHasAudioFocus = false
                localIsDucked = false
                localResumeOnFocusGain = wasPlaying
                onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = false,
                    isDucked = false,
                    shouldResume = wasPlaying,
                    wasDucked = false
                )
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                localIsDucked = true
                onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = localHasAudioFocus,
                    isDucked = true,
                    shouldResume = false,
                    wasDucked = true
                )
            }
        }
    }

    /**
     * Invoked by [ZuneMediaSessionService] (or fallback focus listener) when Android audio focus changes.
     */
    fun onServiceAudioFocusChanged(
        focusChange: Int,
        hasFocus: Boolean,
        isDucked: Boolean,
        shouldResume: Boolean,
        wasDucked: Boolean
    ) {
        localHasAudioFocus = hasFocus
        localIsDucked = isDucked
        localResumeOnFocusGain = if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) shouldResume else false

        val focusLabel = when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> "AUDIOFOCUS_GAIN"
            AudioManager.AUDIOFOCUS_LOSS -> "AUDIOFOCUS_LOSS"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> "AUDIOFOCUS_LOSS_TRANSIENT"
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> "AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK"
            else -> "AUDIOFOCUS_$focusChange"
        }

        _sessionSnapshot.value = _sessionSnapshot.value.copy(
            hasAudioFocus = hasFocus,
            isAudioFocusDucked = isDucked,
            resumeOnAudioFocusGain = localResumeOnFocusGain,
            lastAudioFocusState = focusLabel
        )

        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                onDuckVolume?.invoke(false)
                if (shouldResume && !lastPlaybackState.isPlaying) {
                    recordRemoteCommand("AudioFocus: Gain (Auto-Resume)")
                    onPlay.invoke()
                } else if (wasDucked) {
                    recordRemoteCommand("AudioFocus: Gain (Restore Volume)")
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                onDuckVolume?.invoke(false)
                recordRemoteCommand("AudioFocus: Loss (Paused)")
                if (isCurrentlyPlayingOrBuffering()) {
                    onPause.invoke()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                onDuckVolume?.invoke(false)
                recordRemoteCommand("AudioFocus: Transient Loss (Paused)")
                if (isCurrentlyPlayingOrBuffering()) {
                    onPause.invoke()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                recordRemoteCommand("AudioFocus: Ducking Volume")
                onDuckVolume?.invoke(true)
            }
        }
    }

    fun isCurrentlyPlayingOrBuffering(): Boolean {
        return lastPlaybackState.isPlaying || lastPlaybackState.isBuffering
    }

    /**
     * Pauses playback immediately when Bluetooth earphones or wired headphones disconnect
     * (`AudioManager.ACTION_AUDIO_BECOMING_NOISY` or Bluetooth A2DP/Headset disconnect).
     */
    fun handleBecomingNoisy(reason: String = "ACTION_AUDIO_BECOMING_NOISY") {
        localResumeOnFocusGain = false
        attachedService?.clearResumeOnAudioFocusGain()
        recordRemoteCommand("Audio Becoming Noisy: Paused ($reason)")
        if (isCurrentlyPlayingOrBuffering()) {
            onPause.invoke()
        }
    }

    /**
     * Handles actions coming from `MediaNotificationActionReceiver`, Watch remote buttons,
     * Bluetooth AVRCP controls, or Lock Screen transport controls.
     */
    fun handleBroadcastOrWatchAction(action: String) {
        when (action) {
            MediaNotificationActionReceiver.ACTION_PLAY -> {
                requestAudioFocus()
                recordRemoteCommand("Bluetooth/Notification: Play")
                onPlay.invoke()
            }
            MediaNotificationActionReceiver.ACTION_PAUSE -> {
                localResumeOnFocusGain = false
                attachedService?.clearResumeOnAudioFocusGain()
                recordRemoteCommand("Bluetooth/Notification: Pause")
                onPause.invoke()
            }
            MediaNotificationActionReceiver.ACTION_PLAY_PAUSE -> {
                if (!isCurrentlyPlayingOrBuffering()) {
                    requestAudioFocus()
                } else {
                    localResumeOnFocusGain = false
                    attachedService?.clearResumeOnAudioFocusGain()
                }
                recordRemoteCommand("Notification/Watch: Play/Pause")
                onPlayPauseToggle.invoke()
            }
            MediaNotificationActionReceiver.ACTION_NEXT -> {
                requestAudioFocus()
                recordRemoteCommand("Notification/Watch: Next")
                onSkipNext.invoke()
            }
            MediaNotificationActionReceiver.ACTION_PREVIOUS -> {
                requestAudioFocus()
                recordRemoteCommand("Notification/Watch: Previous")
                onSkipPrevious.invoke()
            }
            MediaNotificationActionReceiver.ACTION_FAST_FORWARD -> {
                sessionCallback.onFastForward()
            }
            MediaNotificationActionReceiver.ACTION_REWIND -> {
                sessionCallback.onRewind()
            }
            MediaNotificationActionReceiver.ACTION_SHUFFLE, ACTION_WATCH_SHUFFLE -> {
                recordRemoteCommand("Watch/Notification: Shuffle")
                onToggleShuffle.invoke()
            }
            MediaNotificationActionReceiver.ACTION_REPEAT, ACTION_WATCH_REPEAT -> {
                recordRemoteCommand("Watch: Repeat Mode")
                onToggleRepeat.invoke()
            }
            MediaNotificationActionReceiver.ACTION_FAVORITE, ACTION_WATCH_FAVORITE -> {
                recordRemoteCommand("Watch: Favorite Heart")
                onToggleFavorite.invoke()
            }
            MediaNotificationActionReceiver.ACTION_STOP -> {
                abandonAudioFocus()
                recordRemoteCommand("Notification: Close Player")
                onStopPlayback.invoke()
            }
        }
    }

    private fun recordRemoteCommand(commandLabel: String) {
        _sessionSnapshot.value = _sessionSnapshot.value.copy(
            lastRemoteCommand = commandLabel,
            remoteCommandCount = _sessionSnapshot.value.remoteCommandCount + 1
        )
    }

    private fun scheduleWidgetUpdateAsync(
        playbackState: PlaybackState,
        settings: PlaybackSettings,
        artworkBitmap: Bitmap?
    ) {
        widgetUpdateJob?.cancel()
        widgetUpdateJob = scope.launch(Dispatchers.IO) {
            runCatching {
                if (!com.example.widget.ZuneWidgetStateStore.hasInstalledWidgets(context)) {
                    return@launch
                }
                com.example.widget.ZuneWidgetStateStore.updateFromPlayback(
                    context = context,
                    playbackState = playbackState,
                    settings = settings,
                    artworkBitmap = artworkBitmap
                )
            }
        }
    }

    fun release() {
        artworkLoadJob?.cancel()
        widgetUpdateJob?.cancel()
        scope.coroutineContext[Job]?.cancel()
        artworkCache.evictAll()
        abandonAudioFocus()
        attachedService?.stopForegroundSafely(removeNotification = true)
        cancelNotificationInternal()
        try {
            mediaSession.isActive = false
            if (activeControllerInstance === this) {
                mediaSession.setCallback(null)
            }
        } catch (_: Exception) {}
        if (activeControllerInstance === this) {
            activeControllerInstance = null
        }
        com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
            this,
            "SystemMediaSessionController released"
        )
    }

    companion object {
        const val CHANNEL_ID = "zune_media_playback_channel"
        const val NOTIFICATION_ID = 4042
        const val SESSION_TAG = "ZuneAmpMediaSession"
        const val MAX_SESSION_QUEUE_ITEMS = 50
        const val FAST_FORWARD_STEP_MS = 10_000L
        const val REWIND_STEP_MS = 10_000L

        const val ACTION_WATCH_SHUFFLE = "com.example.watch.ACTION_SHUFFLE"
        const val ACTION_WATCH_REPEAT = "com.example.watch.ACTION_REPEAT"
        const val ACTION_WATCH_FAVORITE = "com.example.watch.ACTION_FAVORITE"

        const val EXTRA_WEAR_OS_STATE_EXPOSED = "com.example.wearos.STATE_EXPOSED"
        const val EXTRA_LOCK_SCREEN_METADATA_ACTIVE = "com.example.lockscreen.METADATA_ACTIVE"
        const val EXTRA_SHUFFLE_ENABLED = "com.example.wearos.SHUFFLE_ENABLED"
        const val EXTRA_SMART_SHUFFLE_ENABLED = "com.example.wearos.SMART_SHUFFLE_ENABLED"
        const val EXTRA_REPEAT_MODE = "com.example.wearos.REPEAT_MODE"
        const val EXTRA_FAVORITE_STATE = "com.example.wearos.FAVORITE_STATE"
        const val EXTRA_QUEUE_SIZE = "com.example.wearos.QUEUE_SIZE"
        const val EXTRA_ACTIVE_QUEUE_INDEX = "com.example.wearos.ACTIVE_QUEUE_INDEX"
        const val EXTRA_PLEX_CLIENT_IDENTIFIER = "com.example.plex.CLIENT_IDENTIFIER"
        const val EXTRA_PLEX_MEDIA_SESSION_ID = "com.example.plex.MEDIA_SESSION_ID"

        @Volatile
        private var activeControllerInstance: SystemMediaSessionController? = null

        @Volatile
        private var attachedService: ZuneMediaSessionService? = null

        @Volatile
        private var persistentMediaSessionInstance: MediaSession? = null

        @Volatile
        private var sharedArtworkHttpClient: OkHttpClient? = null

        @Synchronized
        fun getSharedArtworkHttpClient(): OkHttpClient {
            val existing = sharedArtworkHttpClient
            if (existing != null) return existing
            return com.example.data.remote.ZuneHttpClientProvider.plexClientBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
                .also { sharedArtworkHttpClient = it }
        }

        /**
         * Returns the single persistent [MediaSession] instance for the application process.
         * Prevents creating duplicate Android MediaSessions or re-negotiating session tokens
         * across service and controller lifecycles.
         */
        @Synchronized
        fun getOrCreatePersistentMediaSession(context: Context): MediaSession {
            val existing = persistentMediaSessionInstance
            if (existing != null) {
                return existing
            }
            val appCtx = context.applicationContext ?: context
            val audioAttrs = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .build()
            val session = MediaSession(appCtx, SESSION_TAG)
            configurePersistentMediaSession(appCtx, session, audioAttrs, activeControllerInstance?.sessionCallback)
            persistentMediaSessionInstance = session
            return session
        }

        private fun configurePersistentMediaSession(
            context: Context,
            session: MediaSession,
            audioAttributes: AudioAttributes,
            callback: MediaSession.Callback?
        ) {
            if (callback != null) {
                try {
                    session.setCallback(callback)
                } catch (_: Exception) {}
            }
            try {
                session.setPlaybackToLocal(audioAttributes)
            } catch (_: Exception) {}
            try {
                val mediaButtonIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
                    setClass(context, MediaNotificationActionReceiver::class.java)
                    setPackage(context.packageName)
                }
                val mediaButtonPi = PendingIntent.getBroadcast(
                    context,
                    199,
                    mediaButtonIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                session.setMediaButtonReceiver(mediaButtonPi)
            } catch (_: Exception) {}
            try {
                session.setRatingType(Rating.RATING_HEART)
            } catch (_: Exception) {}
            try {
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val sessionActivityPi = PendingIntent.getActivity(
                    context,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                session.setSessionActivity(sessionActivityPi)
            } catch (_: Exception) {}
        }

        fun getActiveController(): SystemMediaSessionController? = activeControllerInstance

        fun attachMediaService(service: ZuneMediaSessionService) {
            attachedService = service
            val session = activeControllerInstance?.mediaSession
                ?: getOrCreatePersistentMediaSession(service)
            service.attachSessionTokenSafely(session.sessionToken)
        }

        fun detachMediaService(service: ZuneMediaSessionService) {
            if (attachedService === service) {
                attachedService = null
            }
        }

        fun dispatchBroadcastAction(action: String): Boolean {
            val controller = activeControllerInstance ?: return false
            controller.handleBroadcastOrWatchAction(action)
            return true
        }

        fun dispatchMediaButtonIntent(context: Context?, intent: Intent): Boolean {
            if (context != null) {
                ZuneMediaSessionService.ensureServiceStarted(context)
            }
            val controller = activeControllerInstance ?: return false
            return controller.sessionCallback.onMediaButtonEvent(intent)
        }

        fun dispatchBecomingNoisy(reason: String = "ACTION_AUDIO_BECOMING_NOISY") {
            activeControllerInstance?.handleBecomingNoisy(reason)
        }
    }
}
