package com.cadence.music.data.source

import org.junit.Assert.assertEquals
import org.junit.Test

class RedirectsTest {

    @Test
    fun `port differences make different origins`() {
        assertEquals(false, sameOrigin("http://host/x", "http://host:8080/x"))
        assertEquals(false, sameOrigin("http://host:8080/x", "http://host/x"))
        // Absent port equals the scheme default.
        assertEquals(true, sameOrigin("http://host/x", "http://host:80/y"))
        assertEquals(true, sameOrigin("https://host/x", "https://host:443/y"))
    }

    @Test
    fun `host compare is case-insensitive`() {
        assertEquals(true, sameOrigin("http://Host.EXAMPLE/x", "http://host.example/y"))
    }

    @Test
    fun `path and query are ignored`() {
        assertEquals(true, sameOrigin("http://h/a/b?q=1", "http://h/other"))
    }

    @Test
    fun `scheme differences make different origins`() {
        assertEquals(false, sameOrigin("http://h/x", "https://h/x"))
    }

    @Test
    fun `unparseable urls are not same origin`() {
        assertEquals(false, sameOrigin("not a url", "http://h/x"))
        assertEquals(false, sameOrigin("http://h/x", "still not"))
    }

    @Test
    fun `fetchJsonSameOrigin follows same-origin redirect and blocks cross-origin`() {
        val evilHit = java.util.concurrent.atomic.AtomicBoolean(false)
        val evil = java.net.ServerSocket(0)
        val evilThread = Thread {
            while (!evil.isClosed) {
                val sock = runCatching { evil.accept() }.getOrNull() ?: break
                evilHit.set(true)
                sock.close()
            }
        }.apply { isDaemon = true; start() }

        val main = java.net.ServerSocket(0)
        val mainThread = Thread {
            while (!main.isClosed) {
                val sock = runCatching { main.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val r = s.getInputStream().bufferedReader()
                    val req = r.readLine() ?: return@use
                    while (true) {
                        val line = r.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val resp = when {
                        req.startsWith("GET /hop") ->
                            "HTTP/1.1 302 Found\r\nLocation: /ok\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        req.startsWith("GET /ok") -> {
                            val b = """{"ok":true}"""
                            "HTTP/1.1 200 OK\r\nContent-Length: ${b.length}\r\nConnection: close\r\n\r\n$b"
                        }
                        else ->
                            "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${evil.localPort}/steal\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    }
                    s.getOutputStream().write(resp.toByteArray(Charsets.US_ASCII))
                    s.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val base = "http://127.0.0.1:${main.localPort}"
            val ok = fetchJsonSameOrigin("$base/hop")
            assertEquals(true, ok.getBoolean("ok"))

            val thrown = runCatching { fetchJsonSameOrigin("$base/cross") }.exceptionOrNull()
            assertEquals(true, thrown is java.io.IOException)
            assertEquals(false, evilHit.get())
        } finally {
            main.close()
            evil.close()
            mainThread.join(500)
            evilThread.join(500)
        }
    }
}
