package com.cadence.music.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Unexported receiver for home-screen widget transport PendingIntents
 * (toggle, next, previous). Keeps [PlayerWidget] exported solely for
 * launcher AppWidgetHost updates without exposing playback control to third-party apps.
 */
class WidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (!PlayerWidget.isTransportAction(action)) return
        val pending = goAsync()
        PlayerWidget.handleTransportAction(context, action) {
            pending.finish()
        }
    }
}
