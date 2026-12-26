package com.example.data.player

import android.app.Notification
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
import android.util.Log
import com.example.data.local.AppDatabase
import com.example.data.local.PlexServerStorage
import com.example.data.local.SmartLibraryWarmStartCache
import com.example.data.storage.ZuneStorageManager
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Android `MediaBrowserService` (`mediaPlayback` foreground service type) that manages:
 * 1. **System MediaSession & Token Broadcasting**: Exposes `MediaMetadata`, transport controls,
 *    and browseable queue / `PlaybackState` to the Android system, Lock Screen, Bluetooth AVRCP,
 *    Android Auto, and Wear OS devices — including cold-start car connections when `MainActivity`
 *    is not open.
 * 2. **Audio Focus Lifecycle Management**: Requests and manages `AudioManager.AUDIOFOCUS_GAIN`
 *    with `USAGE_MEDIA` and `CONTENT_TYPE_MUSIC`, handling `AUDIOFOCUS_GAIN` (transient resume &
 *    unducking), `AUDIOFOCUS_LOSS` (permanent pause), `AUDIOFOCUS_LOSS_TRANSIENT` (pause & flag
 *    for automatic resume after calls/assistants), and `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK`.
 * 3. **Bluetooth & External Device Playback Commands**: Handles `Intent.ACTION_MEDIA_BUTTON`
 *    key events (Play, Pause, Play/Pause, Headset Hook, Next, Previous, Fast-Forward, Rewind, Stop)
 *    and `AudioManager.ACTION_AUDIO_BECOMING_NOISY` / Bluetooth A2DP sink disconnects.
 */
class ZuneMediaSessionService : MediaBrowserService() {

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var noisyReceiverRegistered: Boolean = false

    @Volatile
    private var coldStartPlayerManager: MusicPlayerManager? = null

    @Volatile
    private var cachedColdStartSnapshot: AutoBrowseSnapshot? = null

    private val clientRootConstraints = ConcurrentHashMap<String, AutoRootConstraints>()

    val playbackAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .build()

