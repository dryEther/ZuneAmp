package com.example.data.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager

/**
 * BroadcastReceiver handling transport actions dispatched from Bluetooth AVRCP / Headset
 * hardware buttons (`Intent.ACTION_MEDIA_BUTTON`), `AudioManager.ACTION_AUDIO_BECOMING_NOISY`,
 * the Android Notification Window player, Lock Screen media controls, and Wear OS actions.
 */
class MediaNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_MEDIA_BUTTON -> {
                SystemMediaSessionController.dispatchMediaButtonIntent(context, intent)
            }
            AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                SystemMediaSessionController.dispatchBecomingNoisy()
            }
            else -> {
                val handled = SystemMediaSessionController.dispatchBroadcastAction(action)
                if (!handled && context != null && (action == ACTION_PLAY_PAUSE || action == ACTION_PLAY)) {
                    runCatching {
                        context.startActivity(
                            com.example.widget.ZuneWidgetStateStore.buildLaunchMainActivityIntent(
                                context = context,
                                launchMode = com.example.widget.ZuneWidgetStateStore.LAUNCH_MODE_NOW_PLAYING,
                                autoPlay = true
                            )
                        )
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.example.action.MEDIA_PLAY_PAUSE"
        const val ACTION_PLAY = "com.example.action.MEDIA_PLAY"
        const val ACTION_PAUSE = "com.example.action.MEDIA_PAUSE"
        const val ACTION_NEXT = "com.example.action.MEDIA_NEXT"
        const val ACTION_PREVIOUS = "com.example.action.MEDIA_PREVIOUS"
        const val ACTION_FAST_FORWARD = "com.example.action.MEDIA_FAST_FORWARD"
        const val ACTION_REWIND = "com.example.action.MEDIA_REWIND"
        const val ACTION_SHUFFLE = "com.example.action.MEDIA_SHUFFLE"
        const val ACTION_REPEAT = "com.example.action.MEDIA_REPEAT"
        const val ACTION_FAVORITE = "com.example.action.MEDIA_FAVORITE"
        const val ACTION_STOP = "com.example.action.MEDIA_STOP"
    }
}
