package com.cadence.music.playback

import android.app.PendingIntent
import android.content.BroadcastReceiver
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.lang.reflect.Proxy
import javax.xml.parsers.DocumentBuilderFactory

class PlayerWidgetTest {

    @Test
    fun widgetActionConstantsAreCorrect() {
        assertEquals("com.cadence.music.WIDGET_TOGGLE", PlayerWidget.ACTION_TOGGLE)
        assertEquals("com.cadence.music.WIDGET_NEXT", PlayerWidget.ACTION_NEXT)
        assertEquals("com.cadence.music.WIDGET_PREV", PlayerWidget.ACTION_PREV)
    }

    @Test
    fun widgetClassesInstantiateWithoutError() {
        assertNotNull(PlayerWidget())
        assertNotNull(LargePlayerWidget())
    }

    @Test
    fun centerCropTransformHandlesLandscapeAndPortraitScaleFitBitmaps() {
        val landscape = PlayerWidget.centerCropTransform(srcWidth = 400, srcHeight = 200, targetSizePx = 138)
        assertEquals(0.69f, landscape.scale, 0.001f)
        assertEquals(-69f, landscape.dx, 0.01f)
        assertEquals(0f, landscape.dy, 0.01f)

        val portrait = PlayerWidget.centerCropTransform(srcWidth = 200, srcHeight = 400, targetSizePx = 240)
        assertEquals(1.2f, portrait.scale, 0.001f)
        assertEquals(0f, portrait.dx, 0.01f)
        assertEquals(-120f, portrait.dy, 0.01f)
    }

    @Test
    fun dpToPxScalesCornerRadiusAcrossDensities() {
        assertEquals(14f, PlayerWidget.dpToPx(14f, density = 1f), 0.01f)
        assertEquals(42f, PlayerWidget.dpToPx(14f, density = 3f), 0.01f)
        assertEquals(56f, PlayerWidget.dpToPx(14f, density = 4f), 0.01f)
    }

    @Test
    fun pushSequencerEnsuresNewestRequestWins() {
        val sequencer = PlayerWidget.PushSequencer()
        val first = sequencer.next()
        assertTrue(sequencer.isCurrent(first))
        val second = sequencer.next()
        assertFalse(sequencer.isCurrent(first))
        assertTrue(sequencer.isCurrent(second))
    }

    @Test
    fun manifestExposesOnlyAppWidgetUpdateOnWidgetsAndUnexportsWidgetActionReceiver() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).firstOrNull { it.isFile }
        assertNotNull("Expected AndroidManifest.xml to exist", manifestFile)

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile!!)
        val receivers = doc.getElementsByTagName("receiver")
        val byName = mutableMapOf<String, Element>()
        for (i in 0 until receivers.length) {
            val el = receivers.item(i) as Element
            byName[el.getAttribute("android:name")] = el
        }

        fun receiverActions(el: Element): List<String> {
            val actions = mutableListOf<String>()
            val actionNodes = el.getElementsByTagName("action")
            for (i in 0 until actionNodes.length) {
                val a = actionNodes.item(i) as Element
                actions += a.getAttribute("android:name")
            }
            return actions
        }

        val playerWidget = byName[".playback.PlayerWidget"]
        assertNotNull("PlayerWidget receiver must be declared", playerWidget)
        assertEquals("true", playerWidget!!.getAttribute("android:exported"))
        assertEquals(
            listOf("android.appwidget.action.APPWIDGET_UPDATE"),
            receiverActions(playerWidget),
        )

        val largeWidget = byName[".playback.LargePlayerWidget"]
        assertNotNull("LargePlayerWidget receiver must be declared", largeWidget)
        assertEquals("true", largeWidget!!.getAttribute("android:exported"))
        assertEquals(
            listOf("android.appwidget.action.APPWIDGET_UPDATE"),
            receiverActions(largeWidget),
        )

        val actionReceiver = byName[".playback.WidgetActionReceiver"]
        assertNotNull("WidgetActionReceiver must be declared in AndroidManifest.xml", actionReceiver)
        assertEquals("false", actionReceiver!!.getAttribute("android:exported"))
        assertEquals(0, actionReceiver.getElementsByTagName("intent-filter").length)
    }

    @Test
    fun playerWidgetDoesNotHandleTransportBroadcastsOnExportedReceiver() {
        val hasOnReceive = PlayerWidget::class.java.declaredMethods.any { it.name == "onReceive" }
        assertFalse(
            "Exported PlayerWidget must not override onReceive for custom transport actions",
            hasOnReceive,
        )
    }

    @Test
    fun widgetActionReceiverClassIsNonWidgetBroadcastReceiver() {
        val cls = PlayerWidget.actionReceiverClass
        assertEquals(WidgetActionReceiver::class.java, cls)
        assertNotEquals(PlayerWidget::class.java, cls)
        assertTrue(BroadcastReceiver::class.java.isAssignableFrom(cls))
        assertNotNull(WidgetActionReceiver())
    }

    @Test
    fun pendingIntentWiringUsesImmutableFlagsAndDistinctRequestCodes() {
        assertTrue(
            (PlayerWidget.WIDGET_PENDING_INTENT_FLAGS and PendingIntent.FLAG_IMMUTABLE) != 0,
        )
        assertTrue(
            (PlayerWidget.WIDGET_PENDING_INTENT_FLAGS and PendingIntent.FLAG_UPDATE_CURRENT) != 0,
        )
        val requestCodes = setOf(
            PlayerWidget.ACTION_PREV.hashCode(),
            PlayerWidget.ACTION_TOGGLE.hashCode(),
            PlayerWidget.ACTION_NEXT.hashCode(),
        )
        assertEquals(3, requestCodes.size)
    }

    @Test
    fun executeTransportActionDispatchesPlaybackAndIgnoresUnknownActions() {
        val calls = mutableListOf<String>()
        var playing = false
        val player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "isPlaying" -> playing
                else -> {
                    calls += method.name
                    null
                }
            }
        } as Player

        assertTrue(PlayerWidget.executeTransportAction(PlayerWidget.ACTION_TOGGLE, player))
        playing = true
        assertTrue(PlayerWidget.executeTransportAction(PlayerWidget.ACTION_TOGGLE, player))
        assertTrue(PlayerWidget.executeTransportAction(PlayerWidget.ACTION_NEXT, player))
        assertTrue(PlayerWidget.executeTransportAction(PlayerWidget.ACTION_PREV, player))

        assertEquals(
            listOf("play", "pause", "seekToNextMediaItem", "seekToPreviousMediaItem"),
            calls,
        )

        calls.clear()
        assertFalse(PlayerWidget.executeTransportAction(null, player))
        assertFalse(PlayerWidget.executeTransportAction("android.appwidget.action.APPWIDGET_UPDATE", player))
        assertFalse(PlayerWidget.executeTransportAction("com.evil.SPOOF", player))
        assertTrue(calls.isEmpty())
    }
}
