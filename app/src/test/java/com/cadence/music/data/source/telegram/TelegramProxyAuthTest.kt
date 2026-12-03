package com.cadence.music.data.source.telegram

import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

class TelegramProxyAuthTest {

    @Test
    fun `auth matches exact token only`() {
        assertTrue(TelegramStreamProxy.authMatches("abc123", "abc123"))
        assertFalse(TelegramStreamProxy.authMatches("abc123", "abc124"))
        assertFalse(TelegramStreamProxy.authMatches("abc123", "abc1234"))
        assertFalse(TelegramStreamProxy.authMatches("", "abc123"))
        assertFalse(TelegramStreamProxy.authMatches(null, "abc123"))
    }

    @Test
    fun `generated tokens are unique and url safe`() {
        val a = TelegramStreamProxy.generateAuthToken()
        val b = TelegramStreamProxy.generateAuthToken()
        assertEquals(43, a.length) // 32 bytes -> base64url without padding
        assertTrue(a.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertFalse(a == b)
        assertTrue(TelegramStreamProxy.authMatches(a, a))
        assertFalse(TelegramStreamProxy.authMatches(b, a))
    }

    @Test
    fun `malformed percent encoding in query returns clean http error without uncaught crash`() {
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught += e }

        val mgr = TelegramManager(
            appContext = null,
            nativeAvailable = { true },
            clientFactory = { _, _ -> Object() },
            rpcSender = { _, _, cb -> cb(TdApi.Ok()) },
            rpcCloser = {},
            savedProxyApplier = {},
        )
        mgr.start()
        val proxy = TelegramStreamProxy(mgr)
        try {
            val validStreamUrl = proxy.streamUrl("r1")!!
            val port = proxy.port
            val authToken = validStreamUrl.substringAfter("auth=")

            // 1) Invalid percent encoding in auth param (pre-auth DoS in unfixed code)
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write("GET /stream?auth=% HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                val resp = s.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
                assertTrue("Expected HTTP 404 response, got: '$resp'", resp.startsWith("HTTP/1.1 404"))
            }

            // 2) Invalid percent encoding in remoteId with valid auth
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write("GET /stream?remoteId=%&auth=$authToken HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                val resp = s.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
                assertTrue(
                    "Expected clean HTTP 400 or 404 response, got: '$resp'",
                    resp.startsWith("HTTP/1.1 400") || resp.startsWith("HTTP/1.1 404"),
                )
            }

            // 3) Wrong auth on /thumb returns 404
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write("GET /thumb?remoteId=abc&auth=wrong HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                s.getOutputStream().flush()
                val resp = s.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
                assertTrue("Expected HTTP 404 response, got: '$resp'", resp.startsWith("HTTP/1.1 404"))
            }

            Thread.sleep(50)
            assertTrue("Unexpected uncaught exceptions: $uncaught", uncaught.isEmpty())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler)
            proxy.stop()
            mgr.shutdownForTest()
        }
    }
}
