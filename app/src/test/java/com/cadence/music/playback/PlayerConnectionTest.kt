package com.cadence.music.playback

import com.cadence.music.data.source.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerConnectionTest {

    // ---- Inlined volume fade ramp ----

    @Test
    fun `calculateVolumeRamp above duration returns full volume`() {
        assertEquals(1.0f, calculateVolumeRamp(remainingMs = 20_000L, fadeDurationMs = 15_000L), 0.001f)
    }

    @Test
    fun `calculateVolumeRamp zero or negative returns mute`() {
        assertEquals(0.0f, calculateVolumeRamp(remainingMs = 0L, fadeDurationMs = 15_000L), 0.001f)
        assertEquals(0.0f, calculateVolumeRamp(remainingMs = -100L, fadeDurationMs = 15_000L), 0.001f)
    }

    @Test
    fun `calculateVolumeRamp midway interpolates linearly`() {
        assertEquals(0.5f, calculateVolumeRamp(remainingMs = 7_500L, fadeDurationMs = 15_000L), 0.001f)
    }

    // ---- Scrobble / listen threshold ----

    @Test
    fun `listenThresholdMs uses half duration up to 4 minutes`() {
        assertEquals(120_000L, listenThresholdMs(240_000L))
        assertEquals(240_000L, listenThresholdMs(600_000L))
        assertEquals(1_000L, listenThresholdMs(1_500L))
        assertEquals(400L, listenThresholdMs(400L))
        assertEquals(240_000L, listenThresholdMs(0L))
    }

    // ---- Pause-aware ListenTracker ----

    @Test
    fun `listenTimer pauses accumulation while paused and resumes from prior elapsed`() {
        var now = 1_000L
        val tracker = ListenTracker { now }
        val threshold = listenThresholdMs(200_000L) // 100s

        tracker.startTrack("t1", isPlaying = true, now = now)
        now += 50_000L
        assertEquals(50_000L, tracker.elapsedPlayMs(now))
        assertEquals(50_000L, tracker.remainingToThresholdMs(threshold, now))

        // Pause for 5 minutes (far past threshold in wall-clock time)
        tracker.onPlayingChanged(isPlaying = false, now = now)
        now += 300_000L
        assertEquals(50_000L, tracker.elapsedPlayMs(now))
        assertNull(tracker.remainingToThresholdMs(threshold, now))
        assertFalse(tracker.tryComplete(threshold, now))

        // Resume and play remaining 50s -> now reaches 100s
        tracker.onPlayingChanged(isPlaying = true, now = now)
        assertEquals(50_000L, tracker.remainingToThresholdMs(threshold, now))
        now += 49_999L
        assertFalse(tracker.tryComplete(threshold, now))
        now += 1L
        assertTrue(tracker.tryComplete(threshold, now))
        assertFalse(tracker.tryComplete(threshold, now)) // never double-counts
    }

    @Test
    fun `repeat-one seek-to-end before threshold does not count as played`() {
        var now = 0L
        val tracker = ListenTracker { now }
        val threshold = listenThresholdMs(240_000L) // 120s

        tracker.startTrack("t1", isPlaying = true, now = now)
        // User plays 3 seconds, seeks to 3:59, plays 1 second -> loop event fires
        now += 4_000L
        assertFalse(tracker.tryComplete(threshold, now))

        // New loop resets elapsed play time cleanly
        tracker.startTrack("t1", isPlaying = true, now = now)
        assertEquals(0L, tracker.elapsedPlayMs(now))
    }

    @Test
    fun `repeat-one loop after already counting at halfway does not double count`() {
        var now = 0L
        val tracker = ListenTracker { now }
        val threshold = listenThresholdMs(200_000L) // 100s

        tracker.startTrack("t1", isPlaying = true, now = now)
        now += 100_000L
        assertTrue(tracker.tryComplete(threshold, now))

        // Play continues to end of song (another 100s) -> loop event fires
        now += 100_000L
        assertFalse(tracker.tryComplete(threshold, now))

        // Next loop starts fresh and CAN count after another 100s
        tracker.startTrack("t1", isPlaying = true, now = now)
        now += 100_000L
        assertTrue(tracker.tryComplete(threshold, now))
    }

    // ---- Startup command buffering & empty-queue playNext ----

    @Test
    fun `startup commands buffer in FIFO order and drain once`() {
        val t1 = Track("1", "plex", "Song 1", "Artist", "Album", "a1", 180_000L, null)
        val t2 = Track("2", "plex", "Song 2", "Artist", "Album", "a1", 180_000L, null)
        val t3 = Track("3", "plex", "Song 3", "Artist", "Album", "a1", 180_000L, null)

        val buffer = StartupCommandBuffer()
        buffer.enqueue(PendingPlaybackCommand.PlayNow(emptyList(), 0)) // ignored
        assertEquals(0, buffer.size)

        buffer.enqueue(PendingPlaybackCommand.PlayNow(listOf(t1), 0))
        buffer.enqueue(PendingPlaybackCommand.PlayNext(t2))
        buffer.enqueue(PendingPlaybackCommand.AddToQueue(t3))
        assertEquals(3, buffer.size)

        val drained = buffer.drain()
        assertEquals(3, drained.size)
        assertTrue(drained[0] is PendingPlaybackCommand.PlayNow)
        assertTrue(drained[1] is PendingPlaybackCommand.PlayNext)
        assertTrue(drained[2] is PendingPlaybackCommand.AddToQueue)
        assertEquals(0, buffer.size)
    }

    @Test
    fun `playNextInsertIndex handles empty and active queues safely`() {
        assertEquals(0, playNextInsertIndex(mediaItemCount = 0, currentMediaItemIndex = 0))
        assertEquals(1, playNextInsertIndex(mediaItemCount = 3, currentMediaItemIndex = 0))
        assertEquals(3, playNextInsertIndex(mediaItemCount = 3, currentMediaItemIndex = 2))
        assertEquals(0, playNextInsertIndex(mediaItemCount = 3, currentMediaItemIndex = -1))
    }

    @Test
    fun `nowPlaying includes mediaId default`() {
        val state = NowPlaying(title = "T", mediaId = "plex:123")
        assertEquals("plex:123", state.mediaId)
    }
}
