package com.cadence.music.data.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.cadence.music.CadenceApp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** "Download" action of the update notification — streams & verifies the APK asynchronously. */
class UpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tag = intent.getStringExtra("tag") ?: return
        val assetUrl = intent.getStringExtra("assetUrl") ?: return
        val app = context.applicationContext as? CadenceApp ?: return
        val pending = goAsync()
        app.appScope.launch {
            try {
                val job = app.container.launchUpdateDownload(tag, assetUrl)
                // Keep receiver alive for fast downloads, but finish before broadcast ANR timeout.
                withTimeoutOrNull(8_500L) { job.join() }
            } catch (_: Throwable) {
            } finally {
                pending.finish()
            }
        }
    }
}
