package com.cadence.music.playback

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

class LargePlayerWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        PlayerWidget.requestUpdate(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        PlayerWidget.onWidgetDisabled(context)
    }
}
