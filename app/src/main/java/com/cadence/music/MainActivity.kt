package com.cadence.music

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.cadence.music.playback.extractAudioViewUri
import com.cadence.music.ui.AppNav
import com.cadence.music.ui.theme.CadenceTheme
import com.cadence.music.ui.theme.isDarkTheme

class MainActivity : ComponentActivity() {

    private var openAbout by mutableStateOf(false)
    private var openDownloads by mutableStateOf(false)
    private var externalAudioUri by mutableStateOf<Uri?>(null)
    private var externalAudioMimeType by mutableStateOf<String?>(null)
    private var externalAudioNonce by mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (applicationContext as CadenceApp).container
        val systemNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val initialDark = isDarkTheme(container.prefs, systemNight)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { initialDark },
            navigationBarStyle = SystemBarStyle.auto(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM) { initialDark },
        )
        openAbout = intent?.getBooleanExtra("open_about", false) == true
        openDownloads = intent?.getBooleanExtra("open_downloads", false) == true
        if (savedInstanceState == null &&
            ((intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0
        ) {
            handleExternalAudioIntent(intent)
        }

        setContent {
            val tick = container.themeTick.intValue
            val systemDark = isSystemInDarkTheme()
            val dark = remember(tick, systemDark) { isDarkTheme(container.prefs, systemDark) }
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM) { dark },
                )
                onDispose {}
            }
            CadenceTheme(container) {
                AppNav(
                    initialSettingsTab = if (openAbout) 4 else 0, // 4 = About tab
                    onDeepLinkConsumed = { openAbout = false },
                    openDownloads = openDownloads,
                    onDownloadsLinkConsumed = { openDownloads = false },
                    externalAudioUri = externalAudioUri,
                    externalAudioMimeType = externalAudioMimeType,
                    externalAudioNonce = externalAudioNonce,
                    onExternalAudioConsumed = {
                        externalAudioUri = null
                        externalAudioMimeType = null
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_about", false)) openAbout = true
        if (intent.getBooleanExtra("open_downloads", false)) openDownloads = true
        // Relaunching from recents redelivers the original VIEW intent;
        // mirror onCreate and don't restart external playback for it.
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            handleExternalAudioIntent(intent)
        }
    }

    private fun handleExternalAudioIntent(intent: Intent?) {
        val uri = extractAudioViewUri(intent) ?: return
        externalAudioUri = uri
        externalAudioMimeType = intent?.type
        externalAudioNonce++
    }

    private companion object {
        val LIGHT_NAV_SCRIM = Color.argb(0xe6, 0xff, 0xff, 0xff)
        val DARK_NAV_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
