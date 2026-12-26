package com.example.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/**
 * Expanded 4x2 ZuneAmp Artwork Card Home Screen Widget displaying large album artwork,
 * audio mode badge, track/album metadata, transport controls, favorite heart, and Car Mode launch.
 */
class ZuneExpandedWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        ZuneWidgetStateStore.updateExpandedWidgetIds(context, appWidgetManager, appWidgetIds)
    }
}
