package com.example.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.example.R
import com.example.data.player.MediaNotificationActionReceiver

/**
 * Constructs authentic Zune HD / Zune Metro [RemoteViews] for both the Compact 4x1 Bar
 * and Expanded 4x2 Artwork Card Home Screen Widgets, pairing full-bleed atmospheric Canvas
 * backdrops (artwork wash, ambient color orbs, panoramic thin lowercase watermarks, vertical
 * Zune rail, and live progress hairline) with crisp geometric transport controls.
 */
object ZuneWidgetRemoteViewsBuilder {

    private const val REQ_COMPACT_OPEN_NP = 7101
    private const val REQ_COMPACT_CAR_MODE = 7102
    private const val REQ_COMPACT_PREV = 7103
    private const val REQ_COMPACT_PLAY_PAUSE = 7104
    private const val REQ_COMPACT_NEXT = 7105
    private const val REQ_COMPACT_FAVORITE = 7106

    private const val REQ_EXPANDED_OPEN_NP = 7201
    private const val REQ_EXPANDED_CAR_MODE = 7202
    private const val REQ_EXPANDED_PREV = 7203
    private const val REQ_EXPANDED_PLAY_PAUSE = 7204
    private const val REQ_EXPANDED_NEXT = 7205
    private const val REQ_EXPANDED_FAVORITE = 7206

    fun buildCompactViews(
        context: Context,
        snapshot: ZuneWidgetSnapshot,
        artworkBitmap: Bitmap? = null
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_zune_compact)
        val backdrop = ZuneWidgetBackdropRenderer.renderCompactBackdrop(snapshot, artworkBitmap)
        views.setImageViewBitmap(R.id.widget_backdrop, backdrop)

