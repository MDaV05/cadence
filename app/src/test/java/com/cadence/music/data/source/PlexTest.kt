package com.cadence.music.data.source

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexTest {

    @Test
    fun `pin request targets plex tv v2`() {
        assertEquals("https://plex.tv/api/v2/pins?strong=true", PlexPin.requestUrl())
    }

    @Test
    fun `stream url carries token`() {
        val s = PlexSource(
            com.cadence.music.data.prefs.ServerEntry(
                id = "p1", type = com.cadence.music.data.prefs.ServerType.PLEX,
                url = "http://nas:32400", user = "", token = "tok",
            ),
            deviceId = "d1",
        )
        assertTrue(s.partUrl("/library/parts/7/123/file")?.contains("X-Plex-Token=tok") == true)
    }

    @Test
    fun `part url rejects authority injection`() {
        val s = PlexSource(
            com.cadence.music.data.prefs.ServerEntry(
                id = "p1", type = com.cadence.music.data.prefs.ServerType.PLEX,
                url = "http://nas:32400", user = "", token = "tok",
            ),
            deviceId = "d1",
        )
        // "@evil.host/..." after base becomes userinfo and would leak X-Plex-Token.
        assertNull(s.partUrl("@evil.host/library/parts/7/1/file"))
        assertNull(s.partUrl("//evil.host/library/parts/7/1/file"))
        assertNull(s.partUrl("https://evil.host/x"))
        assertNull(s.partUrl("library/parts/7/1/file"))
        assertNull(s.partUrl(""))
    }

    @Test
    fun `part url accepts single slash paths with query`() {
        val s = PlexSource(
            com.cadence.music.data.prefs.ServerEntry(
                id = "p1", type = com.cadence.music.data.prefs.ServerType.PLEX,
                url = "http://nas:32400", user = "", token = "tok",
            ),
            deviceId = "d1",
        )
        assertEquals(
            "http://nas:32400/library/parts/7/1/file?x=1&X-Plex-Token=tok",
            s.partUrl("/library/parts/7/1/file?x=1"),
        )
    }

    @Test
    fun `thumb url prefixes server`() {
        val s = PlexSource(
            com.cadence.music.data.prefs.ServerEntry(
                id = "p1", type = com.cadence.music.data.prefs.ServerType.PLEX,
                url = "http://nas:32400/", user = "", token = "tok",
            ),
            deviceId = "d1",
        )
        assertEquals("http://nas:32400/photo/:/transcode?url=/thumb&X-Plex-Token=tok", s.thumbUrl("/thumb"))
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

    private fun plexEntry(url: String) = com.cadence.music.data.prefs.ServerEntry(
        id = "p1", type = com.cadence.music.data.prefs.ServerType.PLEX,
        url = url, user = "", token = "tok",
    )

    @Test(expected = java.io.IOException::class)
    fun `listAlbums throws IOException on http 500`() = kotlinx.coroutines.runBlocking {
        withServer({ _ -> 500 to "boom" }) { base ->
            PlexSource(plexEntry(base), deviceId = "d1").listAlbums()
        }
        Unit
    }

    @Test(expected = java.io.IOException::class)
    fun `listAlbums throws IOException on invalid json`() = kotlinx.coroutines.runBlocking {
        withServer({ _ -> 200 to "not json" }) { base ->
            PlexSource(plexEntry(base), deviceId = "d1").listAlbums()
        }
        Unit
    }

    @Test(expected = java.io.IOException::class)
    fun `albumTracksByKey throws IOException on network failure`() = kotlinx.coroutines.runBlocking {
        val unusedPort = java.net.ServerSocket(0).use { it.localPort }
        PlexSource(plexEntry("http://127.0.0.1:$unusedPort"), deviceId = "d1")
            .albumTracksByKey("plex:10")
        Unit
    }

    @Test
    fun `albumTracksByKey ignores json null keys`() = kotlinx.coroutines.runBlocking {
        withServer({ _ ->
            200 to """{
                "MediaContainer": {
                    "Metadata": [
                        {
                            "ratingKey": "55",
                            "title": "Song",
                            "grandparentTitle": "Artist",
                            "parentTitle": "Album",
                            "parentRatingKey": null,
                            "duration": 180000,
                            "index": 3,
                            "Media": [{"Part": [{"key": null, "size": 500}]}]
                        }
                    ]
                }
            }"""
        }) { base ->
            val tracks = PlexSource(plexEntry(base), deviceId = "d1").albumTracksByKey("plex:10")
            assertEquals(1, tracks.size)
            assertEquals("plex:10", tracks[0].albumKey)
            assertEquals(3, tracks[0].trackNumber)
            assertNull(tracks[0].streamUrl)
        }
    }

    @Test
    fun `downloadUrl resolves direct-play Media Part key`() = kotlinx.coroutines.runBlocking {
        withServer({ req ->
            if (req.startsWith("GET /library/metadata/42")) {
                200 to """{
                    "MediaContainer": {
                        "Metadata": [
                            {"Media": [{"Part": [{"key": "/library/parts/99/1234/file.flac"}]}]}
                        ]
                    }
                }"""
            } else {
                404 to "not found"
            }
        }) { base ->
            val url = PlexSource(plexEntry(base), deviceId = "d1").downloadUrl("plex:42")
            assertEquals("$base/library/parts/99/1234/file.flac?X-Plex-Token=tok", url)
        }
    }

    @Test(expected = java.io.IOException::class)
    fun `downloadUrl throws IOException on http 500`() = kotlinx.coroutines.runBlocking {
        withServer({ _ -> 500 to "error" }) { base ->
            PlexSource(plexEntry(base), deviceId = "d1").downloadUrl("plex:42")
        }
        Unit
    }
}
