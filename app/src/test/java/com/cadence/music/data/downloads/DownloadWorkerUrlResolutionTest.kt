package com.cadence.music.data.downloads

import com.cadence.music.data.db.DownloadEntity
import com.cadence.music.data.db.TrackEntity
import com.cadence.music.data.source.HttpStatusException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DownloadWorkerUrlResolutionTest {

    private fun sampleTrack() = TrackEntity(
        id = 7L,
        sourceId = "plex",
        serverId = "p1:plex:101",
        title = "Song",
        artistName = "Artist",
        albumName = "Album",
        albumNorm = "album::artist",
        albumKey = "p1:plex:alb1",
        path = "file:///downloads/old.mp3",
        durationMs = 180_000L,
        trackNumber = 1,
    )

    private fun sampleRow(attempts: Int = 0) = DownloadEntity(
        trackServerId = "p1:plex:101",
        sourceId = "plex",
        status = DownloadStatus.QUEUED,
        bytesDone = 0L,
        totalBytes = 12_345L,
        attempts = attempts,
    )

    @Test
    fun `valid downloadUrl returns Ready without triggering failure handlers`() = runBlocking {
        val result = resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(),
            hasPreservedCurrent = true,
            isInterrupted = { false },
            isCancelled = { false },
            fetchUrl = { "https://plex.example.com/library/parts/1/file.flac?X-Plex-Token=abc" },
            onSwitchActiveUrl = { error("unexpected switch") },
            onInvalidateToken = { error("unexpected invalidate") },
            onRequeueWithBackoff = { _, _, _, _ -> error("unexpected requeue") },
            onMarkFailed = { _, _, _, _ -> error("unexpected fail") },
            onDiscardPartial = { error("unexpected discard") },
        )

        assertEquals(
            DownloadUrlResolution.Ready("https://plex.example.com/library/parts/1/file.flac?X-Plex-Token=abc"),
            result,
        )
    }

    @Test
    fun `null downloadUrl marks failed with clearPath false and continues drain`() = runBlocking {
        var failedMessage: String? = null
        var failedClearPath: Boolean? = null
        var invalidated: String? = null
        var discarded = false

        val result = resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(),
            hasPreservedCurrent = false,
            isInterrupted = { false },
            isCancelled = { false },
            fetchUrl = { null },
            onSwitchActiveUrl = {},
            onInvalidateToken = { invalidated = it },
            onRequeueWithBackoff = { _, _, _, _ -> error("unexpected requeue") },
            onMarkFailed = { _, msg, clearPath, _ ->
                failedMessage = msg
                failedClearPath = clearPath
            },
            onDiscardPartial = { discarded = true },
        )

        assertEquals(DownloadUrlResolution.Done(DownloadOutcome.CONTINUE), result)
        assertEquals("server is not configured", failedMessage)
        assertEquals(false, failedClearPath)
        assertNull(invalidated)
        assertFalse(discarded)
    }

    @Test
    fun `transient IOException switches active url and requeues with backoff without marking failed`() = runBlocking {
        var switched = false
        var requeuedError: String? = null
        var requeuedAttempts: Int? = null
        var requeuedAt: Long? = null
        var discarded = false
        var failed = false

        val result = resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(attempts = 0),
            hasPreservedCurrent = true,
            isInterrupted = { false },
            isCancelled = { false },
            fetchUrl = { throw IOException("connect timed out") },
            onSwitchActiveUrl = { switched = true },
            onInvalidateToken = { error("unexpected invalidate") },
            onRequeueWithBackoff = { _, msg, attempts, nextAttemptAt ->
                requeuedError = msg
                requeuedAttempts = attempts
                requeuedAt = nextAttemptAt
            },
            onMarkFailed = { _, _, _, _ -> failed = true },
            onDiscardPartial = { discarded = true },
            nowMs = { 1_000L },
        )

        assertEquals(DownloadUrlResolution.Done(DownloadOutcome.CONTINUE), result)
        assertTrue(switched)
        assertEquals("connect timed out", requeuedError)
        assertEquals(1, requeuedAttempts)
        assertEquals(1_000L + backoffMillis(1), requeuedAt)
        assertFalse(discarded)
        assertFalse(failed)
    }

    @Test
    fun `retryable HttpStatusException 408 425 429 and 5xx requeue with backoff without switching active url`() = runBlocking {
        for (code in listOf(408, 425, 429, 500, 503)) {
            var switched = false
            var requeuedError: String? = null
            var requeuedAttempts: Int? = null
            var requeuedAt: Long? = null
            var failed = false

            val result = resolveDownloadUrl(
                track = sampleTrack(),
                prior = sampleRow(attempts = 1),
                hasPreservedCurrent = false,
                isInterrupted = { false },
                isCancelled = { false },
                fetchUrl = { throw HttpStatusException(code, "HTTP $code") },
                onSwitchActiveUrl = { switched = true },
                onInvalidateToken = { error("unexpected invalidate") },
                onRequeueWithBackoff = { _, msg, attempts, nextAttemptAt ->
                    requeuedError = msg
                    requeuedAttempts = attempts
                    requeuedAt = nextAttemptAt
                },
                onMarkFailed = { _, _, _, _ -> failed = true },
                onDiscardPartial = {},
                nowMs = { 5_000L },
            )

            assertEquals("code $code", DownloadUrlResolution.Done(DownloadOutcome.CONTINUE), result)
            assertFalse("code $code must not switch active url", switched)
            assertEquals("HTTP $code", requeuedError)
            assertEquals(2, requeuedAttempts)
            assertEquals(5_000L + backoffMillis(2), requeuedAt)
            assertFalse(failed)
        }
    }

    @Test
    fun `transient 5xx exhausting max attempts discards partial and marks failed`() = runBlocking {
        var discarded = false
        var failedMessage: String? = null
        var failedClearPath: Boolean? = null
        var failedAttempts: Int? = null

        val result = resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(attempts = 2),
            hasPreservedCurrent = false,
            isInterrupted = { false },
            isCancelled = { false },
            fetchUrl = { throw HttpStatusException(502, "HTTP 502") },
            onSwitchActiveUrl = {},
            onInvalidateToken = { error("unexpected invalidate") },
            onRequeueWithBackoff = { _, _, _, _ -> error("unexpected requeue") },
            onMarkFailed = { _, msg, clearPath, attempts ->
                failedMessage = msg
                failedClearPath = clearPath
                failedAttempts = attempts
            },
            onDiscardPartial = { discarded = true },
        )

        assertEquals(DownloadUrlResolution.Done(DownloadOutcome.CONTINUE), result)
        assertTrue(discarded)
        assertEquals("HTTP 502", failedMessage)
        assertEquals(true, failedClearPath)
        assertEquals(3, failedAttempts)
    }

    @Test
    fun `permanent 404 and 410 mark failed, invalidate album token, and continue drain`() = runBlocking {
        for (code in listOf(404, 410)) {
            var invalidated: String? = null
            var failedMessage: String? = null
            var failedClearPath: Boolean? = null
            var discarded = false

            val result = resolveDownloadUrl(
                track = sampleTrack(),
                prior = sampleRow(attempts = 0),
                hasPreservedCurrent = false,
                isInterrupted = { false },
                isCancelled = { false },
                fetchUrl = { throw HttpStatusException(code, "Bale API error $code: not found") },
                onSwitchActiveUrl = { error("unexpected url switch") },
                onInvalidateToken = { invalidated = it },
                onRequeueWithBackoff = { _, _, _, _ -> error("unexpected requeue") },
                onMarkFailed = { _, msg, clearPath, _ ->
                    failedMessage = msg
                    failedClearPath = clearPath
                },
                onDiscardPartial = { discarded = true },
            )

            assertEquals(DownloadUrlResolution.Done(DownloadOutcome.CONTINUE), result)
            assertEquals("p1:plex:alb1", invalidated)
            assertEquals("HTTP $code", failedMessage)
            assertEquals(true, failedClearPath)
            assertTrue(discarded)
        }
    }

    @Test
    fun `permanent 401 preserves existing file path during format switch without invalidating album token`() = runBlocking {
        var invalidated = false
        var failedMessage: String? = null
        var failedClearPath: Boolean? = null

        val result = resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(),
            hasPreservedCurrent = true,
            isInterrupted = { false },
            isCancelled = { false },
            fetchUrl = { throw HttpStatusException(401, "HTTP 401") },
            onSwitchActiveUrl = {},
            onInvalidateToken = { invalidated = true },
            onRequeueWithBackoff = { _, _, _, _ -> error("unexpected requeue") },
            onMarkFailed = { _, msg, clearPath, _ ->
                failedMessage = msg
                failedClearPath = clearPath
            },
            onDiscardPartial = {},
        )

        assertEquals(DownloadUrlResolution.Done(DownloadOutcome.CONTINUE), result)
        assertFalse(invalidated)
        assertEquals("HTTP 401", failedMessage)
        assertEquals(false, failedClearPath)
    }

    @Test
    fun `interrupted worker during url resolution stops drain without burning attempts`() = runBlocking {
        var requeued = false
        var failed = false
        var switched = false

        val result = resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(attempts = 0),
            hasPreservedCurrent = false,
            isInterrupted = { true },
            isCancelled = { false },
            fetchUrl = { throw IOException("socket closed") },
            onSwitchActiveUrl = { switched = true },
            onInvalidateToken = {},
            onRequeueWithBackoff = { _, _, _, _ -> requeued = true },
            onMarkFailed = { _, _, _, _ -> failed = true },
            onDiscardPartial = {},
        )

        assertEquals(DownloadUrlResolution.Done(DownloadOutcome.STOP), result)
        assertFalse(switched)
        assertFalse(requeued)
        assertFalse(failed)
    }

    @Test
    fun `cancelled track during failing url resolution continues without requeuing or failing`() = runBlocking {
        var requeued = false
        var failed = false
        var invalidated = false

        val result = resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(),
            hasPreservedCurrent = false,
            isInterrupted = { false },
            isCancelled = { true },
            fetchUrl = { throw HttpStatusException(404, "HTTP 404") },
            onSwitchActiveUrl = { error("unexpected switch") },
            onInvalidateToken = { invalidated = true },
            onRequeueWithBackoff = { _, _, _, _ -> requeued = true },
            onMarkFailed = { _, _, _, _ -> failed = true },
            onDiscardPartial = { error("unexpected discard") },
        )

        assertEquals(DownloadUrlResolution.Done(DownloadOutcome.CONTINUE), result)
        assertFalse(requeued)
        assertFalse(failed)
        assertFalse(invalidated)
    }

    @Test(expected = CancellationException::class)
    fun `CancellationException propagates out of url resolution`(): Unit = runBlocking {
        resolveDownloadUrl(
            track = sampleTrack(),
            prior = sampleRow(),
            hasPreservedCurrent = false,
            isInterrupted = { false },
            isCancelled = { false },
            fetchUrl = { throw CancellationException("cancelled") },
            onSwitchActiveUrl = {},
            onInvalidateToken = {},
            onRequeueWithBackoff = { _, _, _, _ -> },
            onMarkFailed = { _, _, _, _ -> },
            onDiscardPartial = {},
        )
        Unit
    }
}
