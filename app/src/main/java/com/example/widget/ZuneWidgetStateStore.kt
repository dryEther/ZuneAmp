package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.example.MainActivity
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import java.io.File
import java.io.FileOutputStream

/**
 * Token-free, display-only playback snapshot rendered by ZuneAmp's Home Screen widgets.
 * Never stores Plex URLs, authentication tokens, or sensitive credentials.
 */
data class ZuneWidgetSnapshot(
    val hasTrack: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val isFavorite: Boolean = false,
    val audioModeBadge: String = "ZUNEAMP",
    val queueSummary: String = "",
    val showAudioModeBadge: Boolean = true,
    val showCarModeAction: Boolean = true,
    val skinIsDune: Boolean = false,
    val progressFraction: Float = 0f
) {
    fun signature(): String = buildString {
        append(hasTrack)
        append('|').append(title)
        append('|').append(artist)
        append('|').append(album)
        append('|').append(isPlaying)
        append('|').append(isFavorite)
        append('|').append(audioModeBadge)
        append('|').append(queueSummary)
        append('|').append(showAudioModeBadge)
        append('|').append(showCarModeAction)
        append('|').append(skinIsDune)
        append('|').append((progressFraction.coerceIn(0f, 1f) * PROGRESS_QUANTIZATION_STEPS).toInt())
    }

    companion object {
        internal const val PROGRESS_QUANTIZATION_STEPS = 20
    }
}

/**
 * Coordinates ZuneAmp Home Screen Widget persistence, sharp Zune Metro tile artwork caching,
 * live `AppWidgetManager` updates, launcher pinning, and widget-to-Activity deep links.
 */
object ZuneWidgetStateStore {

    internal const val PREFS_NAME = "zune_widget_state_v1"
    private const val ARTWORK_CACHE_FILENAME = "zune_widget_artwork.png"
    private const val ARTWORK_TARGET_PX = 256

    private const val KEY_HAS_TRACK = "has_track"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_ALBUM = "album"
    private const val KEY_IS_PLAYING = "is_playing"
    private const val KEY_IS_FAVORITE = "is_favorite"
    private const val KEY_AUDIO_MODE_BADGE = "audio_mode_badge"
    private const val KEY_QUEUE_SUMMARY = "queue_summary"
    private const val KEY_SHOW_AUDIO_BADGE = "show_audio_badge"
    private const val KEY_SHOW_CAR_MODE = "show_car_mode"
    private const val KEY_SKIN_IS_DUNE = "skin_is_dune"
    private const val KEY_PROGRESS_FRACTION = "progress_fraction"

    const val EXTRA_WIDGET_LAUNCH_MODE = "com.example.widget.EXTRA_LAUNCH_MODE"
    const val EXTRA_WIDGET_AUTO_PLAY = "com.example.widget.EXTRA_AUTO_PLAY"
    const val LAUNCH_MODE_NOW_PLAYING = "now_playing"
    const val LAUNCH_MODE_CAR_MODE = "car_mode"

    @Volatile
    private var lastPushedSignature: String = ""

    @Volatile
    private var lastPushedArtworkIdentity: Int = 0

