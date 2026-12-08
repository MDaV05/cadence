package com.cadence.music.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalAudioTest {

    @Test
    fun `isSupportedExternalScheme accepts content and file case-insensitively`() {
        assertTrue(isSupportedExternalScheme("content"))
        assertTrue(isSupportedExternalScheme("file"))
        assertTrue(isSupportedExternalScheme("CONTENT"))
        assertTrue(isSupportedExternalScheme("File"))
    }

    @Test
    fun `isSupportedExternalScheme rejects null empty and remote or unsafe schemes`() {
        assertFalse(isSupportedExternalScheme(null))
        assertFalse(isSupportedExternalScheme(""))
        assertFalse(isSupportedExternalScheme("http"))
        assertFalse(isSupportedExternalScheme("https"))
        assertFalse(isSupportedExternalScheme("ftp"))
        assertFalse(isSupportedExternalScheme("javascript"))
        assertFalse(isSupportedExternalScheme("data"))
    }

    @Test
    fun `deriveFallbackTitle prefers displayName and strips extension`() {
        assertEquals("Midnight City", deriveFallbackTitle("Midnight City.flac", "12345"))
        assertEquals("Mr. Brightside", deriveFallbackTitle("Mr. Brightside.mp3", "99"))
        assertEquals(".hidden", deriveFallbackTitle(".hidden", null))
        assertEquals("song", deriveFallbackTitle("song.", null))
    }

    @Test
    fun `deriveFallbackTitle falls back to lastPathSegment and strips SAF prefixes`() {
        assertEquals("track", deriveFallbackTitle(null, "primary:Music/track.m4a"))
        assertEquals("audio_file", deriveFallbackTitle("   ", "audio_file.ogg"))
        assertEquals("12345", deriveFallbackTitle(null, "12345"))
        assertEquals("Audio Track", deriveFallbackTitle(null, null))
        assertEquals("Audio Track", deriveFallbackTitle("", "   "))
    }

    @Test
    fun `effectiveIsPlaying stays true during transient buffering when playWhenReady is true`() {
        assertTrue(effectiveIsPlaying(isPlaying = true, playWhenReady = true, playbackState = Player.STATE_READY))
        assertTrue(effectiveIsPlaying(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_BUFFERING))

        assertFalse(effectiveIsPlaying(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_BUFFERING))
        assertFalse(effectiveIsPlaying(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_ENDED))
        assertFalse(effectiveIsPlaying(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_IDLE))
        assertFalse(effectiveIsPlaying(isPlaying = false, playWhenReady = true, playbackState = Player.STATE_READY))
        assertFalse(effectiveIsPlaying(isPlaying = false, playWhenReady = false, playbackState = Player.STATE_READY))
    }

    @Test
    fun `resolveExternalMimeType skips wildcards and octet-stream and falls back to extension`() {
        assertEquals(
            "audio/flac",
            resolveExternalMimeType(
                explicitMimeType = "audio/*",
                resolverMimeType = "application/octet-stream",
                retrieverMimeType = "AUDIO/FLAC; charset=utf-8",
                fileNameHint = "track.mp3",
            ),
        )
        assertEquals(
            "audio/mp4",
            resolveExternalMimeType(
                explicitMimeType = "*/*",
                resolverMimeType = null,
                retrieverMimeType = null,
                fileNameHint = "song.m4a",
            ),
        )
        assertEquals(
            "application/ogg",
            resolveExternalMimeType(
                explicitMimeType = "application/ogg",
                resolverMimeType = "audio/mpeg",
                retrieverMimeType = null,
                fileNameHint = "song.mp3",
            ),
        )
        assertNull(
            resolveExternalMimeType(
                explicitMimeType = null,
                resolverMimeType = null,
                retrieverMimeType = null,
                fileNameHint = "no_extension",
            ),
        )
    }

    @Test
    fun `startupBuffer queues and drains PlayExternalItem in order`() {
        val item = MediaItem.Builder()
            .setMediaId("external:content://media/external/audio/media/42")
            .build()
        val buffer = StartupCommandBuffer()
        buffer.enqueue(PendingPlaybackCommand.PlayExternalItem(item))
        assertEquals(1, buffer.size)

        val drained = buffer.drain()
        assertEquals(1, drained.size)
        val cmd = drained.single() as PendingPlaybackCommand.PlayExternalItem
        assertEquals("external:content://media/external/audio/media/42", cmd.item.mediaId)
        assertEquals(0, buffer.size)
    }
}
