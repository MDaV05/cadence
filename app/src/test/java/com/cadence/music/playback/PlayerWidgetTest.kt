package com.cadence.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