    fun quantizeProgress(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L || positionMs <= 0L) return 0f
        val raw = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val steps = ZuneWidgetSnapshot.PROGRESS_QUANTIZATION_STEPS
        return (raw * steps).toInt().toFloat() / steps.toFloat()
    }

    fun resolveAudioModeBadge(
        settings: PlaybackSettings,
        isUsbDacConnected: Boolean = false
    ): String {
        return when {
            settings.isEffectiveBitPerfect(isUsbDacConnected) -> "BIT-PERFECT"
            settings.zuneEffectLevel >= 2 -> "ZUNE FX +"
            settings.zuneEffectLevel == 1 -> "ZUNE FX"
            settings.vinylFilter.enabled -> "VINYL WARMTH"
            settings.parametricEq.enabled -> "8-BAND PEQ"
            else -> "DIRECT PLAY"
        }
    }

    fun buildSnapshotFromPlayback(
        context: Context,
        playbackState: PlaybackState,
        settings: PlaybackSettings,
        isUsbDacConnected: Boolean = false
    ): ZuneWidgetSnapshot {
        val track = playbackState.currentTrack
        val idleTitle = context.getString(R.string.widget_idle_title)
        val idleSubtitle = context.getString(R.string.widget_idle_subtitle)
        if (track == null) {
            return ZuneWidgetSnapshot(
                hasTrack = false,
                title = idleTitle,
                artist = idleSubtitle,
                album = "",
                isPlaying = false,
                isFavorite = false,
                audioModeBadge = resolveAudioModeBadge(settings, isUsbDacConnected),
                queueSummary = "",
                showAudioModeBadge = settings.widgetShowAudioModeBadge,
                showCarModeAction = settings.widgetShowCarModeAction,
                skinIsDune = settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS,
                progressFraction = 0f
            )
        }
        val queueSize = playbackState.queue.size
        val queuePos = (playbackState.queueIndex + 1).coerceIn(1, queueSize.coerceAtLeast(1))
        val queueText = if (queueSize > 1) "$queuePos/$queueSize" else ""
        val effectiveDuration = playbackState.durationMs.takeIf { it > 0L } ?: track.durationMs
        val progress = quantizeProgress(playbackState.positionMs, effectiveDuration)
        return ZuneWidgetSnapshot(
            hasTrack = true,
            title = track.title.ifBlank { idleTitle },
            artist = track.artist.ifBlank { "Unknown Artist" },
            album = track.album,
            isPlaying = playbackState.isPlaying,
            isFavorite = track.isFavorite,
            audioModeBadge = resolveAudioModeBadge(settings, isUsbDacConnected),
            queueSummary = queueText,
            showAudioModeBadge = settings.widgetShowAudioModeBadge,
            showCarModeAction = settings.widgetShowCarModeAction,
            skinIsDune = settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS,
            progressFraction = progress
        )
    }

    fun saveSnapshot(
        context: Context,
        snapshot: ZuneWidgetSnapshot,
        artworkBitmap: Bitmap? = null,
        clearArtwork: Boolean = false
    ) {
        val appContext = context.applicationContext ?: context
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HAS_TRACK, snapshot.hasTrack)
            .putString(KEY_TITLE, snapshot.title)
            .putString(KEY_ARTIST, snapshot.artist)
            .putString(KEY_ALBUM, snapshot.album)
            .putBoolean(KEY_IS_PLAYING, snapshot.isPlaying)
            .putBoolean(KEY_IS_FAVORITE, snapshot.isFavorite)
            .putString(KEY_AUDIO_MODE_BADGE, snapshot.audioModeBadge)
            .putString(KEY_QUEUE_SUMMARY, snapshot.queueSummary)
            .putBoolean(KEY_SHOW_AUDIO_BADGE, snapshot.showAudioModeBadge)
            .putBoolean(KEY_SHOW_CAR_MODE, snapshot.showCarModeAction)
            .putBoolean(KEY_SKIN_IS_DUNE, snapshot.skinIsDune)
            .putFloat(KEY_PROGRESS_FRACTION, snapshot.progressFraction.coerceIn(0f, 1f))
            .apply()

        val artFile = File(appContext.cacheDir, ARTWORK_CACHE_FILENAME)
        if (clearArtwork || !snapshot.hasTrack) {
            runCatching { if (artFile.exists()) artFile.delete() }
            lastPushedArtworkIdentity = 0
        } else if (artworkBitmap != null && !artworkBitmap.isRecycled) {
            val identity = System.identityHashCode(artworkBitmap)
            if (identity != lastPushedArtworkIdentity || !artFile.exists()) {
                lastPushedArtworkIdentity = identity
                runCatching {
                    val prepared = ZuneWidgetBackdropRenderer.createZuneTileArtwork(
                        source = artworkBitmap,
                        targetPx = ARTWORK_TARGET_PX
                    )
                    FileOutputStream(artFile).use { out ->
                        prepared.compress(Bitmap.CompressFormat.PNG, 92, out)
                    }
                    if (prepared !== artworkBitmap && !prepared.isRecycled) {
                        prepared.recycle()
                    }
                }
            }
        }
    }

    fun loadSnapshot(context: Context): ZuneWidgetSnapshot {
        val appContext = context.applicationContext ?: context
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val idleTitle = appContext.getString(R.string.widget_idle_title)
        val idleSubtitle = appContext.getString(R.string.widget_idle_subtitle)
        val hasTrack = prefs.getBoolean(KEY_HAS_TRACK, false)
        return ZuneWidgetSnapshot(
            hasTrack = hasTrack,
            title = prefs.getString(KEY_TITLE, idleTitle).orEmpty().ifBlank { idleTitle },
            artist = prefs.getString(KEY_ARTIST, idleSubtitle).orEmpty().ifBlank { idleSubtitle },
            album = prefs.getString(KEY_ALBUM, "").orEmpty(),
            isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false),
            isFavorite = prefs.getBoolean(KEY_IS_FAVORITE, false),
            audioModeBadge = prefs.getString(KEY_AUDIO_MODE_BADGE, "ZUNEAMP").orEmpty().ifBlank { "ZUNEAMP" },
            queueSummary = prefs.getString(KEY_QUEUE_SUMMARY, "").orEmpty(),
            showAudioModeBadge = prefs.getBoolean(KEY_SHOW_AUDIO_BADGE, true),
            showCarModeAction = prefs.getBoolean(KEY_SHOW_CAR_MODE, true),
            skinIsDune = prefs.getBoolean(KEY_SKIN_IS_DUNE, false),
            progressFraction = prefs.getFloat(KEY_PROGRESS_FRACTION, 0f).coerceIn(0f, 1f)
        )
    }

    fun loadArtworkBitmap(context: Context): Bitmap? {
        val appContext = context.applicationContext ?: context
        val artFile = File(appContext.cacheDir, ARTWORK_CACHE_FILENAME)
        if (!artFile.exists() || artFile.length() <= 0L) return null
        return runCatching { BitmapFactory.decodeFile(artFile.absolutePath) }.getOrNull()
    }

    fun hasInstalledWidgets(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        val manager = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return false
        return runCatching {
            manager.getAppWidgetIds(ComponentName(appContext, ZuneCompactWidgetProvider::class.java)).isNotEmpty()
        }.getOrDefault(false) ||
            runCatching {
                manager.getAppWidgetIds(ComponentName(appContext, ZuneExpandedWidgetProvider::class.java)).isNotEmpty()
            }.getOrDefault(false)
    }

    fun updateFromPlayback(
        context: Context,
        playbackState: PlaybackState,
        settings: PlaybackSettings,
        artworkBitmap: Bitmap? = null,
        isUsbDacConnected: Boolean = false
    ) {
        val appContext = context.applicationContext ?: context
        val snapshot = buildSnapshotFromPlayback(appContext, playbackState, settings, isUsbDacConnected)
        val sig = snapshot.signature()
        val artIdentity = if (artworkBitmap != null && !artworkBitmap.isRecycled) {
            System.identityHashCode(artworkBitmap)
        } else {
            0
        }
        if (sig == lastPushedSignature && artIdentity == lastPushedArtworkIdentity) {
            return
        }
        lastPushedSignature = sig
        saveSnapshot(
            context = appContext,
            snapshot = snapshot,
            artworkBitmap = artworkBitmap,
            clearArtwork = !snapshot.hasTrack
        )
        if (hasInstalledWidgets(appContext)) {
            pushUpdateToAllWidgets(appContext, snapshot, loadArtworkBitmap(appContext) ?: artworkBitmap)
        }
    }

    fun refreshWidgetsForSettings(
        context: Context,
        settings: PlaybackSettings,
        isUsbDacConnected: Boolean = false
    ) {
        val appContext = context.applicationContext ?: context
        val current = loadSnapshot(appContext)
        val updated = current.copy(
            audioModeBadge = resolveAudioModeBadge(settings, isUsbDacConnected),
            showAudioModeBadge = settings.widgetShowAudioModeBadge,
            showCarModeAction = settings.widgetShowCarModeAction,
            skinIsDune = settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS
        )
        lastPushedSignature = updated.signature()
        saveSnapshot(appContext, updated)
        pushUpdateToAllWidgets(appContext, updated, loadArtworkBitmap(appContext))
    }

    fun pushUpdateToAllWidgets(
        context: Context,
        snapshot: ZuneWidgetSnapshot = loadSnapshot(context),
        artworkBitmap: Bitmap? = loadArtworkBitmap(context)
    ) {
        val appContext = context.applicationContext ?: context
        val manager = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return

        val compactIds = runCatching {
            manager.getAppWidgetIds(ComponentName(appContext, ZuneCompactWidgetProvider::class.java))
        }.getOrDefault(IntArray(0))
        if (compactIds.isNotEmpty()) {
            val compactViews = ZuneWidgetRemoteViewsBuilder.buildCompactViews(
                context = appContext,
                snapshot = snapshot,
                artworkBitmap = artworkBitmap
            )
            compactIds.forEach { id ->
                runCatching { manager.updateAppWidget(id, compactViews) }
            }
        }

        val expandedIds = runCatching {
            manager.getAppWidgetIds(ComponentName(appContext, ZuneExpandedWidgetProvider::class.java))
        }.getOrDefault(IntArray(0))
        if (expandedIds.isNotEmpty()) {
            val expandedViews = ZuneWidgetRemoteViewsBuilder.buildExpandedViews(
                context = appContext,
                snapshot = snapshot,
                artworkBitmap = artworkBitmap
            )
            expandedIds.forEach { id ->
                runCatching { manager.updateAppWidget(id, expandedViews) }
            }
        }
    }

    fun updateCompactWidgetIds(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val snapshot = loadSnapshot(context)
        val artwork = loadArtworkBitmap(context)
        val views = ZuneWidgetRemoteViewsBuilder.buildCompactViews(context, snapshot, artwork)
        appWidgetIds.forEach { id ->
            runCatching { appWidgetManager.updateAppWidget(id, views) }
        }
    }

    fun updateExpandedWidgetIds(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val snapshot = loadSnapshot(context)
        val artwork = loadArtworkBitmap(context)
        val views = ZuneWidgetRemoteViewsBuilder.buildExpandedViews(context, snapshot, artwork)
        appWidgetIds.forEach { id ->
            runCatching { appWidgetManager.updateAppWidget(id, views) }
        }
    }

    /**
     * Requests the Android launcher (API 26+) to pin either the Compact 4x1 or Expanded 4x2
     * ZuneAmp Home Screen Widget directly from Settings.
     *
     * @return true if the pin dialog request was accepted by the launcher, false if unsupported.
     */
    fun requestPinWidget(
        context: Context,
        providerClass: Class<*>
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val appContext = context.applicationContext ?: context
        val manager = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return false
        if (!runCatching { manager.isRequestPinAppWidgetSupported }.getOrDefault(false)) {
            return false
        }
        val provider = ComponentName(appContext, providerClass)
        return runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
    }

    fun buildLaunchMainActivityIntent(
        context: Context,
        launchMode: String,
        autoPlay: Boolean = false
    ): Intent {
        return Intent(context, MainActivity::class.java).apply {
            action = "com.example.widget.ACTION_OPEN_${launchMode.uppercase()}"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_WIDGET_LAUNCH_MODE, launchMode)
            if (autoPlay) {
                putExtra(EXTRA_WIDGET_AUTO_PLAY, true)
            }
        }
    }

    internal fun resetCachesForTest() {
        lastPushedSignature = ""
        lastPushedArtworkIdentity = 0
    }
}
