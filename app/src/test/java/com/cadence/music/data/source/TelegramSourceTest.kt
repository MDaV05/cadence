package com.cadence.music.data.source

import com.cadence.music.data.prefs.LibraryMode
import com.cadence.music.data.isDownloaded
import com.cadence.music.data.isIncluded
import com.cadence.music.data.prefs.ServerEntry
import com.cadence.music.data.prefs.ServerType
import com.cadence.music.data.source.telegram.TelegramAuthState
import com.cadence.music.data.source.telegram.TelegramManager
import com.cadence.music.data.source.telegram.TelegramSource
import com.cadence.music.data.source.telegram.TelegramStreamProxy
import com.cadence.music.data.sourcesFor
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class TelegramSourceTest {

    private val entry = ServerEntry(
        id = "tg1",
        type = ServerType.TELEGRAM,
        url = "me",
        user = "My Cloud Music",
        userId = "12345678",
        token = null,
        active = true,
    )

    @Test
    fun `telegram server entry round-trips through json`() {
        val json = entry.toJson()
        val restored = ServerEntry.fromJson(json)
        assertEquals(entry.id, restored.id)
        assertEquals(ServerType.TELEGRAM, restored.type)
        assertEquals("me", restored.url)
        assertEquals("My Cloud Music", restored.user)
        assertEquals("12345678", restored.userId)
        assertTrue(restored.active)
    }

    @Test
    fun `telegram source is included in api only library mode`() {
        val sources = sourcesFor(LibraryMode.API_ONLY)
        assertNotNull(sources)
        assertTrue(sources!!.contains("telegram"))
    }

    @Test
    fun `telegram tracks obey library mode inclusion predicates`() {
        val trackKey = "tg:remote_abc_123"
        // Not downloaded -> excluded in local-only, included in api-only
        assertFalse(isIncluded("telegram", null, LibraryMode.LOCAL_ONLY))
        assertTrue(isIncluded("telegram", null, LibraryMode.API_ONLY))
        assertTrue(isIncluded("telegram", null, LibraryMode.HYBRID))

        // Downloaded to local file -> included in all modes
        val localPath = "file:///data/user/0/com.cadence.music/files/downloads/tg_123.audio"
        assertTrue(isDownloaded("telegram", localPath))
        assertTrue(isIncluded("telegram", localPath, LibraryMode.LOCAL_ONLY))
        assertTrue(isIncluded("telegram", localPath, LibraryMode.API_ONLY))
        assertTrue(isIncluded("telegram", localPath, LibraryMode.HYBRID))
    }

    @Test
    fun `telegram track model formats properly`() {
        val track = Track(
            key = "tg:AQAD...",
            sourceId = "telegram",
            title = "Bohemian Rhapsody",
            artist = "Queen",
            album = "A Night at the Opera",
            albumKey = "tg:chat:12345678",
            durationMs = 354000,
            localPath = null,
            streamUrl = "http://127.0.0.1:8080/stream?remoteId=AQAD...",
        )
        assertEquals("telegram", track.sourceId)
        assertTrue(track.key.startsWith("tg:"))
        assertEquals("Queen", track.artist)
        assertEquals("Bohemian Rhapsody", track.title)
    }

    @Test
    fun `parseTelegramChatIds parses single me and numeric ids`() {
        val meOnly = com.cadence.music.data.source.telegram.parseTelegramChatIds("me", 98765L)
        assertEquals(listOf(98765L), meOnly)

        val savedOnly = com.cadence.music.data.source.telegram.parseTelegramChatIds("saved", 98765L)
        assertEquals(listOf(98765L), savedOnly)

        val numericOnly = com.cadence.music.data.source.telegram.parseTelegramChatIds("-1001234567890", 98765L)
        assertEquals(listOf(-1001234567890L), numericOnly)
    }

    @Test
    fun `parseTelegramChatIds parses multiple comma and semicolon separated ids`() {
        val multiple = com.cadence.music.data.source.telegram.parseTelegramChatIds("me, -1001234567890; 11223344", 98765L)
        assertEquals(listOf(98765L, -1001234567890L, 11223344L), multiple)

        val duplicates = com.cadence.music.data.source.telegram.parseTelegramChatIds("112233, 112233, me, saved", 98765L)
        assertEquals(listOf(112233L, 98765L), duplicates)
    }

    private fun testManager(
        ready: Boolean = true,
        rpc: (TdApi.Function<*>, (TdApi.Object) -> Unit) -> Unit = { _, cb -> cb(TdApi.Ok()) },
    ): TelegramManager {
        lateinit var emitUpdate: (TdApi.Object) -> Unit
        val tmp = Files.createTempDirectory("tg_test").toFile()
        tmp.deleteOnExit()
        val mgr = TelegramManager(
            appContext = null,
            nativeAvailable = { true },
            clientFactory = { onUpdate, _ ->
                emitUpdate = onUpdate
                Object()
            },
            rpcSender = { _, q, cb -> rpc(q, cb) },
            rpcCloser = {},
            tdDirsProvider = { File(tmp, "db") to File(tmp, "files") },
            savedProxyApplier = {},
        )
        mgr.start()
        if (ready) {
            emitUpdate(TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateReady()))
        }
        return mgr
    }

    private fun audioMsg(id: Long, thumbId: Int? = null, thumbCompleted: Boolean = false): TdApi.Message {
        val audioFile = TdApi.File(
            id.toInt(),
            1024L,
            1024L,
            TdApi.LocalFile("", true, true, false, false, 0L, 0L, 0L),
            TdApi.RemoteFile("remote_$id", "uniq_$id", false, true, 1024L),
        )
        val thumb = thumbId?.let { tid ->
            TdApi.Thumbnail(
                TdApi.ThumbnailFormatJpeg(),
                100,
                100,
                TdApi.File(
                    tid,
                    512L,
                    512L,
                    TdApi.LocalFile("", true, true, false, thumbCompleted, 0L, 0L, 0L),
                    TdApi.RemoteFile("thumb_$tid", "tuniq_$tid", false, true, 512L),
                ),
            )
        }
        val audio = TdApi.Audio(
            180,
            "Track $id",
            "Artist",
            "track_$id.mp3",
            "audio/mpeg",
            null,
            thumb,
            emptyArray(),
            audioFile,
        )
        return TdApi.Message().apply {
            this.id = id
            this.content = TdApi.MessageAudio(audio, TdApi.FormattedText())
        }
    }

    @Test
    fun `listAlbums throws when telegram manager is not ready`() = runBlocking {
        val mgr = testManager(ready = false)
        try {
            val proxy = TelegramStreamProxy(mgr)
            val source = TelegramSource(entry, mgr, proxy)
            try {
                source.listAlbums()
                fail("Expected listAlbums() to throw when TelegramManager is not ready")
            } catch (_: IllegalStateException) {
                // Expected: prevents cold-start library wipe
            } finally {
                proxy.stop()
            }
        } finally {
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `albumTracksByKey throws when telegram manager is not ready`() = runBlocking {
        val mgr = testManager(ready = false)
        try {
            val proxy = TelegramStreamProxy(mgr)
            val source = TelegramSource(entry, mgr, proxy)
            try {
                source.albumTracksByKey("tg:chat:12345678")
                fail("Expected albumTracksByKey() to throw when TelegramManager is not ready")
            } catch (_: IllegalStateException) {
                // Expected
            } finally {
                proxy.stop()
            }
        } finally {
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `listAlbums throws when me target cannot resolve user id`() = runBlocking {
        val mgr = testManager(ready = true) { q, cb ->
            when (q) {
                is TdApi.GetMe -> cb(TdApi.Error(500, "network down"))
                else -> cb(TdApi.Ok())
            }
        }
        try {
            val proxy = TelegramStreamProxy(mgr)
            val source = TelegramSource(entry.copy(userId = null, url = "me"), mgr, proxy)
            try {
                source.listAlbums()
                fail("Expected listAlbums() to throw when GetMe fails for 'me' chat target")
            } catch (_: IllegalStateException) {
                // Expected
            } finally {
                proxy.stop()
            }
        } finally {
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `getAudioMessages propagates TDLib error and handles genuine empty chat`() = runBlocking {
        var failSecondPage = true
        val mgr = testManager(ready = true) { q, cb ->
            when (q) {
                is TdApi.GetMe -> cb(TdApi.User().apply { id = 12345678L })
                is TdApi.SearchChatMessages -> {
                    if (q.fromMessageId == 0L) {
                        if (failSecondPage) {
                            cb(TdApi.FoundChatMessages(200, arrayOf(audioMsg(1L)), 99L))
                        } else {
                            cb(TdApi.FoundChatMessages(0, emptyArray(), 0L))
                        }
                    } else {
                        cb(TdApi.Error(502, "TDLib timeout"))
                    }
                }
                else -> cb(TdApi.Ok())
            }
        }
        try {
            try {
                mgr.getAudioMessages(12345678L)
                fail("Expected getAudioMessages() to propagate TDLib error instead of returning truncated list")
            } catch (_: IOException) {
                // Expected
            }
            failSecondPage = false
            assertEquals(emptyList<TdApi.Message>(), mgr.getAudioMessages(12345678L))
        } finally {
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `listAlbums paginates past 1000 audio messages without silent cap`() = runBlocking {
        val total = 1250
        val mgr = testManager(ready = true) { q, cb ->
            when (q) {
                is TdApi.GetMe -> cb(TdApi.User().apply { id = 12345678L })
                is TdApi.GetChat -> cb(TdApi.Chat().apply { id = q.chatId; title = "Saved Messages" })
                is TdApi.SearchChatMessages -> {
                    val startIdx = if (q.fromMessageId == 0L) 0 else q.fromMessageId.toInt()
                    val endIdx = minOf(total, startIdx + q.limit)
                    val msgs = (startIdx until endIdx).map { idx -> audioMsg((idx + 1).toLong()) }.toTypedArray()
                    val nextId = if (endIdx < total) endIdx.toLong() else 0L
                    cb(TdApi.FoundChatMessages(total, msgs, nextId))
                }
                else -> cb(TdApi.Ok())
            }
        }
        val proxy = TelegramStreamProxy(mgr)
        try {
            val source = TelegramSource(entry, mgr, proxy)
            val albums = source.listAlbums()
            assertEquals(1, albums.size)
            val tracks = source.albumTracksByKey("tg:chat:12345678")
            assertEquals(total, tracks.size)
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `thumb downloadFileAsync limits concurrency to at most 4 and skips completed`() = runBlocking {
        val thumbCount = 24
        val active = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val doneLatch = CountDownLatch(thumbCount)
        val requestedIds = mutableSetOf<Int>()

        val msgs = (1..thumbCount).map { i -> audioMsg(i.toLong(), thumbId = 1000 + i, thumbCompleted = false) } +
            listOf(audioMsg(999L, thumbId = 2999, thumbCompleted = true))

        val mgr = testManager(ready = true) { q, cb ->
            when (q) {
                is TdApi.GetMe -> cb(TdApi.User().apply { id = 12345678L })
                is TdApi.GetChat -> cb(TdApi.Chat().apply { id = q.chatId; title = "Saved" })
                is TdApi.SearchChatMessages -> cb(TdApi.FoundChatMessages(msgs.size, msgs.toTypedArray(), 0L))
                is TdApi.DownloadFile -> {
                    synchronized(requestedIds) { requestedIds += q.fileId }
                    val cur = active.incrementAndGet()
                    maxConcurrent.updateAndGet { prev -> maxOf(prev, cur) }
                    thread(isDaemon = true) {
                        Thread.sleep(25)
                        active.decrementAndGet()
                        cb(
                            TdApi.File(
                                q.fileId,
                                512L,
                                512L,
                                TdApi.LocalFile("", true, true, false, true, 0L, 512L, 512L),
                                TdApi.RemoteFile("thumb_${q.fileId}", "u", false, true, 512L),
                            )
                        )
                        doneLatch.countDown()
                    }
                }
                else -> cb(TdApi.Ok())
            }
        }
        val proxy = TelegramStreamProxy(mgr)
        try {
            val source = TelegramSource(entry, mgr, proxy)
            source.listAlbums()
            assertTrue("Timed out waiting for bounded thumb downloads", doneLatch.await(10, TimeUnit.SECONDS))
            assertTrue("Expected max <= 4 concurrent downloads, saw ${maxConcurrent.get()}", maxConcurrent.get() <= 4)
            assertFalse("Already-completed thumb should be skipped", requestedIds.contains(2999))
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `start resets started flag on init failure and allows retry without restart`() {
        var attempts = 0
        lateinit var emitUpdate: (TdApi.Object) -> Unit
        val mgr = TelegramManager(
            appContext = null,
            nativeAvailable = { true },
            clientFactory = { onUpdate, _ ->
                attempts++
                if (attempts == 1) throw RuntimeException("TDLib init boom")
                emitUpdate = onUpdate
                Object()
            },
            rpcSender = { _, _, cb -> cb(TdApi.Ok()) },
            rpcCloser = {},
            savedProxyApplier = {},
        )
        try {
            mgr.start()
            assertTrue(mgr.authState.value is TelegramAuthState.Error)
            mgr.start()
            assertEquals(2, attempts)
            emitUpdate(TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitPhoneNumber()))
            assertTrue(mgr.authState.value is TelegramAuthState.WaitPhoneNumber)
        } finally {
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `start resets started flag on SetTdlibParameters failure and allows retry without restart`() {
        var attempts = 0
        var emitUpdate: ((TdApi.Object) -> Unit)? = null
        val tmp = Files.createTempDirectory("tg_params_test").toFile()
        tmp.deleteOnExit()
        val mgr = TelegramManager(
            appContext = null,
            nativeAvailable = { true },
            clientFactory = { onUpdate, _ ->
                attempts++
                emitUpdate = onUpdate
                Object()
            },
            rpcSender = { _, q, cb ->
                if (q is TdApi.SetTdlibParameters && attempts == 1) {
                    cb(TdApi.Error(500, "param failure"))
                } else {
                    cb(TdApi.Ok())
                }
            },
            rpcCloser = {},
            tdDirsProvider = { File(tmp, "db") to File(tmp, "files") },
            savedProxyApplier = {},
        )
        try {
            mgr.start()
            emitUpdate!!.invoke(TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitTdlibParameters()))
            val errDeadline = System.currentTimeMillis() + 3000
            while (mgr.authState.value !is TelegramAuthState.Error && System.currentTimeMillis() < errDeadline) {
                Thread.sleep(10)
            }
            assertTrue("Expected Error state after SetTdlibParameters failure", mgr.authState.value is TelegramAuthState.Error)

            mgr.start()
            assertEquals("Expected start() to retry after param failure", 2, attempts)
            emitUpdate!!.invoke(TdApi.UpdateAuthorizationState(TdApi.AuthorizationStateWaitPhoneNumber()))
            assertTrue(mgr.authState.value is TelegramAuthState.WaitPhoneNumber)
        } finally {
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `unused TelegramAuthState WaitParameters is removed`() {
        val names = TelegramAuthState::class.java.declaredClasses.map { it.simpleName }
        assertFalse("WaitParameters should be removed as dead state", names.contains("WaitParameters"))
    }

    @Test
    fun `source returns null stream and thumb urls when proxy bind fails`() = runBlocking {
        val mgr = testManager(ready = true)
        val proxy = TelegramStreamProxy(mgr) { throw IOException("bind failed") }
        try {
            val source = TelegramSource(entry, mgr, proxy)
            val track = Track(
                key = "tg:rem1",
                sourceId = "telegram",
                title = "T",
                artist = "A",
                album = "B",
                durationMs = 1000L,
                localPath = null,
            )
            assertNull(source.streamUrl(track))
            assertNull(source.downloadUrl("tg:rem1"))
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }
}