        applyCommonZuneStylingAndActions(
            context = context,
            views = views,
            snapshot = snapshot,
            artworkBitmap = artworkBitmap,
            openNowPlayingReqCode = REQ_COMPACT_OPEN_NP,
            carModeReqCode = REQ_COMPACT_CAR_MODE,
            prevReqCode = REQ_COMPACT_PREV,
            playPauseReqCode = REQ_COMPACT_PLAY_PAUSE,
            nextReqCode = REQ_COMPACT_NEXT,
            favoriteReqCode = REQ_COMPACT_FAVORITE
        )
        return views
    }

    fun buildExpandedViews(
        context: Context,
        snapshot: ZuneWidgetSnapshot,
        artworkBitmap: Bitmap? = null
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_zune_expanded)
        val backdrop = ZuneWidgetBackdropRenderer.renderExpandedBackdrop(snapshot, artworkBitmap)
        views.setImageViewBitmap(R.id.widget_backdrop, backdrop)

        applyCommonZuneStylingAndActions(
            context = context,
            views = views,
            snapshot = snapshot,
            artworkBitmap = artworkBitmap,
            openNowPlayingReqCode = REQ_EXPANDED_OPEN_NP,
            carModeReqCode = REQ_EXPANDED_CAR_MODE,
            prevReqCode = REQ_EXPANDED_PREV,
            playPauseReqCode = REQ_EXPANDED_PLAY_PAUSE,
            nextReqCode = REQ_EXPANDED_NEXT,
            favoriteReqCode = REQ_EXPANDED_FAVORITE
        )

        views.setTextViewText(R.id.widget_album, snapshot.album)
        views.setViewVisibility(
            R.id.widget_album,
            if (snapshot.album.isNotBlank()) View.VISIBLE else View.GONE
        )

        views.setTextViewText(R.id.widget_queue_summary, snapshot.queueSummary)
        views.setViewVisibility(
            R.id.widget_queue_summary,
            if (snapshot.queueSummary.isNotBlank()) View.VISIBLE else View.GONE
        )

        views.setTextViewText(R.id.widget_audio_badge, snapshot.audioModeBadge)
        views.setInt(
            R.id.widget_audio_badge,
            "setBackgroundResource",
            if (snapshot.skinIsDune) R.drawable.widget_badge_bg_dune else R.drawable.widget_badge_bg_zune
        )
        views.setTextColor(
            R.id.widget_audio_badge,
            if (snapshot.skinIsDune) 0xFFFFB870.toInt() else 0xFFFF66B5.toInt()
        )
        views.setViewVisibility(
            R.id.widget_audio_badge,
            if (snapshot.showAudioModeBadge) View.VISIBLE else View.GONE
        )

        return views
    }

    private fun applyCommonZuneStylingAndActions(
        context: Context,
        views: RemoteViews,
        snapshot: ZuneWidgetSnapshot,
        artworkBitmap: Bitmap?,
        openNowPlayingReqCode: Int,
        carModeReqCode: Int,
        prevReqCode: Int,
        playPauseReqCode: Int,
        nextReqCode: Int,
        favoriteReqCode: Int
    ) {
        val palette = ZuneWidgetBackdropRenderer.extractAmbientPalette(artworkBitmap, snapshot.skinIsDune)
        val artistTint = if (snapshot.hasTrack && artworkBitmap != null && !artworkBitmap.isRecycled) {
            blendTowardWhite(palette.primaryGlow, 0.36f)
        } else if (snapshot.skinIsDune) {
            0xFFFFB870.toInt()
        } else {
            0xFFFF66B5.toInt()
        }

        // Authentic lowercase Zune HD pivot status kicker
        val pivotText = when {
            !snapshot.hasTrack -> "zuneamp"
            snapshot.isPlaying -> context.getString(R.string.widget_pivot_now_playing)
            else -> "paused"
        }
        views.setTextViewText(R.id.widget_pivot_label, pivotText)

        views.setInt(
            R.id.widget_btn_play_pause,
            "setBackgroundResource",
            if (snapshot.skinIsDune) R.drawable.widget_play_btn_dune else R.drawable.widget_play_btn_zune
        )

        views.setTextViewText(R.id.widget_title, snapshot.title)
        // Lowercase Zune Metro editorial artist line with dynamic artwork-tinted highlight
        views.setTextViewText(R.id.widget_artist, snapshot.artist.lowercase())
        views.setTextColor(R.id.widget_artist, artistTint)

        if (snapshot.hasTrack && artworkBitmap != null && !artworkBitmap.isRecycled) {
            val tileArtwork = ZuneWidgetBackdropRenderer.createZuneTileArtwork(artworkBitmap)
            views.setImageViewBitmap(R.id.widget_artwork, tileArtwork)
        } else {
            views.setImageViewResource(R.id.widget_artwork, R.drawable.zune_app_logo)
        }

        views.setImageViewResource(
            R.id.widget_btn_play_pause,
            if (snapshot.isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
        )
        views.setImageViewResource(
            R.id.widget_btn_favorite,
            if (snapshot.isFavorite) R.drawable.ic_widget_heart_filled else R.drawable.ic_widget_heart_outline
        )
        views.setViewVisibility(
            R.id.widget_btn_car_mode,
            if (snapshot.showCarModeAction) View.VISIBLE else View.GONE
        )

        val openNowPlayingPendingIntent = PendingIntent.getActivity(
            context,
            openNowPlayingReqCode,
            ZuneWidgetStateStore.buildLaunchMainActivityIntent(
                context = context,
                launchMode = ZuneWidgetStateStore.LAUNCH_MODE_NOW_PLAYING
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_artwork, openNowPlayingPendingIntent)
        views.setOnClickPendingIntent(R.id.widget_text_container, openNowPlayingPendingIntent)

        val carModePendingIntent = PendingIntent.getActivity(
            context,
            carModeReqCode,
            ZuneWidgetStateStore.buildLaunchMainActivityIntent(
                context = context,
                launchMode = ZuneWidgetStateStore.LAUNCH_MODE_CAR_MODE
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_btn_car_mode, carModePendingIntent)

        views.setOnClickPendingIntent(
            R.id.widget_btn_prev,
            buildBroadcastPendingIntent(context, MediaNotificationActionReceiver.ACTION_PREVIOUS, prevReqCode)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_play_pause,
            buildBroadcastPendingIntent(context, MediaNotificationActionReceiver.ACTION_PLAY_PAUSE, playPauseReqCode)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_next,
            buildBroadcastPendingIntent(context, MediaNotificationActionReceiver.ACTION_NEXT, nextReqCode)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_favorite,
            buildBroadcastPendingIntent(context, MediaNotificationActionReceiver.ACTION_FAVORITE, favoriteReqCode)
        )
    }

    private fun blendTowardWhite(color: Int, ratio: Float): Int {
        val clamped = ratio.coerceIn(0f, 1f)
        val r = (Color.red(color) + (255 - Color.red(color)) * clamped).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * clamped).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * clamped).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun buildBroadcastPendingIntent(
        context: Context,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, MediaNotificationActionReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
