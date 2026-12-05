package com.cadence.music.data.source

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JSON-string fixtures only — no network, no Android. */
class SubsonicLyricsTest {

    @Test
    fun `lyrics endpoints get the raw remote song id`() {
        // fetchServerLyrics passes remoteKey's output ("sub:s6") — the family
        // prefix must be stripped before it rides in getLyricsBySongId?id=.
        assertEquals("s6", SubsonicSource.rawSongId("sub:s6"))
        assertEquals("s6", SubsonicSource.rawSongId("s6"))
    }

    @Test
    fun syncedEntryWinsAndAppliesSongOffset() {
        val resp = JSONObject(
            """{"lyricsList":{"structuredLyrics":[
               {"synced":false,"line":[{"value":"plain"}]},
               {"synced":true,"offset":1500,
                "line":[{"start":1000,"value":"First"},{"start":4800,"value":"Second"}]}
               ]}}""",
        )
        val (text, synced) = SubsonicSource.lyricsFromStructured(resp)!!
        assertTrue(synced)
        // Same [mm:ss.mmm] shape LrcLib.toLrcText emits for LRCLIB results.
        assertEquals("[00:02.500]First\n[00:06.300]Second", text)
    }

    @Test
    fun unsyncedLinesJoinAsPlainText() {
        val resp = JSONObject(
            """{"lyricsList":{"structuredLyrics":[
               {"synced":false,"line":[{"value":"one"},{"value":"two"}]}
               ]}}""",
        )
        assertEquals("one\ntwo" to false, SubsonicSource.lyricsFromStructured(resp))
    }

    @Test
    fun absentOrEmptyLyricsYieldNull() {
        assertNull(SubsonicSource.lyricsFromStructured(JSONObject("""{"status":"ok"}""")))
        assertNull(
            SubsonicSource.lyricsFromStructured(
                JSONObject("""{"lyricsList":{"structuredLyrics":[]}}"""),
            ),
        )
        assertNull(
            SubsonicSource.lyricsFromStructured(
                JSONObject("""{"lyricsList":{"structuredLyrics":[{"synced":true}]}}"""),
            ),
        )
    }

    @Test
    fun `listAlbums treats json null created as null instead of literal null`() =
        kotlinx.coroutines.runBlocking {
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
                        val body = if (reqLine.contains("offset=0")) {
                            """{"subsonic-response":{"status":"ok","albumList2":{"album":[{"id":"a1","name":"Alb","artist":"Art","created":null}]}}}"""
                        } else {
                            """{"subsonic-response":{"status":"ok","albumList2":{"album":[]}}}"""
                        }
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().apply {
                            write(hdr.toByteArray(Charsets.US_ASCII))
                            write(bytes)
                            flush()
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            try {
                val base = "http://127.0.0.1:${ss.localPort}"
                val src = SubsonicSource {
                    com.cadence.music.data.prefs.ServerConfig(base, "u", "p")
                }
                val albums = src.listAlbums()
                assertEquals(1, albums.size)
                assertNull(albums[0].remoteCreated)
            } finally {
                ss.close()
                t.join(500)
            }
        }

    @Test
    fun `albumTracksByKey preserves track number`() = kotlinx.coroutines.runBlocking {
        val ss = java.net.ServerSocket(0)
        val t = Thread {
            while (!ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val r = s.getInputStream().bufferedReader()
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = """{"subsonic-response":{"status":"ok","album":{"name":"Alb","song":[{"id":"s1","title":"Song","artist":"Art","track":7,"duration":120}]}}}"""
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    s.getOutputStream().apply {
                        write(hdr.toByteArray(Charsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            val base = "http://127.0.0.1:${ss.localPort}"
            val src = SubsonicSource {
                com.cadence.music.data.prefs.ServerConfig(base, "u", "p")
            }
            val tracks = src.albumTracksByKey("sub:a1")
            assertEquals(1, tracks.size)
            assertEquals(7, tracks[0].trackNumber)
        } finally {
            ss.close()
            t.join(500)
        }
    }
}
