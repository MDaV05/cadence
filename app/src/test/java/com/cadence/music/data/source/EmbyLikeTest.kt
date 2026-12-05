package com.cadence.music.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbyLikeTest {

    private val entry = com.cadence.music.data.prefs.ServerEntry(
        id = "e1", type = com.cadence.music.data.prefs.ServerType.JELLYFIN,
        url = "https://box:8096/", user = "u", token = "tok", userId = "uid",
    )

    @Test
    fun `stream url carries api key`() {
        val s = JellyfinSource(entry)
        assertEquals("https://box:8096/Audio/abc/stream?api_key=tok", s.streamUrlFor("abc"))
    }

    @Test
    fun `cover art url`() = kotlinx.coroutines.runBlocking {
        val s = JellyfinSource(entry)
        assertEquals("https://box:8096/Items/abc/Images/Primary?api_key=tok", s.coverArtUrl("jelly:abc"))
    }

    @Test
    fun `auth header shape`() {
        val h = EmbyLikeAuthHeader(client = "Cadence", version = "0.2.0", deviceId = "d1", token = null)
        assertTrue(h.startsWith("MediaBrowser "))
        assertTrue(h.contains("Client=\"Cadence\""))
    }

    @Test
    fun `downloadUrl strips own prefix`() = kotlinx.coroutines.runBlocking {
        val j = JellyfinSource(entry)
        assertEquals("https://box:8096/Items/abc/Download?api_key=tok", j.downloadUrl("jelly:abc"))
        val e = EmbySource(entry.copy(type = com.cadence.music.data.prefs.ServerType.EMBY))
        assertEquals("https://box:8096/Items/abc/Download?api_key=tok", e.downloadUrl("emby:abc"))
    }

    @Test
    fun `embedded stream url wins over derived`() = kotlinx.coroutines.runBlocking {
        val s = JellyfinSource(entry)
        val t = Track(
            key = "jelly:abc", sourceId = "jellyfin", title = "T", artist = "A",
            album = "B", durationMs = 1, localPath = null, streamUrl = "https://cdn/x",
        )
        assertEquals("https://cdn/x", s.streamUrl(t))
    }

    private suspend fun withServer(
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
                    val hdr = "HTTP/1.1 $code OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    s.getOutputStream().apply {
                        write(hdr.toByteArray(Charsets.US_ASCII))
                        write(bytes)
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

    @Test(expected = java.io.IOException::class)
    fun `listAlbums throws IOException on http 500`() = kotlinx.coroutines.runBlocking {
        withServer({ _ -> 500 to "error" }) { base ->
            val s = JellyfinSource(entry.copy(url = base))
            s.listAlbums()
        }
        Unit
    }

    @Test(expected = java.io.IOException::class)
    fun `listAlbums throws IOException on invalid json`() = kotlinx.coroutines.runBlocking {
        withServer({ _ -> 200 to "<html>not json</html>" }) { base ->
            val s = JellyfinSource(entry.copy(url = base))
            s.listAlbums()
        }
        Unit
    }

    @Test(expected = java.io.IOException::class)
    fun `listAlbums throws IOException when second page fails instead of returning partial list`() =
        kotlinx.coroutines.runBlocking {
            withServer({ req ->
                if (req.contains("StartIndex=0")) {
                    200 to """{"Items":[{"Id":"a1","Name":"Alb1","AlbumArtist":"Art1"}]}"""
                } else {
                    503 to "unavailable"
                }
            }) { base ->
                val s = JellyfinSource(entry.copy(url = base))
                s.listAlbums()
            }
            Unit
        }

    @Test(expected = java.io.IOException::class)
    fun `albumTracksByKey throws IOException on http 500`() = kotlinx.coroutines.runBlocking {
        withServer({ _ -> 500 to "error" }) { base ->
            val s = JellyfinSource(entry.copy(url = base))
            s.albumTracksByKey("jelly:a1")
        }
        Unit
    }

    @Test
    fun `albumTracksByKey prefers Artists over AlbumArtist and handles json null`() =
        kotlinx.coroutines.runBlocking {
            withServer({ _ ->
                200 to """{
                    "Items": [
                        {
                            "Id": "t1",
                            "Name": "Track One",
                            "Artists": ["Real Track Artist"],
                            "AlbumArtist": "Compilation Artist",
                            "Album": "Mix",
                            "AlbumId": null,
                            "RunTimeTicks": 1200000000,
                            "IndexNumber": 4,
                            "Size": 1024
                        },
                        {
                            "Id": "t2",
                            "Name": "Track Two",
                            "Artists": [],
                            "AlbumArtist": "Fallback Album Artist",
                            "Album": "Mix",
                            "AlbumId": "alb9",
                            "RunTimeTicks": 600000000
                        }
                    ]
                }"""
            }) { base ->
                val s = JellyfinSource(entry.copy(url = base))
                val tracks = s.albumTracksByKey("jelly:a1")
                assertEquals(2, tracks.size)
                assertEquals("Real Track Artist", tracks[0].artist)
                assertEquals("jelly:a1", tracks[0].albumKey)
                assertEquals(4, tracks[0].trackNumber)
                assertEquals("Fallback Album Artist", tracks[1].artist)
                assertEquals("jelly:alb9", tracks[1].albumKey)
                assertEquals(0, tracks[1].trackNumber)
            }
        }
}
