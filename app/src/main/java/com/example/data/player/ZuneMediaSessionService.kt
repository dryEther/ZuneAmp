package com.example.data.player

import android.app.Notification
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDescription
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
import android.util.Log

/**
 * Android `MediaBrowserService` (`mediaPlayback` foreground service type) that manages:
 * 1. **System MediaSession & Token Broadcasting**: Exposes `MediaMetadata`, transport controls,
 *    and browseable queue / `PlaybackState` to the Android system, Lock Screen, Bluetooth AVRCP,
 *    Android Auto, and Wear OS devices.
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
    private var noisyReceiverRegistered: Boolean = false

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
            when (intent?.action) {
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    handleBecomingNoisy("ACTION_AUDIO_BECOMING_NOISY")
                }
                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(
                        BluetoothProfile.EXTRA_STATE,
                        BluetoothProfile.STATE_DISCONNECTED
                    )
                    if (state == BluetoothProfile.STATE_DISCONNECTED ||
                        state == BluetoothProfile.STATE_DISCONNECTING
                    ) {
                        handleBecomingNoisy("BLUETOOTH_SINK_DISCONNECTED")
                    }
                }
                Intent.ACTION_MEDIA_BUTTON -> {
                    handleMediaButtonIntent(intent)
                }
            }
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
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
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
        } catch (_: Exception) {}
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        val extras = Bundle().apply {
            putBoolean(BrowserRoot.EXTRA_RECENT, true)
            putBoolean(EXTRA_WEAR_OS_MEDIA_SESSION_SUPPORTED, true)
            putBoolean(EXTRA_RESERVE_SKIP_TO_PREVIOUS, true)
            putBoolean(EXTRA_RESERVE_SKIP_TO_NEXT, true)
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
        }
        val isRecentRequest = rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT, false) == true
        return BrowserRoot(if (isRecentRequest) MEDIA_RECENT_ROOT_ID else MEDIA_ROOT_ID, extras)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowser.MediaItem>>
    ) {
        val controller = SystemMediaSessionController.getActiveController()
        if (controller == null) {
            result.sendResult(mutableListOf())
            return
        }

        val items = controller.buildBrowserMediaItems(parentId)
        result.sendResult(items.toMutableList())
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

        const val ACTION_SYNC_MEDIA_SESSION = "com.example.action.SYNC_MEDIA_SESSION"
        const val ACTION_STOP_FOREGROUND_SERVICE = "com.example.action.STOP_MEDIA_SESSION_SERVICE"

        const val EXTRA_WEAR_OS_MEDIA_SESSION_SUPPORTED = "com.example.wearos.MEDIA_SESSION_SUPPORTED"
        const val EXTRA_RESERVE_SKIP_TO_PREVIOUS =
            "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_PREVIOUS"
        const val EXTRA_RESERVE_SKIP_TO_NEXT =
            "android.media.playback.ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT"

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

        fun buildMediaItem(
            mediaId: String,
            title: String,
            artist: String,
            album: String,
            thumbUrl: String,
            durationMs: Long,
            queueIndex: Int,
            isFavorite: Boolean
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
                try {
                    descBuilder.setIconUri(Uri.parse(thumbUrl))
                } catch (_: Exception) {}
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
