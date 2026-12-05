package com.cadence.music.data

import com.cadence.music.data.db.AlbumEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySyncTest {

    private fun album(token: String?) = AlbumEntity(
        sourceId = "jellyfin", serverId = "srv1:alb1", title = "T", remoteCreated = token,
    )

    @Test
    fun `matching token skips the album`() {
        assertTrue(albumUnchanged(album("2024-01-01"), "2024-01-01"))
    }

    @Test
    fun `changed token refetches the album`() {
        assertFalse(albumUnchanged(album("2024-01-01"), "2024-02-02"))
    }

    @Test
    fun `null token never skips an existing album`() {
        // Emby/Jellyfin/Plex provide no change token: null == null must not
        // read as "unchanged", or new tracks in existing albums never sync.
        assertFalse(albumUnchanged(album(null), null))
    }

    @Test
    fun `unknown album is never skipped`() {
        assertFalse(albumUnchanged(null, "2024-01-01"))
    }

    private suspend fun withBaleServer(
        handler: (requestLine: String) -> Pair<Int, String>,
        block: suspend (baseUrl: String) -> Unit,
    ) {
        val ss = java.net.ServerSocket(0)
        val t = Thread {
            while (!ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val r = s.getInputStream().bufferedReader()
                    val reqLine = r.readLine() ?: return@use
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val (code, body) = handler(reqLine)
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val hdr = if (code in 300..399) {
                        "HTTP/1.1 $code Found\r\nLocation: $body\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    } else {
                        "HTTP/1.1 $code OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    }
                    s.getOutputStream().apply {
                        write(hdr.toByteArray(Charsets.US_ASCII))
                        if (code !in 300..399) write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            block("http://127.0.0.1:${ss.localPort}")
        } finally {
            ss.close()
            t.join(500)
        }
    }

    private fun baleEntry(url: String, user: String = "Bale Channel", token: String = "123:tok") =
        com.cadence.music.data.prefs.ServerEntry(
            id = "b1",
            type = com.cadence.music.data.prefs.ServerType.BALE,
            url = url,
            user = user,
            token = token,
        )

    @Test
    fun `bale downloadUrl resolves getFile on fresh instance and encodes fileId`() =
        kotlinx.coroutines.runBlocking {
            val seenReqs = mutableListOf<String>()
            withBaleServer({ req ->
                seenReqs += req
                200 to """{"ok":true,"result":{"file_path":"music/a.mp3"}}"""
            }) { base ->
                val src = com.cadence.music.data.source.bale.BaleSource(baleEntry(base))
                val url = src.downloadUrl("bale:id+with/special=")
                org.junit.Assert.assertEquals("$base/file/bot123:tok/music/a.mp3", url)
                assertTrue(seenReqs.single().contains("file_id=id%2Bwith%2Fspecial%3D"))
                // Cached on second immediate call within TTL
                val url2 = src.downloadUrl("bale:id+with/special=")
                org.junit.Assert.assertEquals(url, url2)
                org.junit.Assert.assertEquals(1, seenReqs.size)
            }
        }

    @Test
    fun `bale downloadUrl refreshes cached file_path after TTL expires`() =
        kotlinx.coroutines.runBlocking {
            var nowMs = 1_000L
            var counter = 0
            withBaleServer({ _ ->
                counter += 1
                200 to """{"ok":true,"result":{"file_path":"music/v$counter.mp3"}}"""
            }) { base ->
                val src = com.cadence.music.data.source.bale.BaleSource(
                    baleEntry(base),
                    clockMs = { nowMs },
                    fileUrlTtlMs = 5_000L,
                )
                org.junit.Assert.assertEquals("$base/file/bot123:tok/music/v1.mp3", src.downloadUrl("bale:f1"))
                nowMs = 5_999L
                org.junit.Assert.assertEquals("$base/file/bot123:tok/music/v1.mp3", src.downloadUrl("bale:f1"))
                nowMs = 6_000L
                org.junit.Assert.assertEquals("$base/file/bot123:tok/music/v2.mp3", src.downloadUrl("bale:f1"))
                org.junit.Assert.assertEquals(2, counter)
            }
        }

    @Test(expected = java.io.IOException::class)
    fun `bale listAlbums throws IOException on api error instead of returning emptyList`() =
        kotlinx.coroutines.runBlocking {
            withBaleServer({ _ -> 500 to "error" }) { base ->
                com.cadence.music.data.source.bale.BaleSource(baleEntry(base)).listAlbums()
            }
            Unit
        }

    @Test(expected = java.io.IOException::class)
    fun `bale listAlbums blocks cross-origin redirects guarding bot token`() =
        kotlinx.coroutines.runBlocking {
            val evilHit = java.util.concurrent.atomic.AtomicBoolean(false)
            val evil = java.net.ServerSocket(0)
            val evilThread = Thread {
                while (!evil.isClosed) {
                    val sock = runCatching { evil.accept() }.getOrNull() ?: break
                    evilHit.set(true)
                    sock.close()
                }
            }.apply { isDaemon = true; start() }
            try {
                withBaleServer({ _ -> 302 to "http://127.0.0.1:${evil.localPort}/steal" }) { base ->
                    try {
                        com.cadence.music.data.source.bale.BaleSource(baleEntry(base)).listAlbums()
                    } finally {
                        assertFalse(evilHit.get())
                    }
                }
            } finally {
                evil.close()
                evilThread.join(500)
            }
        }

    @Test
    fun `bale ignores Bale Channel placeholder and encodes real targetChat without empty albums`() =
        kotlinx.coroutines.runBlocking {
            val seenReqs = mutableListOf<String>()
            withBaleServer({ req ->
                seenReqs += req
                when {
                    req.contains("getUpdates") ->
                        200 to """{"ok":true,"result":[{"update_id":1,"channel_post":{"message_id":9,"chat":{"id":-100,"title":"Music","username":"my_ch"},"audio":{"file_id":"f1","title":"Song","duration":100}}},{"update_id":2,"message":{"message_id":10,"chat":{"id":999,"title":"DM"},"audio":{"file_id":"f2","title":"Other","duration":50}}}]}"""
                    req.contains("getChat") && req.contains("other_empty") ->
                        200 to """{"ok":true,"result":{"id":-200,"title":"Empty","username":"other_empty"}}"""
                    req.contains("getChat") ->
                        200 to """{"ok":true,"result":{"id":-100,"title":"Music","username":"my_ch"}}"""
                    else -> 404 to "{}"
                }
            }) { base ->
                // Placeholder "Bale Channel" must NOT hit getChat
                val placeholderSrc = com.cadence.music.data.source.bale.BaleSource(
                    baleEntry(base, user = "Bale Channel"),
                )
                val allAlbums = placeholderSrc.listAlbums()
                org.junit.Assert.assertEquals(2, allAlbums.size)
                assertFalse(seenReqs.any { it.contains("getChat") })

                seenReqs.clear()
                // Configured targetChat must URL-encode chat_id and filter to that chat
                val targetedSrc = com.cadence.music.data.source.bale.BaleSource(
                    baleEntry(base, user = "@my_ch"),
                )
                val filtered = targetedSrc.listAlbums()
                org.junit.Assert.assertEquals(1, filtered.size)
                org.junit.Assert.assertEquals("bale:chat:-100", filtered[0].key)
                assertTrue(seenReqs.any { it.contains("chat_id=%40my_ch") })

                // Target chat with zero tracks must NOT create a 0-track empty album
                val emptySrc = com.cadence.music.data.source.bale.BaleSource(
                    baleEntry(base, user = "@other_empty"),
                )
                assertTrue(emptySrc.listAlbums().isEmpty())
            }
        }

    private fun fakeSource(
        onAlbums: suspend () -> List<com.cadence.music.data.source.Album> = { emptyList() },
        onTracks: suspend (String) -> List<com.cadence.music.data.source.Track> = { emptyList() },
    ) = object : com.cadence.music.data.source.MusicSource {
        override val id = "jellyfin"
        override suspend fun listAlbums() = onAlbums()
        override suspend fun albumTracksByKey(albumKey: String) = onTracks(albumKey)
        override suspend fun streamUrl(track: com.cadence.music.data.source.Track): String? = null
    }

    @Test
    fun `listAlbumsWithFailover calls primary once without double-call when no secondaryUrl`() =
        kotlinx.coroutines.runBlocking {
            var calls = 0
            val entry = com.cadence.music.data.prefs.ServerEntry(
                id = "j1",
                type = com.cadence.music.data.prefs.ServerType.JELLYFIN,
                url = "https://primary.local",
                user = "u",
                secondaryUrl = null,
            )
            val thrown = runCatching {
                listAlbumsWithFailover(
                    entry = entry,
                    activeUrl = entry.url,
                    sourceFor = {
                        fakeSource(onAlbums = {
                            calls += 1
                            throw java.io.IOException("boom")
                        })
                    },
                    onAdopted = {},
                )
            }.exceptionOrNull()
            assertTrue(thrown is java.io.IOException)
            org.junit.Assert.assertEquals(1, calls)
        }

    @Test
    fun `listAlbumsWithFailover switches to secondaryUrl when primary fails`() =
        kotlinx.coroutines.runBlocking {
            val entry = com.cadence.music.data.prefs.ServerEntry(
                id = "j1",
                type = com.cadence.music.data.prefs.ServerType.JELLYFIN,
                url = "https://primary.local",
                user = "u",
                secondaryUrl = "https://backup.local",
            )
            val expectedAlbum = com.cadence.music.data.source.Album("jelly:a1", "jellyfin", "Alb", "Art", 2024)
            var adopted: String? = null
            val (_, albums) = listAlbumsWithFailover(
                entry = entry,
                activeUrl = entry.url,
                sourceFor = { e ->
                    if (e.url == "https://primary.local") {
                        fakeSource(onAlbums = { throw java.io.IOException("primary down") })
                    } else {
                        fakeSource(onAlbums = { listOf(expectedAlbum) })
                    }
                },
                onAdopted = { adopted = it },
            )
            org.junit.Assert.assertEquals(listOf(expectedAlbum), albums)
            org.junit.Assert.assertEquals("https://backup.local", adopted)
        }

    @Test
    fun `listAlbumsWithFailover blocks https to http downgrade unless allowInsecureHttpFallback is true`() =
        kotlinx.coroutines.runBlocking {
            val baseEntry = com.cadence.music.data.prefs.ServerEntry(
                id = "j1",
                type = com.cadence.music.data.prefs.ServerType.JELLYFIN,
                url = "https://wan.example.com",
                user = "u",
                secondaryUrl = "http://lan.local",
                allowInsecureHttpFallback = false,
            )
            var secondaryHit = false
            var adopted: String? = null
            val thrown = runCatching {
                listAlbumsWithFailover(
                    entry = baseEntry,
                    activeUrl = baseEntry.url,
                    sourceFor = { e ->
                        if (e.url == "http://lan.local") secondaryHit = true
                        fakeSource(onAlbums = { throw java.io.IOException("wan down") })
                    },
                    onAdopted = { adopted = it },
                )
            }.exceptionOrNull()
            assertTrue(thrown is java.io.IOException)
            assertFalse(secondaryHit)
            org.junit.Assert.assertNull(adopted)

            val expectedAlbum = com.cadence.music.data.source.Album("jelly:a1", "jellyfin", "Alb", "Art", 2024)
            val (_, albums) = listAlbumsWithFailover(
                entry = baseEntry.copy(allowInsecureHttpFallback = true),
                activeUrl = baseEntry.url,
                sourceFor = { e ->
                    if (e.url == "https://wan.example.com") {
                        fakeSource(onAlbums = { throw java.io.IOException("wan down") })
                    } else {
                        fakeSource(onAlbums = { listOf(expectedAlbum) })
                    }
                },
                onAdopted = { adopted = it },
            )
            org.junit.Assert.assertEquals(listOf(expectedAlbum), albums)
            org.junit.Assert.assertEquals("http://lan.local", adopted)
        }

    @Test
    fun `streamUrlWithFailover blocks https to http unless allowInsecureHttpFallback is true`() =
        kotlinx.coroutines.runBlocking {
            val track = com.cadence.music.data.source.Track("j1:t1", "jellyfin", "Song", "Art", "Alb", "j1:a1", 1000, null)
            val baseEntry = com.cadence.music.data.prefs.ServerEntry(
                id = "j1",
                type = com.cadence.music.data.prefs.ServerType.JELLYFIN,
                url = "https://wan.example.com",
                user = "u",
                secondaryUrl = "http://lan.local",
                allowInsecureHttpFallback = false,
            )
            fun streamSource(urlToReturn: String?) = object : com.cadence.music.data.source.MusicSource {
                override val id = "jellyfin"
                override suspend fun streamUrl(track: com.cadence.music.data.source.Track): String? = urlToReturn
            }

            var secondaryHit = false
            var adopted: String? = null
            val blocked = streamUrlWithFailover(
                entry = baseEntry,
                activeUrl = baseEntry.url,
                track = track,
                remote = "t1",
                sourceFor = { e ->
                    if (e.url == "http://lan.local") secondaryHit = true
                    streamSource(null)
                },
                onAdopted = { adopted = it },
            )
            org.junit.Assert.assertNull(blocked)
            assertFalse(secondaryHit)
            org.junit.Assert.assertNull(adopted)

            val allowed = streamUrlWithFailover(
                entry = baseEntry.copy(allowInsecureHttpFallback = true),
                activeUrl = baseEntry.url,
                track = track,
                remote = "t1",
                sourceFor = { e ->
                    if (e.url == "https://wan.example.com") streamSource(null)
                    else streamSource("http://lan.local/stream/t1")
                },
                onAdopted = { adopted = it },
            )
            org.junit.Assert.assertEquals("http://lan.local/stream/t1", allowed)
            org.junit.Assert.assertEquals("http://lan.local", adopted)
        }

    @Test
    fun `downloadUrlWithFailover blocks https to http unless allowInsecureHttpFallback is true`() =
        kotlinx.coroutines.runBlocking {
            val baseEntry = com.cadence.music.data.prefs.ServerEntry(
                id = "j1",
                type = com.cadence.music.data.prefs.ServerType.JELLYFIN,
                url = "https://wan.example.com",
                user = "u",
                secondaryUrl = "http://lan.local",
                allowInsecureHttpFallback = false,
            )
            fun dlSource(fail: Boolean, url: String = "") = object : com.cadence.music.data.source.MusicSource {
                override val id = "jellyfin"
                override suspend fun streamUrl(track: com.cadence.music.data.source.Track): String? = null
                override suspend fun downloadUrl(songId: String, format: String, bitrate: Int): String? {
                    if (fail) throw java.io.IOException("wan unreachable")
                    return url
                }
            }

            var secondaryHit = false
            var adopted: String? = null
            val thrown = runCatching {
                downloadUrlWithFailover(
                    entry = baseEntry,
                    activeUrl = baseEntry.url,
                    remote = "t1",
                    format = "raw",
                    bitrate = 0,
                    sourceFor = { e ->
                        if (e.url == "http://lan.local") secondaryHit = true
                        dlSource(fail = true)
                    },
                    onAdopted = { adopted = it },
                )
            }.exceptionOrNull()
            assertTrue(thrown is java.io.IOException)
            assertFalse(secondaryHit)
            org.junit.Assert.assertNull(adopted)

            val allowed = downloadUrlWithFailover(
                entry = baseEntry.copy(allowInsecureHttpFallback = true),
                activeUrl = baseEntry.url,
                remote = "t1",
                format = "raw",
                bitrate = 0,
                sourceFor = { e ->
                    if (e.url == "https://wan.example.com") dlSource(fail = true)
                    else dlSource(fail = false, url = "http://lan.local/dl/t1")
                },
                onAdopted = { adopted = it },
            )
            org.junit.Assert.assertEquals("http://lan.local/dl/t1", allowed)
            org.junit.Assert.assertEquals("http://lan.local", adopted)
        }

    @Test
    fun `pingWithFailover blocks https to http unless allowInsecureHttpFallback is true`() =
        kotlinx.coroutines.runBlocking {
            val baseEntry = com.cadence.music.data.prefs.ServerEntry(
                id = "j1",
                type = com.cadence.music.data.prefs.ServerType.JELLYFIN,
                url = "https://wan.example.com",
                user = "u",
                secondaryUrl = "http://lan.local",
                allowInsecureHttpFallback = false,
            )
            fun pingSource(ok: Boolean) = object : com.cadence.music.data.source.MusicSource {
                override val id = "jellyfin"
                override suspend fun streamUrl(track: com.cadence.music.data.source.Track): String? = null
                override suspend fun ping(): Boolean = ok
            }

            var secondaryHit = false
            var adopted: String? = null
            val blocked = pingWithFailover(
                entry = baseEntry,
                sourceFor = { e ->
                    if (e.url == "http://lan.local") secondaryHit = true
                    pingSource(false)
                },
                onAdopted = { adopted = it },
            )
            assertFalse(blocked)
            assertFalse(secondaryHit)
            org.junit.Assert.assertNull(adopted)

            val allowed = pingWithFailover(
                entry = baseEntry.copy(allowInsecureHttpFallback = true),
                sourceFor = { e ->
                    if (e.url == "https://wan.example.com") pingSource(false)
                    else pingSource(true)
                },
                onAdopted = { adopted = it },
            )
            assertTrue(allowed)
            org.junit.Assert.assertEquals("http://lan.local", adopted)
        }

    @Test
    fun `repairRunningDownloads deletes orphaned RUNNING rows without track and requeues inactive rows`() =
        kotlinx.coroutines.runBlocking {
            val liveTrack = com.cadence.music.data.db.TrackEntity(
                id = 10L, sourceId = "subsonic", serverId = "s1:live", title = "Live",
                path = null, durationMs = 1000L, trackNumber = 1,
            )
            val activeTrack = com.cadence.music.data.db.TrackEntity(
                id = 20L, sourceId = "subsonic", serverId = "s1:active", title = "Active",
                path = null, durationMs = 1000L, trackNumber = 2,
            )
            val orphanRow = com.cadence.music.data.db.DownloadEntity(
                trackServerId = "s1:deleted", sourceId = "subsonic",
                status = com.cadence.music.data.downloads.DownloadStatus.RUNNING,
            )
            val interruptedRow = com.cadence.music.data.db.DownloadEntity(
                trackServerId = "s1:live", sourceId = "subsonic",
                status = com.cadence.music.data.downloads.DownloadStatus.RUNNING,
            )
            val activeRow = com.cadence.music.data.db.DownloadEntity(
                trackServerId = "s1:active", sourceId = "subsonic",
                status = com.cadence.music.data.downloads.DownloadStatus.RUNNING,
            )

            val deletedOrphans = mutableListOf<String>()
            val requeued = mutableListOf<String>()
            val repaired = repairRunningDownloads(
                running = listOf(orphanRow, interruptedRow, activeRow),
                tracksByKey = mapOf(
                    "subsonic:s1:live" to liveTrack,
                    "subsonic:s1:active" to activeTrack,
                ),
                isActive = { id -> id == activeTrack.id },
                onOrphan = { deletedOrphans += it.trackServerId },
                onRequeue = { requeued += it.trackServerId },
            )

            org.junit.Assert.assertEquals(2, repaired)
            org.junit.Assert.assertEquals(listOf("s1:deleted"), deletedOrphans)
            org.junit.Assert.assertEquals(listOf("s1:live"), requeued)
        }

    @Test
    fun `syncAlbumsWithRetry retries failedKeys once and reports persistent failures`() =
        kotlinx.coroutines.runBlocking {
            val a1 = com.cadence.music.data.source.Album("jelly:1", "jellyfin", "One", "Art", 2024)
            val a2 = com.cadence.music.data.source.Album("jelly:2", "jellyfin", "Two", "Art", 2024)
            val a3 = com.cadence.music.data.source.Album("jelly:3", "jellyfin", "Three", "Art", 2024)
            val t1 = com.cadence.music.data.source.Track("jelly:t1", "jellyfin", "S1", "Art", "One", "jelly:1", 1000, null)
            val t2 = com.cadence.music.data.source.Track("jelly:t2", "jellyfin", "S2", "Art", "Two", "jelly:2", 1000, null)
            var a2Attempts = 0
            val stored = mutableListOf<String>()
            val err = syncAlbumsWithRetry(
                source = fakeSource(onTracks = { key ->
                    when (key) {
                        "jelly:1" -> listOf(t1)
                        "jelly:2" -> {
                            a2Attempts += 1
                            if (a2Attempts == 1) throw java.io.IOException("transient")
                            listOf(t2)
                        }
                        else -> throw java.io.IOException("always fails")
                    }
                }),
                remoteAlbums = listOf(a1, a2, a3),
                isUnchanged = { false },
                onAlbumTracks = { alb, _ -> stored += alb.key },
            )
            org.junit.Assert.assertEquals(2, a2Attempts)
            org.junit.Assert.assertEquals(listOf("jelly:1", "jelly:2"), stored)
            assertTrue(err is java.io.IOException)
        }

    @Test
    fun `mergeAlbumWrite preserves stats across albumKey changes and relinks via trackFingerprint`() {
        val movedTrack = com.cadence.music.data.db.TrackEntity(
            id = 42L,
            sourceId = "subsonic",
            serverId = "s1:sub:t1",
            title = "Track One",
            artistName = "Artist",
            albumName = "Old Album",
            albumNorm = "old album::artist",
            albumKey = "s1:sub:oldAlb",
            path = "file:///dl/t1.mp3",
            durationMs = 180_000L,
            trackNumber = 1,
            replayGainDb = -4.2f,
            playCount = 9,
            lastPlayed = 55_000L,
            starred = true,
        )
        val retaggedTrack = com.cadence.music.data.db.TrackEntity(
            id = 99L,
            sourceId = "subsonic",
            serverId = "s1:sub:oldId2",
            title = "Retagged Song",
            artistName = "Artist",
            albumName = "New Album",
            albumNorm = "new album::artist",
            albumKey = "s1:sub:newAlb",
            path = "file:///dl/t2.mp3",
            durationMs = 200_000L,
            trackNumber = 2,
            playCount = 3,
            lastPlayed = 77_000L,
            starred = false,
        )
        val goneTrack = com.cadence.music.data.db.TrackEntity(
            id = 101L,
            sourceId = "subsonic",
            serverId = "s1:sub:deleted",
            title = "Deleted Song",
            artistName = "Artist",
            albumName = "New Album",
            albumNorm = "new album::artist",
            albumKey = "s1:sub:newAlb",
            path = null,
            durationMs = 120_000L,
            trackNumber = 3,
        )

        val remoteAlbum = com.cadence.music.data.source.Album("sub:newAlb", "subsonic", "New Album", "Artist", 2024)
        val remoteTracks = listOf(
            com.cadence.music.data.source.Track(
                key = "sub:t1", sourceId = "subsonic", title = "Track One", artist = "Artist",
                album = "New Album", albumKey = "sub:newAlb", durationMs = 180_000L,
                localPath = null, starred = true, trackNumber = 4,
            ),
            com.cadence.music.data.source.Track(
                key = "sub:newId2", sourceId = "subsonic", title = "  retagged song ", artist = "Artist feat. Guest",
                album = "New Album", albumKey = "sub:newAlb", durationMs = 200_400L,
                localPath = null, starred = false, trackNumber = 5,
            ),
        )

        val write = mergeAlbumWrite(
            entryId = "s1",
            sourceId = "subsonic",
            album = remoteAlbum,
            tracks = remoteTracks,
            existingAlbum = null,
            existingAlbumTracks = listOf(retaggedTrack, goneTrack),
            existingByServerId = mapOf(movedTrack.serverId to movedTrack),
        )

        org.junit.Assert.assertEquals(2, write.tracks.size)
        // Moved across albumKey -> id/stats/path/RG preserved + trackNumber updated
        org.junit.Assert.assertEquals(42L, write.tracks[0].id)
        org.junit.Assert.assertEquals("file:///dl/t1.mp3", write.tracks[0].path)
        org.junit.Assert.assertEquals(9, write.tracks[0].playCount)
        org.junit.Assert.assertEquals(-4.2f, write.tracks[0].replayGainDb!!, 0.001f)
        org.junit.Assert.assertEquals(4, write.tracks[0].trackNumber)

        // Retagged with new serverId -> relinked via trackFingerprint
        org.junit.Assert.assertEquals(99L, write.tracks[1].id)
        org.junit.Assert.assertEquals("s1:sub:newId2", write.tracks[1].serverId)
        org.junit.Assert.assertEquals("file:///dl/t2.mp3", write.tracks[1].path)
        org.junit.Assert.assertEquals(3, write.tracks[1].playCount)
        org.junit.Assert.assertEquals(5, write.tracks[1].trackNumber)
        org.junit.Assert.assertEquals(listOf("s1:sub:oldId2" to "s1:sub:newId2"), write.relinkedIds)
        org.junit.Assert.assertEquals(listOf(goneTrack), write.removedTracks)
    }

    @Test
    fun `bale sync appends and merges tracks without pruning older rolled-out updates`() {
        val existingOlder = com.cadence.music.data.db.TrackEntity(
            id = 5L,
            sourceId = "bale",
            serverId = "b1:bale:old1",
            title = "Older Track",
            artistName = "Channel",
            albumName = "Channel",
            albumNorm = "channel::channel",
            albumKey = "b1:bale:chat:-100",
            path = null,
            durationMs = 150_000L,
            trackNumber = 0,
        )
        val remoteAlbum = com.cadence.music.data.source.Album("bale:chat:-100", "b1", "Channel", "Bale", null)
        val newerTrack = com.cadence.music.data.source.Track(
            key = "bale:new2", sourceId = "b1", title = "Newer Track", artist = "Channel",
            album = "Channel", albumKey = "bale:chat:-100", durationMs = 160_000L, localPath = null,
        )
        val write = mergeAlbumWrite(
            entryId = "b1",
            sourceId = "bale",
            album = remoteAlbum,
            tracks = listOf(newerTrack),
            existingAlbum = null,
            existingAlbumTracks = listOf(existingOlder),
            existingByServerId = mapOf(existingOlder.serverId to existingOlder),
        )
        assertTrue(write.removedTracks.isEmpty())
        assertFalse(shouldPruneDeletedAlbums("bale"))
        assertTrue(shouldPruneDeletedAlbums("subsonic"))
    }

    @Test
    fun `syncWorkResult retries transient errors and fails permanent ones`() {
        org.junit.Assert.assertEquals(
            androidx.work.ListenableWorker.Result.success(),
            syncWorkResult(SyncOutcome.SUCCESS, runAttemptCount = 0),
        )
        org.junit.Assert.assertEquals(
            androidx.work.ListenableWorker.Result.retry(),
            syncWorkResult(SyncOutcome.TRANSIENT_ERROR, runAttemptCount = 0),
        )
        org.junit.Assert.assertEquals(
            androidx.work.ListenableWorker.Result.failure(),
            syncWorkResult(SyncOutcome.TRANSIENT_ERROR, runAttemptCount = 5),
        )
        org.junit.Assert.assertEquals(
            androidx.work.ListenableWorker.Result.failure(),
            syncWorkResult(SyncOutcome.PERMANENT_ERROR, runAttemptCount = 0),
        )
        assertTrue(isTransientSyncError(java.io.IOException("timeout")))
        assertTrue(isTransientSyncError(com.cadence.music.data.source.HttpStatusException(503, "503")))
        assertFalse(isTransientSyncError(com.cadence.music.data.source.HttpStatusException(401, "401")))
        assertFalse(isTransientSyncError(kotlinx.coroutines.CancellationException("cancelled")))
    }

    @Test
    fun `localMediaProjection excludes GENRE on API 29 Q, includes on API 30 R, and drops DATA`() {
        val qProj = com.cadence.music.data.source.localMediaProjection(android.os.Build.VERSION_CODES.Q).toSet()
        assertFalse(qProj.contains(android.provider.MediaStore.Audio.Media.GENRE))
        assertFalse(qProj.contains("album_artist"))
        assertFalse(qProj.contains(android.provider.MediaStore.Audio.Media.DATA))
        assertTrue(qProj.contains(android.provider.MediaStore.Audio.Media.TRACK))
        assertTrue(qProj.contains(android.provider.MediaStore.Audio.Media.DATE_MODIFIED))

        val rProj = com.cadence.music.data.source.localMediaProjection(android.os.Build.VERSION_CODES.R).toSet()
        assertTrue(rProj.contains(android.provider.MediaStore.Audio.Media.GENRE))
        assertTrue(rProj.contains("album_artist"))
        assertFalse(rProj.contains(android.provider.MediaStore.Audio.Media.DATA))

        org.junit.Assert.assertEquals(0, com.cadence.music.data.source.parseLocalTrackNumber(0))
        org.junit.Assert.assertEquals(4, com.cadence.music.data.source.parseLocalTrackNumber(4))
        org.junit.Assert.assertEquals(7, com.cadence.music.data.source.parseLocalTrackNumber(2007))
    }

    @Test
    fun `shouldReadReplayGain skips unchanged scanned files and rescans modified files`() {
        val untaggedPrev = com.cadence.music.data.db.TrackEntity(
            id = 1L, sourceId = "local", serverId = "local:1", title = "T",
            path = "content://1", durationMs = 1000L, trackNumber = 1, replayGainDb = null, sizeBytes = 500L,
        )
        val taggedPrev = untaggedPrev.copy(replayGainDb = -6.2f)
        val stamp = replayGainStamp(500L, 100L)

        // Never scanned -> read
        assertTrue(shouldReadReplayGain(null, null, stamp))
        // Pre-existing untagged row without stamp -> scan once
        assertTrue(shouldReadReplayGain(untaggedPrev, null, stamp))
        // Previously scanned untagged row with matching stamp -> skip!
        assertFalse(shouldReadReplayGain(untaggedPrev, stamp, stamp))
        // File modified -> rescan!
        assertTrue(shouldReadReplayGain(untaggedPrev, stamp, replayGainStamp(501L, 100L)))
        assertTrue(shouldReadReplayGain(untaggedPrev, stamp, replayGainStamp(500L, 101L)))
        // Tagged row with no stamp or matching stamp -> skip; modified -> rescan
        assertFalse(shouldReadReplayGain(taggedPrev, null, stamp))
        assertFalse(shouldReadReplayGain(taggedPrev, stamp, stamp))
        assertTrue(shouldReadReplayGain(taggedPrev, stamp, replayGainStamp(500L, 101L)))
    }
}