    val persistentMediaSession: MediaSession
        get() = SystemMediaSessionController.getOrCreatePersistentMediaSession(this)

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        handleAudioFocusChange(focusChange)
    }

    private val becomingNoisyAndBluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    PlaybackDiagnosticsLog.record(
                        DiagnosticCategory.BLUETOOTH,
                        "System AUDIO_BECOMING_NOISY received; pausing to protect speaker"
                    )
                    handleBecomingNoisy("ACTION_AUDIO_BECOMING_NOISY")
                }
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(
                        BluetoothProfile.EXTRA_STATE,
                        BluetoothProfile.STATE_DISCONNECTED
                    )
                    val prevState = intent.getIntExtra(
                        BluetoothProfile.EXTRA_PREVIOUS_STATE,
                        BluetoothProfile.STATE_DISCONNECTED
                    )
                    val stillHasExternalSink = hasActiveExternalMediaOutputSink()
                    val shouldPause = shouldPauseOnBluetoothProfileBroadcast(
                        action = action,
                        newState = state,
                        previousState = prevState,
                        hasOtherActiveExternalMediaSink = stillHasExternalSink
                    )
                    if (shouldPause) {
                        PlaybackDiagnosticsLog.record(
                            DiagnosticCategory.BLUETOOTH,
                            "Bluetooth A2DP sink disconnected (no other external audio sink); pausing"
                        )
                        handleBecomingNoisy("BLUETOOTH_A2DP_DISCONNECTED")
                    } else if (state == BluetoothProfile.STATE_CONNECTED) {
                        PlaybackDiagnosticsLog.record(
                            DiagnosticCategory.BLUETOOTH,
                            "Bluetooth A2DP audio sink connected"
                        )
                    } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                        PlaybackDiagnosticsLog.record(
                            DiagnosticCategory.BLUETOOTH,
                            "Ignored secondary Bluetooth A2DP disconnect (another external audio sink remains active)"
                        )
                    }
                }
                Intent.ACTION_MEDIA_BUTTON -> {
                    handleMediaButtonIntent(intent)
                }
            }
        }
    }

    /**
     * Checks via zero-permission `AudioManager.getDevices(GET_DEVICES_OUTPUTS)` whether an
     * external media output sink (Car A2DP, BLE Audio, wired headphones, USB DAC) is still active.
     * Prevents secondary Bluetooth device disconnects (e.g., earbuds/watch) from pausing Car Audio.
     */
    private fun hasActiveExternalMediaOutputSink(): Boolean {
        val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager).also {
            audioManager = it
        } ?: return false
        return try {
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            devices.any { info ->
                when (info.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_USB_DEVICE,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_USB_ACCESSORY,
                    AudioDeviceInfo.TYPE_AUX_LINE,
                    AudioDeviceInfo.TYPE_HDMI,
                    AudioDeviceInfo.TYPE_LINE_ANALOG,
                    AudioDeviceInfo.TYPE_LINE_DIGITAL -> true
                    else -> {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            info.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                                info.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                        } else {
                            false
                        }
                    }
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    override fun onCreate() {
        super.onCreate()
        isServiceInstanceRunning = true
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        // Always bind to the single persistent MediaSession instance across the entire process
        val singleSession = SystemMediaSessionController.getOrCreatePersistentMediaSession(this)
        attachSessionTokenSafely(singleSession.sessionToken)
        registerBecomingNoisyReceiverIfNeeded()
        SystemMediaSessionController.attachMediaService(this)

        if (SystemMediaSessionController.getActiveController() == null) {
            installColdStartSessionDefaults(singleSession)
        }
    }

    /**
     * Configures a ready MediaSession callback + initial PlaybackState + Automotive slot-reservation
     * extras when Android Auto binds to `ZuneMediaSessionService` cold while `MainActivity` is not running.
     */
    private fun installColdStartSessionDefaults(session: MediaSession) {
        try {
            session.setCallback(coldStartSessionCallback)
            session.setExtras(buildDefaultAutomotiveSessionExtras())
            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_PREPARE or
                PlaybackState.ACTION_PREPARE_FROM_MEDIA_ID or
                PlaybackState.ACTION_PREPARE_FROM_SEARCH or
                PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
                PlaybackState.ACTION_PLAY_FROM_SEARCH
            val idleState = PlaybackState.Builder()
                .setActions(actions)
                .setState(PlaybackState.STATE_STOPPED, 0L, 0.0f)
                .build()
            session.setPlaybackState(idleState)
            session.isActive = true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to install cold-start MediaSession defaults", e)
        }
    }

    private val coldStartSessionCallback = object : MediaSession.Callback() {
        override fun onPrepare() {
            serviceScope.launch { loadColdStartBrowseSnapshot(forceRefresh = false) }
        }

        override fun onPrepareFromMediaId(mediaId: String?, extras: Bundle?) {
            serviceScope.launch { loadColdStartBrowseSnapshot(forceRefresh = false) }
        }

        override fun onPrepareFromSearch(query: String?, extras: Bundle?) {
            serviceScope.launch { loadColdStartBrowseSnapshot(forceRefresh = false) }
        }

        override fun onPlay() {
            launchColdStartPlayback { player, snapshot ->
                val targetQueue = snapshot.offlineReadyTracks
                    .ifEmpty { snapshot.recentlyAddedTracks }
                    .ifEmpty { snapshot.allTracks }
                val first = targetQueue.firstOrNull() ?: return@launchColdStartPlayback
                player.playTrack(first, targetQueue)
            }
        }

        override fun onPause() {
            coldStartPlayerManager?.togglePlayPause()
        }

        override fun onStop() {
            coldStartPlayerManager?.stopAndDismissSession()
            abandonPlaybackAudioFocus()
        }

        override fun onSkipToNext() {
            coldStartPlayerManager?.playNext()
        }

        override fun onSkipToPrevious() {
            coldStartPlayerManager?.playPrevious()
        }

        override fun onSeekTo(pos: Long) {
            coldStartPlayerManager?.seekTo(pos.coerceAtLeast(0L))
        }

        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
            val id = mediaId?.trim().orEmpty()
            if (id.isEmpty()) {
                onPlay()
                return
            }
            launchColdStartPlayback { player, snapshot ->
                val resolved = AndroidAutoBrowseTree.resolvePlayRequest(id, snapshot)
                if (resolved != null) {
                    player.playTrack(resolved.startTrack, resolved.queue)
                } else {
                    val fallbackPool = snapshot.offlineReadyTracks.ifEmpty { snapshot.allTracks }
                    fallbackPool.firstOrNull()?.let { player.playTrack(it, fallbackPool) }
                }
            }
        }

        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            val q = query?.trim().orEmpty()
            launchColdStartPlayback { player, snapshot ->
                val nodes = AndroidAutoBrowseTree.searchNodes(q, snapshot, maxResults = 1)
                val firstNode = nodes.firstOrNull()
                val resolved = firstNode?.let { AndroidAutoBrowseTree.resolvePlayRequest(it.mediaId, snapshot) }
                if (resolved != null) {
                    player.playTrack(resolved.startTrack, resolved.queue)
                } else {
                    val fallbackPool = snapshot.offlineReadyTracks.ifEmpty { snapshot.allTracks }
                    fallbackPool.firstOrNull()?.let { player.playTrack(it, fallbackPool) }
                }
            }
        }
    }

    private fun launchColdStartPlayback(onReady: (MusicPlayerManager, AutoBrowseSnapshot) -> Unit) {
        serviceScope.launch {
            val snapshot = loadColdStartBrowseSnapshot(forceRefresh = false)
            val existingController = SystemMediaSessionController.getActiveController()
            if (existingController != null) {
                // MainActivity / ZuneViewModel attached while we were loading
                return@launch
            }
            val appCtx = applicationContext
            val serverStorage = runCatching { PlexServerStorage(appCtx) }.getOrNull()
            val server = runCatching { serverStorage?.getActiveServer() }.getOrNull()
            val candidateUrls = if (server != null && serverStorage != null) {
                runCatching { serverStorage.getCandidateUrls(server.id) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                val player = coldStartPlayerManager ?: MusicPlayerManager(appCtx).also {
                    coldStartPlayerManager = it
                }
                if (server != null && server.serverUrl.isNotBlank()) {
                    player.updateActiveServer(
                        serverUrl = server.serverUrl,
                        token = server.token,
                        candidates = candidateUrls
                    )
                }
                if (snapshot.allTracks.isNotEmpty() || snapshot.offlineReadyTracks.isNotEmpty()) {
                    val catalog = (snapshot.offlineReadyTracks + snapshot.allTracks)
                        .distinctBy { it.ratingKey.ifBlank { it.id } }
                    player.updateLibraryCatalog(catalog, forceReplace = true)
                }
                player.updateAutoBrowseCatalog(snapshot)
                onReady(player, snapshot)
            }
        }
    }

    fun attachSessionTokenSafely(token: MediaSession.Token) {
        try {
            if (sessionToken != token) {
                setSessionToken(token)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Session token already bound or updated", e)
        }
    }

    private fun registerBecomingNoisyReceiverIfNeeded() {
        if (noisyReceiverRegistered) return
        try {
            val filter = IntentFilter().apply {
                addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                // Only monitor A2DP media profile — NEVER BluetoothHeadset (HFP/SCO phone profile),
                // because car head units routinely cycle HFP/SCO during handshake & nav prompts.
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(
                    becomingNoisyAndBluetoothReceiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED
                )
            } else {
                registerReceiver(becomingNoisyAndBluetoothReceiver, filter)
            }
            noisyReceiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register becoming noisy receiver", e)
        }
    }

    private fun unregisterBecomingNoisyReceiverSafely() {
        if (!noisyReceiverRegistered) return
        try {
            unregisterReceiver(becomingNoisyAndBluetoothReceiver)
        } catch (_: Exception) {}
        noisyReceiverRegistered = false
    }

    /**
     * Requests system `AUDIOFOCUS_GAIN` for media playback on `USAGE_MEDIA` / `CONTENT_TYPE_MUSIC`.
     * Returns `true` if focus is granted (or delayed focus is accepted or running in a headless environment).
     */
    fun requestPlaybackAudioFocus(): Boolean {
        if (hasAudioFocus && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || audioFocusRequest != null)) {
            registerBecomingNoisyReceiverIfNeeded()
            return true
        }
        val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager).also {
            audioManager = it
        } ?: return true

        return try {
            val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(playbackAudioAttributes)
                    .setAcceptsDelayedFocusGain(true)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(audioFocusListener, mainHandler)
                    .build()
                    .also { audioFocusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    audioFocusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
            val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED ||
                result == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
            hasAudioFocus = granted
            if (granted) {
                isAudioFocusDucked = false
                lastAudioFocusState = "AUDIOFOCUS_GAIN"
            }
            registerBecomingNoisyReceiverIfNeeded()
            granted
        } catch (e: Exception) {
            Log.w(TAG, "requestPlaybackAudioFocus fallback", e)
            hasAudioFocus = true
            true
        }
    }

    /**
     * Abandons audio focus when playback stops or is explicitly dismissed by the user.
     */
    fun abandonPlaybackAudioFocus() {
        hasAudioFocus = false
        isAudioFocusDucked = false
        resumeOnFocusGain = false
        lastAudioFocusState = "ABANDONED"
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusListener)
            }
        } catch (_: Exception) {}
    }

    /**
     * Clears any pending auto-resume flag when the user explicitly pauses playback.
     */
    fun clearResumeOnAudioFocusGain() {
        resumeOnFocusGain = false
    }

    /**
     * Processes Android `AudioManager` focus transitions and delegates the corresponding
     * pause, resume, or ducking action to the active [SystemMediaSessionController].
     */
    fun handleAudioFocusChange(focusChange: Int) {
        val controller = SystemMediaSessionController.getActiveController()
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                val wasDucked = isAudioFocusDucked
                val shouldResume = resumeOnFocusGain
                isAudioFocusDucked = false
                resumeOnFocusGain = false
                lastAudioFocusState = "AUDIOFOCUS_GAIN"
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.BLUETOOTH,
                    "AudioFocus GAIN (resume=$shouldResume, unduck=$wasDucked)"
                )
                controller?.onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = true,
                    isDucked = false,
                    shouldResume = shouldResume,
                    wasDucked = wasDucked
                )
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                isAudioFocusDucked = false
                resumeOnFocusGain = false
                lastAudioFocusState = "AUDIOFOCUS_LOSS"
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.BLUETOOTH,
                    "AudioFocus LOSS (another app or car audio source took focus)"
                )
                controller?.onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = false,
                    isDucked = false,
                    shouldResume = false,
                    wasDucked = false
                )
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                val wasPlaying = controller?.isCurrentlyPlayingOrBuffering() == true
                hasAudioFocus = false
                isAudioFocusDucked = false
                resumeOnFocusGain = wasPlaying || resumeOnFocusGain
                lastAudioFocusState = "AUDIOFOCUS_LOSS_TRANSIENT"
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.BLUETOOTH,
                    "AudioFocus LOSS_TRANSIENT (will auto-resume=$resumeOnFocusGain)"
                )
                controller?.onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = false,
                    isDucked = false,
                    shouldResume = resumeOnFocusGain,
                    wasDucked = false
                )
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isAudioFocusDucked = true
                lastAudioFocusState = "AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK"
                PlaybackDiagnosticsLog.record(
                    DiagnosticCategory.BLUETOOTH,
                    "AudioFocus LOSS_TRANSIENT_CAN_DUCK (ducking for prompt)"
                )
                controller?.onServiceAudioFocusChanged(
                    focusChange = focusChange,
                    hasFocus = hasAudioFocus,
                    isDucked = true,
                    shouldResume = resumeOnFocusGain,
                    wasDucked = true
                )
            }
        }
    }

    /**
     * Handles `AudioManager.ACTION_AUDIO_BECOMING_NOISY` or Bluetooth A2DP sink disconnect
     * by immediately pausing active playback so audio does not unexpectedly play from the speaker.
     */
    fun handleBecomingNoisy(reason: String = "ACTION_AUDIO_BECOMING_NOISY") {
        resumeOnFocusGain = false
        lastAudioFocusState = reason
        SystemMediaSessionController.getActiveController()?.handleBecomingNoisy(reason)
    }

    /**
     * Routes a Bluetooth AVRCP or hardware headset `Intent.ACTION_MEDIA_BUTTON` event
     * directly into the active [SystemMediaSessionController].
     */
    fun handleMediaButtonIntent(intent: Intent): Boolean {
        val controller = SystemMediaSessionController.getActiveController() ?: return false
        attachSessionTokenSafely(controller.mediaSession.sessionToken)
        return controller.sessionCallback.onMediaButtonEvent(intent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isServiceInstanceRunning = true
        val controller = SystemMediaSessionController.getActiveController()
        if (controller != null) {
            attachSessionTokenSafely(controller.mediaSession.sessionToken)
        }

        val action = intent?.action
        when (action) {
            Intent.ACTION_MEDIA_BUTTON -> {
                if (intent != null) {
                    handleMediaButtonIntent(intent)
                }
            }
            AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                handleBecomingNoisy("ACTION_AUDIO_BECOMING_NOISY")
            }
            MediaNotificationActionReceiver.ACTION_PLAY_PAUSE,
            MediaNotificationActionReceiver.ACTION_PLAY,
            MediaNotificationActionReceiver.ACTION_PAUSE,
            MediaNotificationActionReceiver.ACTION_NEXT,
            MediaNotificationActionReceiver.ACTION_PREVIOUS,
            MediaNotificationActionReceiver.ACTION_FAST_FORWARD,
            MediaNotificationActionReceiver.ACTION_REWIND,
            MediaNotificationActionReceiver.ACTION_SHUFFLE,
            MediaNotificationActionReceiver.ACTION_REPEAT,
            MediaNotificationActionReceiver.ACTION_FAVORITE,
            MediaNotificationActionReceiver.ACTION_STOP -> {
                SystemMediaSessionController.dispatchBroadcastAction(action)
            }
            ACTION_STOP_FOREGROUND_SERVICE -> {
                abandonPlaybackAudioFocus()
                stopForegroundSafely(removeNotification = true)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        return START_STICKY
    }

    /**
     * Promotes or updates the service in the foreground with `FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK`
     * so the Android system, Bluetooth AVRCP, and Wear OS maintain consistent transport controls.
     */
    fun promoteOrUpdateForeground(notificationId: Int, notification: Notification, isPlaying: Boolean) {
        try {
            if (isPlaying) {
                registerBecomingNoisyReceiverIfNeeded()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        notificationId,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(notificationId, notification)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to promote service to foreground directly; notification Manager fallback active", e)
        }
    }

    fun stopForegroundSafely(removeNotification: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(
                    if (removeNotification) STOP_FOREGROUND_REMOVE else STOP_FOREGROUND_DETACH
                )
            } else {
                @Suppress("DEPRECATION")
                stopForeground(removeNotification)
            }
        } catch (_: Exception) {}
    }

    fun notifyQueueAndMetadataUpdated() {
        try {
            notifyChildrenChanged(MEDIA_ROOT_ID)
            notifyChildrenChanged(MEDIA_QUEUE_ROOT_ID)
            notifyChildrenChanged(MEDIA_RECENT_ROOT_ID)
            notifyChildrenChanged(MEDIA_SUGGESTED_ROOT_ID)
            notifyChildrenChanged(MEDIA_OFFLINE_ROOT_ID)
        } catch (_: Exception) {}
    }

    fun notifyLibraryBrowseTreeUpdated() {
        try {
            notifyChildrenChanged(MEDIA_ROOT_ID)
            notifyChildrenChanged(MEDIA_SUGGESTED_ROOT_ID)
            notifyChildrenChanged(MEDIA_OFFLINE_ROOT_ID)
            notifyChildrenChanged(AndroidAutoBrowseTree.TAB_RECENTLY_ADDED)
            notifyChildrenChanged(AndroidAutoBrowseTree.TAB_QUICK_MIXES)
            notifyChildrenChanged(AndroidAutoBrowseTree.TAB_PLAYLISTS)
            notifyChildrenChanged(AndroidAutoBrowseTree.TAB_ARTISTS)
        } catch (_: Exception) {}
    }

    fun getConnectedBrowserPackages(): Set<String> = clientRootConstraints.keys.toSet()

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot? {
        if (!MediaBrowserCallerValidator.isTrustedCaller(this, clientPackageName, clientUid)) {
            Log.w(TAG, "Rejected untrusted MediaBrowserService caller: $clientPackageName (uid=$clientUid)")
            return null
        }

        val constraints = parseRootConstraints(rootHints)
        if (clientPackageName.isNotBlank()) {
            clientRootConstraints[clientPackageName] = constraints
        }

        val extras = Bundle().apply {
            putBoolean(BrowserRoot.EXTRA_RECENT, true)
            putBoolean(BrowserRoot.EXTRA_SUGGESTED, true)
            putBoolean(BrowserRoot.EXTRA_OFFLINE, true)
            putBoolean(EXTRA_MEDIA_SEARCH_SUPPORTED, true)
            putBoolean(EXTRA_WEAR_OS_MEDIA_SESSION_SUPPORTED, true)
            putBoolean(EXTRA_RESERVE_SKIP_TO_PREVIOUS, true)
            putBoolean(EXTRA_RESERVE_SKIP_TO_NEXT, true)
            putBoolean(CONTENT_STYLE_SUPPORTED, true)
            putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_GRID_ITEM_HINT_VALUE)
            putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
        }

        val isRecentRequest = rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT, false) == true
        val isSuggestedRequest = rootHints?.getBoolean(BrowserRoot.EXTRA_SUGGESTED, false) == true
        val isOfflineRequest = rootHints?.getBoolean(BrowserRoot.EXTRA_OFFLINE, false) == true
        val rootId = when {
            isRecentRequest -> MEDIA_RECENT_ROOT_ID
            isSuggestedRequest -> MEDIA_SUGGESTED_ROOT_ID
            isOfflineRequest -> MEDIA_OFFLINE_ROOT_ID
            else -> MEDIA_ROOT_ID
        }
        return BrowserRoot(rootId, extras)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowser.MediaItem>>
    ) {
        onLoadChildren(parentId, result, Bundle.EMPTY)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowser.MediaItem>>,
        options: Bundle
    ) {
        val callerPackage = resolveCallerPackageName()
        val constraints = callerPackage?.let { clientRootConstraints[it] } ?: AutoRootConstraints()
        val controller = SystemMediaSessionController.getActiveController()
        if (controller != null) {
            val items = controller.buildBrowserMediaItems(parentId, constraints)
            grantArtworkPermissions(callerPackage, items)
            result.sendResult(items.toMutableList())
            return
        }

        // Cold-start Android Auto browse: hydrate offline/indexed snapshot off main thread
        result.detach()
        serviceScope.launch {
            val snapshot = loadColdStartBrowseSnapshot(forceRefresh = false)
            val nodes = AndroidAutoBrowseTree.buildChildren(parentId, snapshot, constraints)
            val items = nodes.map { node -> buildAutoMediaItem(node, applicationContext) }
            grantArtworkPermissions(callerPackage, items)
            runCatching { result.sendResult(items.toMutableList()) }
        }
    }

    override fun onLoadItem(itemId: String?, result: Result<MediaBrowser.MediaItem>) {
        val cleanId = itemId?.trim().orEmpty()
        if (cleanId.isEmpty()) {
            result.sendResult(null)
            return
        }
        val callerPackage = resolveCallerPackageName()
        val controller = SystemMediaSessionController.getActiveController()
        if (controller != null) {
            val item = controller.findBrowserMediaItem(cleanId)
            if (item != null) {
                grantArtworkPermissions(callerPackage, listOf(item))
            }
            result.sendResult(item)
            return
        }

        result.detach()
        serviceScope.launch {
            val snapshot = loadColdStartBrowseSnapshot(forceRefresh = false)
            val node = AndroidAutoBrowseTree.findNodeById(cleanId, snapshot)
            val item = node?.let { buildAutoMediaItem(it, applicationContext) }
            if (item != null) {
                grantArtworkPermissions(callerPackage, listOf(item))
            }
            runCatching { result.sendResult(item) }
        }
    }

    private fun resolveCallerPackageName(): String? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { currentBrowserInfo?.packageName }.getOrNull()
        } else {
            null
        }
    }

    private fun grantArtworkPermissions(callerPackage: String?, items: List<MediaBrowser.MediaItem>) {
        if (callerPackage.isNullOrBlank()) return
        items.forEach { item ->
            MediaArtworkProxyProvider.grantReadPermissionToCaller(
                context = this,
                callerPackageName = callerPackage,
                proxyUri = item.description.iconUri
            )
        }
    }

    /**
     * Loads a lightweight offline browse snapshot directly from disk (`SmartLibraryWarmStartCache`,
     * `ZuneStorageManager` downloads, complete smart-cached audio files, and Room SQLite) so
     * Android Auto displays real music even when launched cold without opening `MainActivity`.
     */
    internal suspend fun loadColdStartBrowseSnapshot(forceRefresh: Boolean = false): AutoBrowseSnapshot {
        val existing = cachedColdStartSnapshot
        if (!forceRefresh && existing != null && (existing.allTracks.isNotEmpty() || existing.offlineReadyTracks.isNotEmpty())) {
            return existing
        }
        return withContext(Dispatchers.IO) {
            val appCtx = applicationContext
            val warm = runCatching { SmartLibraryWarmStartCache(appCtx).readSnapshotFast() }.getOrNull()
            val storage = runCatching { ZuneStorageManager(appCtx) }.getOrNull()
            val downloadedMap = storage?.downloadedTracks?.value.orEmpty()
            val cachedAudioKeys = runCatching { scanFullyCachedAudioKeys(storage) }.getOrDefault(emptySet())

            val dao = runCatching { AppDatabase.getDatabase(appCtx).plexDao() }.getOrNull()
            val activeServerId = runCatching {
                PlexServerStorage(appCtx).getActiveServer()?.id?.takeIf { it.isNotBlank() }
                    ?: dao?.getActiveServer()?.id?.takeIf { it.isNotBlank() }
                    ?: dao?.getAllServers()?.firstOrNull()?.id?.takeIf { it.isNotBlank() }
            }.getOrNull()

            val roomTracks: List<Track> = runCatching {
                if (dao == null || activeServerId == null) emptyList()
                else dao.getTracksDeltaForServer(activeServerId, 200, 0).map { it.toModel() }
            }.getOrDefault(emptyList())

            val roomRecentTracks: List<Track> = runCatching {
                if (dao == null || activeServerId == null) emptyList()
                else dao.getRecentlyAddedTracksForServer(activeServerId, 40).map { it.toModel() }
            }.getOrDefault(emptyList())

            val roomAlbums: List<Album> = runCatching {
                if (dao == null || activeServerId == null) emptyList()
                else dao.getRecentlyAddedAlbumsForServer(activeServerId, 24).map { it.toModel() }
            }.getOrDefault(emptyList())

            val roomArtists: List<Artist> = runCatching {
                if (dao == null || activeServerId == null) emptyList()
                else dao.getArtistsDeltaForServer(activeServerId, 50, 0).map { it.toModel() }
            }.getOrDefault(emptyList())

            val downloadedTracks = downloadedMap.values.map { info ->
                Track(
                    id = info.ratingKey,
                    ratingKey = info.ratingKey,
                    title = info.title,
                    artist = info.artist,
                    album = info.album,
                    durationMs = info.durationMs,
                    thumbUrl = info.thumbUrl,
                    streamUrl = ""
                )
            }

            val allTracks = (roomTracks + warm?.tracks.orEmpty() + downloadedTracks)
                .distinctBy { it.ratingKey.ifBlank { it.id } }

            val allTracksByKey = allTracks.associateBy { it.ratingKey.ifBlank { it.id } }
            val smartCachedTracks = cachedAudioKeys.mapNotNull { key -> allTracksByKey[key] }
            val offlineReadyTracks = (downloadedTracks + smartCachedTracks + allTracks.filter { it.isLocalDevice })
                .distinctBy { it.ratingKey.ifBlank { it.id } }

            val recentAlbums = roomAlbums
                .ifEmpty { warm?.recentlyAddedAlbums.orEmpty() }
                .ifEmpty { warm?.albums.orEmpty().take(24) }
            val recentTracks = roomRecentTracks
                .ifEmpty { warm?.recentlyAddedTracks.orEmpty() }
                .ifEmpty { offlineReadyTracks }
                .ifEmpty { allTracks.take(40) }
            val artists = roomArtists
                .ifEmpty { warm?.artists.orEmpty().take(50) }

            val playlists = buildList {
                if (offlineReadyTracks.isNotEmpty()) {
                    add(
                        Playlist(
                            id = AndroidAutoBrowseTree.OFFLINE_PLAYLIST_ID,
                            title = "Offline Ready",
                            description = "${offlineReadyTracks.size} saved songs ready offline",
                            trackCount = offlineReadyTracks.size,
                            durationTotalMs = offlineReadyTracks.sumOf { it.durationMs },
                            thumbUrl = offlineReadyTracks.firstOrNull()?.thumbUrl.orEmpty(),
                            tracks = offlineReadyTracks,
                            isSystemPlaylist = true
                        )
                    )
                }
            }

            AutoBrowseSnapshot(
                recentlyAddedAlbums = recentAlbums,
                recentlyAddedTracks = recentTracks,
                quickMixes = emptyList(),
                playlists = playlists,
                artists = artists,
                allTracks = allTracks,
                offlineReadyTracks = offlineReadyTracks,
                currentTrack = offlineReadyTracks.firstOrNull() ?: recentTracks.firstOrNull(),
                queue = offlineReadyTracks.ifEmpty { recentTracks.take(30) }
            ).also { cachedColdStartSnapshot = it }
        }
    }

    private fun scanFullyCachedAudioKeys(storage: ZuneStorageManager?): Set<String> {
        val dir = storage?.getSmartCacheDir() ?: File(applicationContext.filesDir, "zune_storage/smart_cache")
        if (!dir.exists() || !dir.isDirectory) return emptySet()
        val files = dir.listFiles() ?: return emptySet()
        val keys = LinkedHashSet<String>()
        for (file in files) {
            if (!file.isFile || file.length() < 16L * 1024L) continue
            val name = file.name
            when {
                name.startsWith("trk_") && name.endsWith(".audio") -> {
                    val key = name.removePrefix("trk_").removeSuffix(".audio")
                    if (key.isNotBlank()) keys.add(key)
                }
                name.startsWith("surv_") && name.endsWith(".ogg") -> {
                    val key = name.removePrefix("surv_").removeSuffix(".ogg")
                    if (key.isNotBlank()) keys.add(key)
                }
            }
        }
        return keys
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val controller = SystemMediaSessionController.getActiveController()
        if (controller == null || !controller.isCurrentlyPlayingOrBuffering()) {
            abandonPlaybackAudioFocus()
            stopForegroundSafely(removeNotification = true)
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isServiceInstanceRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        coldStartPlayerManager?.release()
        coldStartPlayerManager = null
        unregisterBecomingNoisyReceiverSafely()
        abandonPlaybackAudioFocus()
        SystemMediaSessionController.detachMediaService(this)
        com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
            this,
            "ZuneMediaSessionService destroyed"
        )
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ZuneMediaSessionService"

        const val MEDIA_ROOT_ID = "zune_media_root"
        const val MEDIA_QUEUE_ROOT_ID = "zune_queue_root"
        const val MEDIA_RECENT_ROOT_ID = "zune_recent_root"
        const val MEDIA_SUGGESTED_ROOT_ID = "zune_suggested_root"
        const val MEDIA_OFFLINE_ROOT_ID = "zune_offline_root"

        const val ACTION_SYNC_MEDIA_SESSION = "com.example.action.SYNC_MEDIA_SESSION"
        const val ACTION_STOP_FOREGROUND_SERVICE = "com.example.action.STOP_MEDIA_SESSION_SERVICE"

        const val EXTRA_MEDIA_SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
        const val EXTRA_WEAR_OS_MEDIA_SESSION_SUPPORTED = "com.example.wearos.MEDIA_SESSION_SUPPORTED"
        const val EXTRA_RESERVE_SKIP_TO_PREVIOUS =
            "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_PREVIOUS"
        const val EXTRA_RESERVE_SKIP_TO_NEXT =
            "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT"

        const val BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT =
            "androidx.media.MediaBrowserCompat.Extras.KEY_ROOT_CHILDREN_LIMIT"
        const val BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT_LEGACY =
            "android.media.browse.ROOT_CHILDREN_LIMIT"
        const val BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_SUPPORTED_FLAGS =
            "androidx.media.MediaBrowserCompat.Extras.KEY_ROOT_CHILDREN_SUPPORTED_FLAGS"
        const val BROWSER_ROOT_HINTS_KEY_MEDIA_ART_SIZE_PIXELS =
            "android.media.extras.MEDIA_ART_SIZE_HINT_IN_PIXELS"

        const val CONTENT_STYLE_SUPPORTED = "android.media.browse.CONTENT_STYLE_SUPPORTED"
        const val CONTENT_STYLE_BROWSABLE_HINT = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        const val CONTENT_STYLE_SINGLE_ITEM_HINT = "android.media.browse.CONTENT_STYLE_SINGLE_ITEM_HINT"
        const val CONTENT_STYLE_GROUP_TITLE_HINT = "android.media.browse.CONTENT_STYLE_GROUP_TITLE"
        const val CONTENT_STYLE_LIST_ITEM_HINT_VALUE = 1
        const val CONTENT_STYLE_GRID_ITEM_HINT_VALUE = 2
        const val CONTENT_STYLE_CATEGORY_LIST_ITEM_HINT_VALUE = 3
        const val CONTENT_STYLE_CATEGORY_GRID_ITEM_HINT_VALUE = 4

        const val EXTRA_DOWNLOAD_STATUS = "android.media.extra.DOWNLOAD_STATUS"
        const val STATUS_NOT_DOWNLOADED = 0L
        const val STATUS_DOWNLOADED = 2L
        const val PLAYBACK_STATE_EXTRAS_KEY_MEDIA_ID =
            "androidx.media.PlaybackStateCompat.Extras.KEY_MEDIA_ID"

        fun parseRootConstraints(rootHints: Bundle?): AutoRootConstraints {
            if (rootHints == null) return AutoRootConstraints()
            val rawLimit = when {
                rootHints.containsKey(BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT) ->
                    rootHints.getInt(
                        BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT,
                        AutoRootConstraints.DEFAULT_MAX_ROOT_CHILDREN
                    )
                rootHints.containsKey(BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT_LEGACY) ->
                    rootHints.getInt(
                        BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT_LEGACY,
                        AutoRootConstraints.DEFAULT_MAX_ROOT_CHILDREN
                    )
                else -> AutoRootConstraints.DEFAULT_MAX_ROOT_CHILDREN
            }
            val supportedFlags = rootHints.getInt(
                BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_SUPPORTED_FLAGS,
                AutoRootConstraints.FLAG_BROWSABLE_BIT
            )
            val artSizePx = rootHints.getInt(
                BROWSER_ROOT_HINTS_KEY_MEDIA_ART_SIZE_PIXELS,
                AutoRootConstraints.DEFAULT_MEDIA_ART_SIZE_PX
            ).coerceIn(128, 1024)
            val offlineOnly = rootHints.getBoolean(BrowserRoot.EXTRA_OFFLINE, false)
            return AutoRootConstraints(
                maxRootChildren = rawLimit.coerceIn(1, AutoRootConstraints.DEFAULT_MAX_ROOT_CHILDREN),
                supportedRootFlags = if (supportedFlags == 0) AutoRootConstraints.FLAG_BROWSABLE_BIT else supportedFlags,
                mediaArtSizePx = artSizePx,
                offlineOnly = offlineOnly
            )
        }

        fun buildDefaultAutomotiveSessionExtras(): Bundle = Bundle().apply {
            putBoolean(EXTRA_RESERVE_SKIP_TO_PREVIOUS, true)
            putBoolean(EXTRA_RESERVE_SKIP_TO_NEXT, true)
            putBoolean(CONTENT_STYLE_SUPPORTED, true)
            putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_GRID_ITEM_HINT_VALUE)
            putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
        }

        @Volatile
        var isServiceInstanceRunning: Boolean = false
            private set

        @Volatile
        var hasAudioFocus: Boolean = false
            internal set

        @Volatile
        var isAudioFocusDucked: Boolean = false
            internal set

        @Volatile
        var resumeOnFocusGain: Boolean = false
            internal set

        @Volatile
        var lastAudioFocusState: String = "IDLE"
            internal set

        /**
         * Pure decision rule for whether a Bluetooth profile connection state broadcast should
         * pause active media playback.
         * - HFP/SCO headset broadcasts NEVER pause media playback (car head units renegotiate HFP frequently).
         * - A2DP `STATE_DISCONNECTING` transient states do not pause prematurely.
         * - A2DP `STATE_DISCONNECTED` only pauses when no other external media sink (e.g. Car A2DP)
         *   remains connected.
         */
        internal fun shouldPauseOnBluetoothProfileBroadcast(
            action: String,
            newState: Int,
            previousState: Int,
            hasOtherActiveExternalMediaSink: Boolean
        ): Boolean {
            if (action != "android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED") {
                return false
            }
            if (newState != BluetoothProfile.STATE_DISCONNECTED) {
                return false
            }
            if (previousState == BluetoothProfile.STATE_DISCONNECTED) {
                return false
            }
            return !hasOtherActiveExternalMediaSink
        }

        fun buildResourceIconUri(context: Context?, resName: String): Uri? {
            if (context == null || resName.isBlank()) return null
            val resId = context.resources.getIdentifier(resName, "drawable", context.packageName)
            if (resId == 0) return null
            return Uri.Builder()
                .scheme("android.resource")
                .authority(context.packageName)
                .appendPath("drawable")
                .appendPath(resName)
                .build()
        }

        fun buildAutoMediaItem(
            node: AutoBrowseNode,
            context: Context? = null
        ): MediaBrowser.MediaItem {
            val extras = Bundle().apply {
                if (node.durationMs > 0L) putLong("durationMs", node.durationMs)
                if (node.groupTitle.isNotBlank()) {
                    putString(CONTENT_STYLE_GROUP_TITLE_HINT, node.groupTitle)
                }
                if (node.singleItemStyleHint != 0) {
                    putInt(CONTENT_STYLE_SINGLE_ITEM_HINT, node.singleItemStyleHint)
                }
                if (node.isDownloadedOffline) {
                    putLong(EXTRA_DOWNLOAD_STATUS, STATUS_DOWNLOADED)
                }
                if (node.preferGridStyle) {
                    putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_GRID_ITEM_HINT_VALUE)
                    putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_GRID_ITEM_HINT_VALUE)
                } else if (node.isBrowsable && !node.isPlayable) {
                    putInt(CONTENT_STYLE_BROWSABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
                    putInt(CONTENT_STYLE_PLAYABLE_HINT, CONTENT_STYLE_LIST_ITEM_HINT_VALUE)
                }
            }
            val descBuilder = MediaDescription.Builder()
                .setMediaId(node.mediaId)
                .setTitle(node.title.ifBlank { "ZuneAmp" })
                .setSubtitle(node.subtitle)
                .setDescription(node.description)
                .setExtras(extras)

            // Root navigation tabs and offline entries prefer crisp monochrome tintable vector icons;
            // content items (albums, mixes, tracks) prefer proxied cover art with vector fallback.
            val isPureNavigationTab = node.isBrowsable && !node.isPlayable && node.iconResName.isNotBlank()
            val resolvedIconUri: Uri? = if (isPureNavigationTab) {
                buildResourceIconUri(context, node.iconResName)
            } else {
                node.iconUri.takeIf { it.isNotBlank() }?.let { raw ->
                    MediaArtworkProxyProvider.registerAndBuildProxyUri(context, raw)
                } ?: buildResourceIconUri(context, node.iconResName)
            }
            if (resolvedIconUri != null) {
                descBuilder.setIconUri(resolvedIconUri)
            }

            var flags = 0
            if (node.isBrowsable) flags = flags or MediaBrowser.MediaItem.FLAG_BROWSABLE
            if (node.isPlayable) flags = flags or MediaBrowser.MediaItem.FLAG_PLAYABLE
            if (flags == 0) flags = MediaBrowser.MediaItem.FLAG_PLAYABLE

            return MediaBrowser.MediaItem(descBuilder.build(), flags)
        }

        fun buildMediaItem(
            mediaId: String,
            title: String,
            artist: String,
            album: String,
            thumbUrl: String,
            durationMs: Long,
            queueIndex: Int,
            isFavorite: Boolean,
            context: Context? = null
        ): MediaBrowser.MediaItem {
            val extras = Bundle().apply {
                putLong("durationMs", durationMs)
                putInt("queueIndex", queueIndex)
                putBoolean("isFavorite", isFavorite)
                putString("album", album)
            }
            val descBuilder = MediaDescription.Builder()
                .setMediaId(mediaId)
                .setTitle(title.ifBlank { "Unknown Track" })
                .setSubtitle(artist.ifBlank { "Unknown Artist" })
                .setDescription(album.ifBlank { "ZuneAmp" })
                .setExtras(extras)

            if (thumbUrl.isNotBlank()) {
                MediaArtworkProxyProvider.registerAndBuildProxyUri(context, thumbUrl)?.let { safeUri ->
                    descBuilder.setIconUri(safeUri)
                }
            }

            return MediaBrowser.MediaItem(
                descBuilder.build(),
                MediaBrowser.MediaItem.FLAG_PLAYABLE
            )
        }

        fun ensureServiceStarted(context: Context) {
            try {
                val intent = Intent(context, ZuneMediaSessionService::class.java).apply {
                    action = ACTION_SYNC_MEDIA_SESSION
                }
                context.startService(intent)
            } catch (_: Exception) {
                // Background start restrictions on Android 12+ are gracefully handled
            }
        }
    }
}
