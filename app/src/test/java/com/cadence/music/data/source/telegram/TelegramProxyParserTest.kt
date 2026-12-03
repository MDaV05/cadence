package com.cadence.music.data.source.telegram

import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class TelegramProxyParserTest {

    @Test
    fun `parses mtproto tg link`() {
        val link = "tg://proxy?server=198.51.100.1&port=8443&secret=ee1234567890abcdef1234567890abcdef"
        val parsed = TelegramManager.parseProxyUrl(link)
        assertNotNull(parsed)
        assertEquals("MTPROTO", parsed!!.type)
        assertEquals("198.51.100.1", parsed.server)
        assertEquals(8443, parsed.port)
        assertEquals("ee1234567890abcdef1234567890abcdef", parsed.secret)
    }

    @Test
    fun `parses mtproto https t me link`() {
        val link = "https://t.me/proxy?server=proxy.example.com&port=443&secret=dd001122"
        val parsed = TelegramManager.parseProxyUrl(link)
        assertNotNull(parsed)
        assertEquals("MTPROTO", parsed!!.type)
        assertEquals("proxy.example.com", parsed.server)
        assertEquals(443, parsed.port)
        assertEquals("dd001122", parsed.secret)
    }

    @Test
    fun `parses socks5 link`() {
        val link = "tg://socks?server=127.0.0.1&port=10808&user=myuser&pass=mypass"
        val parsed = TelegramManager.parseProxyUrl(link)
        assertNotNull(parsed)
        assertEquals("SOCKS5", parsed!!.type)
        assertEquals("127.0.0.1", parsed.server)
        assertEquals(10808, parsed.port)
        assertEquals("myuser", parsed.username)
        assertEquals("mypass", parsed.password)
    }

    @Test
    fun `returns null on invalid link`() {
        assertNull(TelegramManager.parseProxyUrl(""))
        assertNull(TelegramManager.parseProxyUrl("random string"))
        assertNull(TelegramManager.parseProxyUrl("https://google.com"))
    }

    @Test
    fun `rejects lookalike telegram domains in parseProxyUrl`() {
        assertNull(TelegramManager.parseProxyUrl("https://evilt.me/proxy?server=1.2.3.4&port=443&secret=aa"))
        assertNull(TelegramManager.parseProxyUrl("https://nottelegram.me/socks?server=1.2.3.4&port=1080"))
    }

    private fun testProxy(
        rpc: (TdApi.Function<*>, (TdApi.Object) -> Unit) -> Unit,
    ): Pair<TelegramManager, TelegramStreamProxy> {
        val mgr = TelegramManager(
            appContext = null,
            nativeAvailable = { true },
            clientFactory = { _, _ -> Object() },
            rpcSender = { _, q, cb -> rpc(q, cb) },
            rpcCloser = {},
            savedProxyApplier = {},
        )
        mgr.start()
        return mgr to TelegramStreamProxy(mgr)
    }

    private fun rawHttp(port: Int, rawRequest: String): Pair<String, ByteArray> {
        Socket("127.0.0.1", port).use { s ->
            s.soTimeout = 5000
            s.getOutputStream().write(rawRequest.toByteArray(Charsets.ISO_8859_1))
            s.getOutputStream().flush()
            val all = s.getInputStream().readBytes()
            val sep = "\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
            var idx = -1
            for (i in 0..(all.size - sep.size)) {
                if (all[i] == sep[0] && all[i + 1] == sep[1] && all[i + 2] == sep[2] && all[i + 3] == sep[3]) {
                    idx = i
                    break
                }
            }
            if (idx == -1) return all.toString(Charsets.ISO_8859_1) to ByteArray(0)
            val hdr = all.copyOfRange(0, idx).toString(Charsets.ISO_8859_1)
            val body = all.copyOfRange(idx + 4, all.size)
            return hdr to body
        }
    }

    @Test
    fun `suffix ranges and overlong end clamping behave per RFC 9110`() {
        val data = ByteArray(1000) { (it % 251).toByte() }
        val file = Files.createTempFile("tg_range", ".mp3").toFile().apply {
            writeBytes(data)
            deleteOnExit()
        }
        val tdFile = TdApi.File(
            7,
            data.size.toLong(),
            data.size.toLong(),
            TdApi.LocalFile(file.absolutePath, true, true, false, true, 0L, data.size.toLong(), data.size.toLong()),
            TdApi.RemoteFile("rem7", "u7", false, true, data.size.toLong()),
        )
        val (mgr, proxy) = testProxy { q, cb ->
            when (q) {
                is TdApi.GetRemoteFile, is TdApi.GetFile, is TdApi.DownloadFile -> cb(tdFile)
                is TdApi.GetFileDownloadedPrefixSize -> cb(TdApi.FileDownloadedPrefixSize(maxOf(0L, data.size.toLong() - q.offset)))
                else -> cb(TdApi.Ok())
            }
        }
        try {
            val streamPath = proxy.streamUrl("rem7")!!.substringAfter("127.0.0.1:${proxy.port}")

            // Suffix range bytes=-500 -> bytes 500-999/1000
            val (hdrSuffix, bodySuffix) = rawHttp(
                proxy.port,
                "GET $streamPath HTTP/1.1\r\nHost: 127.0.0.1\r\nRange: bytes=-500\r\n\r\n",
            )
            assertTrue("Expected 206 for suffix range, got:\n$hdrSuffix", hdrSuffix.startsWith("HTTP/1.1 206"))
            assertTrue("Expected Content-Range: bytes 500-999/1000, got:\n$hdrSuffix", hdrSuffix.contains("Content-Range: bytes 500-999/1000"))
            assertTrue("Expected Content-Length: 500, got:\n$hdrSuffix", hdrSuffix.contains("Content-Length: 500"))
            assertArrayEquals(data.copyOfRange(500, 1000), bodySuffix)

            // Overlong end bytes=800-5000 -> clamped to bytes 800-999/1000
            val (hdrClamp, bodyClamp) = rawHttp(
                proxy.port,
                "GET $streamPath HTTP/1.1\r\nHost: 127.0.0.1\r\nRange: bytes=800-5000\r\n\r\n",
            )
            assertTrue(hdrClamp.startsWith("HTTP/1.1 206"))
            assertTrue("Expected clamped Content-Range, got:\n$hdrClamp", hdrClamp.contains("Content-Range: bytes 800-999/1000"))
            assertTrue("Expected Content-Length: 200, got:\n$hdrClamp", hdrClamp.contains("Content-Length: 200"))
            assertArrayEquals(data.copyOfRange(800, 1000), bodyClamp)

            // Unsatisfiable ranges -> 416
            val (hdr416a, _) = rawHttp(proxy.port, "GET $streamPath HTTP/1.1\r\nRange: bytes=1000-1200\r\n\r\n")
            assertTrue("Expected 416 for start==totalSize, got:\n$hdr416a", hdr416a.startsWith("HTTP/1.1 416"))

            val (hdr416b, _) = rawHttp(proxy.port, "GET $streamPath HTTP/1.1\r\nRange: bytes=-0\r\n\r\n")
            assertTrue("Expected 416 for bytes=-0, got:\n$hdr416b", hdr416b.startsWith("HTTP/1.1 416"))

            val (hdr416c, _) = rawHttp(proxy.port, "GET $streamPath HTTP/1.1\r\nRange: bytes=500-200\r\n\r\n")
            assertTrue("Expected 416 for start>end, got:\n$hdr416c", hdr416c.startsWith("HTTP/1.1 416"))

            // Suffix larger than file size -> full 0..totalSize-1
            val (hdrFullSuffix, bodyFullSuffix) = rawHttp(
                proxy.port,
                "GET $streamPath HTTP/1.1\r\nRange: bytes=-9999\r\n\r\n",
            )
            assertTrue(hdrFullSuffix.startsWith("HTTP/1.1 206"))
            assertTrue(hdrFullSuffix.contains("Content-Range: bytes 0-999/1000"))
            assertArrayEquals(data, bodyFullSuffix)

            // HEAD returns headers without body
            val (hdrHead, bodyHead) = rawHttp(proxy.port, "HEAD $streamPath HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
            assertTrue(hdrHead.startsWith("HTTP/1.1 200"))
            assertTrue(hdrHead.contains("Content-Length: 1000"))
            assertEquals(0, bodyHead.size)
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `unknown file size streams past 10MB without truncation`() {
        val totalBytes = 10 * 1024 * 1024 + 4096
        val file = Files.createTempFile("tg_unknown_size", ".flac").toFile().apply {
            outputStream().use { out ->
                val chunk = ByteArray(64 * 1024) { 0x5A }
                var left = totalBytes
                while (left > 0) {
                    val w = minOf(chunk.size, left)
                    out.write(chunk, 0, w)
                    left -= w
                }
            }
            deleteOnExit()
        }
        val unknownMeta = TdApi.File(
            8,
            0L,
            0L,
            TdApi.LocalFile("", true, true, false, false, 0L, 0L, 0L),
            TdApi.RemoteFile("rem8", "u8", false, true, 0L),
        )
        val completedUnknownSize = TdApi.File(
            8,
            0L,
            0L,
            TdApi.LocalFile(file.absolutePath, true, true, false, true, 0L, 0L, 0L),
            TdApi.RemoteFile("rem8", "u8", false, true, 0L),
        )
        val (mgr, proxy) = testProxy { q, cb ->
            when (q) {
                is TdApi.GetRemoteFile -> cb(unknownMeta)
                is TdApi.DownloadFile -> cb(unknownMeta)
                is TdApi.GetFile -> cb(completedUnknownSize)
                is TdApi.GetFileDownloadedPrefixSize -> cb(TdApi.FileDownloadedPrefixSize(maxOf(0L, totalBytes - q.offset)))
                else -> cb(TdApi.Ok())
            }
        }
        try {
            val streamPath = proxy.streamUrl("rem8")!!.substringAfter("127.0.0.1:${proxy.port}")
            val (hdr, body) = rawHttp(proxy.port, "GET $streamPath HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
            assertTrue("Expected 200 OK, got:\n$hdr", hdr.startsWith("HTTP/1.1 200"))
            assertEquals("Must stream complete >10MB file without 10MB truncation", totalBytes, body.size)
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `excessive header lines or oversized line is rejected cleanly`() {
        val (mgr, proxy) = testProxy { _, cb -> cb(TdApi.Ok()) }
        try {
            val streamPath = proxy.streamUrl("r1")!!.substringAfter("127.0.0.1:${proxy.port}")

            // > 64 header lines
            val manyHeaders = buildString {
                append("GET $streamPath HTTP/1.1\r\n")
                for (i in 1..80) append("X-Test-$i: v\r\n")
                append("\r\n")
            }
            val (hdrCountResp, _) = rawHttp(proxy.port, manyHeaders)
            assertTrue("Expected 400 on header count overflow, got:\n$hdrCountResp", hdrCountResp.startsWith("HTTP/1.1 400"))

            // > 8KB header line
            val hugeLine = "GET $streamPath HTTP/1.1\r\nX-Huge: ${"a".repeat(12 * 1024)}\r\n\r\n"
            val (hdrLenResp, _) = rawHttp(proxy.port, hugeLine)
            assertTrue("Expected 400 on header size overflow, got:\n$hdrLenResp", hdrLenResp.startsWith("HTTP/1.1 400"))
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `polling exits promptly when client closes socket`() {
        val polls = AtomicInteger(0)
        val tdFile = TdApi.File(
            9,
            1024L,
            1024L,
            TdApi.LocalFile("", true, true, true, false, 0L, 0L, 0L),
            TdApi.RemoteFile("rem9", "u9", false, true, 1024L),
        )
        val (mgr, proxy) = testProxy { q, cb ->
            when (q) {
                is TdApi.GetRemoteFile, is TdApi.DownloadFile -> cb(tdFile)
                is TdApi.GetFile -> {
                    polls.incrementAndGet()
                    cb(tdFile)
                }
                is TdApi.GetFileDownloadedPrefixSize -> cb(TdApi.FileDownloadedPrefixSize(0L))
                else -> cb(TdApi.Ok())
            }
        }
        try {
            val streamPath = proxy.streamUrl("rem9")!!.substringAfter("127.0.0.1:${proxy.port}")
            val s = Socket("127.0.0.1", proxy.port)
            s.soTimeout = 3000
            s.getOutputStream().write("GET $streamPath HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
            s.getOutputStream().flush()
            // Read response headers before closing
            val buf = ByteArray(512)
            val n = s.getInputStream().read(buf)
            assertTrue(n > 0)
            s.close()

            Thread.sleep(300)
            val countAfterClose = polls.get()
            Thread.sleep(300)
            val countLater = polls.get()
            assertEquals("Polling should stop after client disconnect ($countAfterClose -> $countLater)", countAfterClose, countLater)
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }

    @Test
    fun `streamUrl and thumbUrl return null when server socket bind fails`() {
        val mgr = TelegramManager(
            appContext = null,
            nativeAvailable = { true },
            clientFactory = { _, _ -> Object() },
            rpcSender = { _, _, cb -> cb(TdApi.Ok()) },
            rpcCloser = {},
            savedProxyApplier = {},
        )
        mgr.start()
        val proxy = TelegramStreamProxy(mgr) { throw IOException("Address already in use") }
        try {
            assertNull(proxy.streamUrl("rem1"))
            assertNull(proxy.thumbUrl("rem1"))
        } finally {
            proxy.stop()
            mgr.shutdownForTest()
        }
    }
}
