package com.cadence.music.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackLogicTest {

    // ---- ReplayGain x SleepFade volume coordination ----

    @Test
    fun `replayGainMultiplier attenuates negative dB and clamps positive or invalid values`() {
        assertEquals(1.0f, replayGainMultiplier(null), 0.0001f)
        assertEquals(1.0f, replayGainMultiplier(0f), 0.0001f)
        assertEquals(1.0f, replayGainMultiplier(4.5f), 0.0001f)
        assertEquals(1.0f, replayGainMultiplier(Float.NaN), 0.0001f)
        assertEquals(0.501187f, replayGainMultiplier(-6.0f), 0.001f)
    }

    @Test
    fun `combinedVolume multiplies ReplayGain and sleep fade without clobbering`() {
        val state = PlaybackVolumeState()
        assertEquals(0.501187f, state.setReplayGainDb(-6.0f), 0.001f)

        // Sleep fade at 50% attenuates FROM the ReplayGain level, never jumping toward 1.0
        assertEquals(0.25059f, state.setFadeFactor(0.5f), 0.001f)

        // Track transitions mid-fade: ReplayGain updates while active fade remains applied
        assertEquals(0.12559f, state.setReplayGainDb(-12.0f), 0.001f)

        // Sleep timer cancels/finishes: fade returns to 1.0, ReplayGain stays intact!
        assertEquals(0.25118f, state.setFadeFactor(1.0f), 0.001f)

        // Re-fade and disable ReplayGain: active fade remains applied
        state.setFadeFactor(0.4f)
        assertEquals(0.4f, state.setReplayGainDb(null), 0.001f)
    }

    // ---- PlaybackService retry ping-pong guard ----

    @Test
    fun `retryGuard prevents ping-pong loop across PLAYLIST_CHANGED from retry replaceMediaItem`() {
        val guard = PlaybackRetryGuard()

        assertTrue(guard.beginRetry("plex:1"))
        guard.markPendingReplace("plex:1")

        // replaceMediaItem triggers PLAYLIST_CHANGED for the same mediaId before playback succeeds
        guard.onMediaItemTransition("plex:1", isPlaylistChanged = true)

        // Secondary URL also fails -> must NOT retry again!
        assertFalse(guard.beginRetry("plex:1"))
    }

    @Test
    fun `retryGuard clears on STATE_READY or transition to another track`() {
        val guard = PlaybackRetryGuard()

        assertTrue(guard.beginRetry("plex:1"))
        guard.markPendingReplace("plex:1")
        guard.onMediaItemTransition("plex:1", isPlaylistChanged = true)

        // Playback recovers and reaches STATE_READY -> future error can retry once again
        guard.onPlaybackReady("plex:1")
        assertTrue(guard.beginRetry("plex:1"))

        // User skips to a different track -> clears old track retry state
        guard.onMediaItemTransition("plex:2", isPlaylistChanged = false)
        assertTrue(guard.beginRetry("plex:1"))
    }

    @Test
    fun `retryGuard rejects stale IO replace after track changed`() {
        val guard = PlaybackRetryGuard()
        assertFalse(guard.shouldApplyReplace(currentMediaId = "plex:2", targetMediaId = "plex:1"))
        assertFalse(guard.shouldApplyReplace(currentMediaId = null, targetMediaId = "plex:1"))
        assertTrue(guard.shouldApplyReplace(currentMediaId = "plex:1", targetMediaId = "plex:1"))
    }
}
