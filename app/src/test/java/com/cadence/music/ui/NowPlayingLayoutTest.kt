package com.cadence.music.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NowPlayingLayoutTest {

    @Test
    fun nextAccentOnTrackChangeRetainsPreviousWhileResolvingNewArt() {
        val previous = Color(0xFF1ED760)
        assertEquals(
            previous,
            nextAccentOnTrackChange(
                previousAccent = previous,
                hasArtSource = true,
                resolvedAccent = null,
            ),
        )
    }

    @Test
    fun nextAccentOnTrackChangeUpdatesWhenPaletteResolves() {
        val previous = Color(0xFF1ED760)
        val resolved = Color(0xFF9D8BFF)
        assertEquals(
            resolved,
            nextAccentOnTrackChange(
                previousAccent = previous,
                hasArtSource = true,
                resolvedAccent = resolved,
            ),
        )
    }

    @Test
    fun nextAccentOnTrackChangeClearsWhenTrackHasNoArtSource() {
        val previous = Color(0xFF1ED760)
        assertNull(
            nextAccentOnTrackChange(
                previousAccent = previous,
                hasArtSource = false,
                resolvedAccent = null,
            ),
        )
        assertNull(
            nextAccentOnTrackChange(
                previousAccent = previous,
                hasArtSource = false,
                resolvedAccent = Color(0xFF9D8BFF),
            ),
        )
    }

    @Test
    fun spotifySourceHeaderUsesAlbumWhenPresentAndLibraryWhenBlankOrNull() {
        assertEquals("PLAYING FROM ALBUM", spotifySourceHeader("In Rainbows"))
        assertEquals("PLAYING FROM LIBRARY", spotifySourceHeader(null))
        assertEquals("PLAYING FROM LIBRARY", spotifySourceHeader(""))
        assertEquals("PLAYING FROM LIBRARY", spotifySourceHeader("   \t "))
    }

    @Test
    fun spotifyCoverSizeScalesWithViewportAndCapsAt350Dp() {
        assertEquals(312.dp, spotifyCoverSize(360.dp))
        assertEquals(350.dp, spotifyCoverSize(412.dp))
        assertEquals(350.dp, spotifyCoverSize(840.dp))
        assertEquals(0.dp, spotifyCoverSize(32.dp))
    }
}
