package com.example.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/**
 * Compact 4x1 ZuneAmp Home Screen Widget providing instant transport controls,
 * favorite heart toggle, and one-tap Car Mode launch.
 */
class ZuneCompactWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        ZuneWidgetStateStore.updateCompactWidgetIds(context, appWidgetManager, appWidgetIds)
    }
}
