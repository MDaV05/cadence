package com.cadence.music.data

import com.cadence.music.UpdateDownloadState
import com.cadence.music.startTrackedUpdateDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UpdateDownloadStateTest {

    @Test
    fun `successful download transitions Idle to Downloading to Idle`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val state = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
            val active = HashMap<String, Job>()
            val gate = CompletableDeferred<Unit>()

            val job = startTrackedUpdateDownload(
                tag = "v0.20.0",
                assetUrl = "https://github.com/MDaV05/cadence/releases/download/v0.20.0/cadence-v0.20.0-release.apk",
                activeDownloads = active,
                scope = scope,
                state = state,
            ) {
                runBlocking { gate.await() }
            }

            assertEquals(UpdateDownloadState.Downloading("v0.20.0"), state.value)
            gate.complete(Unit)
            job.join()
            assertEquals(UpdateDownloadState.Idle, state.value)
            assertTrue(active.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `failed download surfaces Failed state and retry clears Failed to Downloading`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val state = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
            val active = HashMap<String, Job>()
            val url = "https://github.com/MDaV05/cadence/releases/download/v0.20.0/cadence-v0.20.0-release.apk"

            val failedJob = startTrackedUpdateDownload(
                tag = "v0.20.0",
                assetUrl = url,
                activeDownloads = active,
                scope = scope,
                state = state,
            ) {
                throw IOException("HTTP 502")
            }
            failedJob.join()
            assertEquals(UpdateDownloadState.Failed("v0.20.0", "HTTP 502"), state.value)
            assertTrue(active.isEmpty())

            val retryGate = CompletableDeferred<Unit>()
            val retryJob = startTrackedUpdateDownload(
                tag = "v0.20.0",
                assetUrl = url,
                activeDownloads = active,
                scope = scope,
                state = state,
            ) {
                runBlocking { retryGate.await() }
            }
            assertEquals(UpdateDownloadState.Downloading("v0.20.0"), state.value)
            retryGate.complete(Unit)
            retryJob.join()
            assertEquals(UpdateDownloadState.Idle, state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `blank failure message uses non-blank fallback and duplicate calls coalesce`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val state = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
            val active = HashMap<String, Job>()
            val url = "https://github.com/MDaV05/cadence/releases/download/v0.20.0/cadence-v0.20.0-release.apk"
            val gate = CompletableDeferred<Unit>()
            var calls = 0

            val job1 = startTrackedUpdateDownload("v0.20.0", url, active, scope, state) {
                calls++
                runBlocking { gate.await() }
                throw IllegalStateException("   ")
            }
            val job2 = startTrackedUpdateDownload("v0.20.0", url, active, scope, state) {
                calls++
            }
            assertSame(job1, job2)
            gate.complete(Unit)
            job1.join()
            assertEquals(1, calls)
            val failed = state.value as UpdateDownloadState.Failed
            assertEquals("v0.20.0", failed.tag)
            assertTrue(failed.message.isNotBlank())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `cancellation resets state to Idle instead of Failed`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val state = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
            val active = HashMap<String, Job>()
            val url = "https://github.com/MDaV05/cadence/releases/download/v0.20.0/cadence-v0.20.0-release.apk"

            val job = startTrackedUpdateDownload("v0.20.0", url, active, scope, state) {
                throw CancellationException("cancelled")
            }
            job.join()
            assertEquals(UpdateDownloadState.Idle, state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `unsafe tag and untrusted url throw synchronously without altering state`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val state = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
            val active = HashMap<String, Job>()
            val validUrl = "https://github.com/MDaV05/cadence/releases/download/v0.20.0/cadence-v0.20.0-release.apk"

            val badTagErr = runCatching {
                startTrackedUpdateDownload("../evil", validUrl, active, scope, state) {}
            }.exceptionOrNull()
            assertTrue(badTagErr is IllegalArgumentException)
            assertEquals(UpdateDownloadState.Idle, state.value)

            val badUrlErr = runCatching {
                startTrackedUpdateDownload("v0.20.0", "https://evil.example.com/app.apk", active, scope, state) {}
            }.exceptionOrNull()
            assertTrue(badUrlErr is IllegalArgumentException)
            assertEquals(UpdateDownloadState.Idle, state.value)
            assertTrue(active.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
