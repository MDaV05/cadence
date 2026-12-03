package com.cadence.music.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.SocketException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class UpdateCheckerTest {

    @Test
    fun `equal versions are not newer`() {
        assertFalse(isNewerTag("v1.2.3", "1.2.3"))
    }

    @Test
    fun `higher patch is newer`() {
        assertTrue(isNewerTag("v1.2.4", "1.2.3"))
    }

    @Test
    fun `shorter tag missing trailing zero is equal`() {
        assertFalse(isNewerTag("v1.2", "1.2.0"))
    }

    @Test
    fun `older major is not newer`() {
        assertFalse(isNewerTag("v0.9.9", "1.0.0"))
    }

    @Test
    fun `unparseable either side means no update`() {
        assertFalse(isNewerTag("nightly", "1.2.3"))
        assertFalse(isNewerTag("v1.2.3", "debug"))
    }

    @Test
    fun `picks exact release apk asset`() {
        val assets = listOf(
            ReleaseAsset("cadence-v1.2.4-debug.apk", "https://example.com/d"),
            ReleaseAsset("cadence-v1.2.4-release.apk", "https://example.com/r"),
        )
        assertEquals("https://example.com/r", pickApkAsset(assets, "v1.2.4")?.url)
    }

    @Test
    fun `missing asset returns null`() {
        assertEquals(null, pickApkAsset(listOf(ReleaseAsset("notes.txt", "https://example.com/n")), "v1.2.4"))
    }

    @Test
    fun `blank url asset with matching name is skipped`() {
        val assets = listOf(
            ReleaseAsset("cadence-v1.2.4-release.apk", ""),
            ReleaseAsset("cadence-v1.2.4-release.apk", "https://example.com/r"),
        )
        assertEquals("https://example.com/r", pickApkAsset(assets, "v1.2.4")?.url)
    }

    @Test
    fun `trusted release hosts pass on https`() {
        assertTrue(isTrustedReleaseUrl("https://github.com/MDaV05/cadence/releases/download/v1/apk"))
        assertTrue(isTrustedReleaseUrl("https://objects.githubusercontent.com/x/y.apk"))
        assertTrue(isTrustedReleaseUrl("https://codeload.github.com/x/y.apk"))
        assertTrue(isTrustedReleaseUrl("https://raw.githubusercontent.com/x/y.apk"))
        assertTrue(isTrustedReleaseUrl("HTTPS://GitHub.com/x.apk"))
    }

    @Test
    fun `non-https scheme fails even on trusted host`() {
        assertFalse(isTrustedReleaseUrl("http://github.com/x.apk"))
        assertFalse(isTrustedReleaseUrl("ftp://github.com/x.apk"))
        assertFalse(isTrustedReleaseUrl("file:///sdcard/x.apk"))
        assertFalse(isTrustedReleaseUrl("content://provider/x.apk"))
    }

    @Test
    fun `untrusted hosts fail`() {
        assertFalse(isTrustedReleaseUrl("https://evil.com/cadence.apk"))
        assertFalse(isTrustedReleaseUrl("https://notgithub.com/x"))
        assertFalse(isTrustedReleaseUrl("https://github.com.evil.com/x"))
        assertFalse(isTrustedReleaseUrl("https://objects.githubusercontent.com.example.net/x"))
    }

    @Test
    fun `garbage urls fail`() {
        assertFalse(isTrustedReleaseUrl(""))
        assertFalse(isTrustedReleaseUrl("not a url"))
        assertFalse(isTrustedReleaseUrl("github.com/x.apk"))
    }

    @Test
    fun `release-assets githubusercontent is trusted`() {
        assertTrue(isTrustedReleaseUrl("https://release-assets.githubusercontent.com/github-production-release-asset/1/a.apk"))
    }

    @Test
    fun `prerelease tag ordering follows semver`() {
        assertFalse(isNewerTag("v0.19.0-beta.1", "0.19.0"))
        assertTrue(isNewerTag("v0.19.0", "0.19.0-beta.1"))
        assertTrue(isNewerTag("v0.19.0-beta.2", "0.19.0-beta.1"))
        assertFalse(isNewerTag("v0.19.0-beta.1", "0.19.0-beta.2"))
        assertTrue(isNewerTag("v0.19.0-beta.10", "0.19.0-beta.2"))
        assertTrue(isNewerTag("v0.19.0-rc.1", "0.19.0-beta.9"))
        assertTrue(isNewerTag("v0.19.0-alpha.1", "0.19.0-alpha"))
        assertTrue(isNewerTag("v0.20.0-alpha.1", "0.19.0"))
        assertFalse(isNewerTag("v0.19.0-beta.1", "0.19.0-beta.1"))
        assertFalse(isNewerTag("v0.19.0-", "0.19.0"))
    }

    @Test
    fun `isSafeUpdateTag rejects path traversal and blanks`() {
        assertTrue(isSafeUpdateTag("v0.19.0-beta.1"))
        assertFalse(isSafeUpdateTag(""))
        assertFalse(isSafeUpdateTag("   "))
        assertFalse(isSafeUpdateTag("../evil"))
        assertFalse(isSafeUpdateTag("v1/2"))
        assertFalse(isSafeUpdateTag("v1\\2"))
    }

    @Test
    fun `downloadTrustedRelease follows up to 5 redirects and rejects 6th or untrusted hops`() {
        val evilHit = AtomicBoolean(false)
        val ss = ServerSocket(0)
        val thread = Thread {
            try {
                while (!ss.isClosed) {
                    val sock = ss.accept()
                    Thread {
                        sock.use { s ->
                            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                            val reqLine = reader.readLine() ?: return@use
                            val path = reqLine.split(" ").getOrNull(1) ?: "/"
                            while (!reader.readLine().isNullOrEmpty()) {}
                            val out = s.getOutputStream()
                            val port = ss.localPort
                            val resp = when (path) {
                                "/hop0" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/hop1\r\nConnection: close\r\n\r\n"
                                "/hop1" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/hop2\r\nConnection: close\r\n\r\n"
                                "/hop2" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/hop3\r\nConnection: close\r\n\r\n"
                                "/hop3" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/hop4\r\nConnection: close\r\n\r\n"
                                "/hop4" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/hop5\r\nConnection: close\r\n\r\n"
                                "/hop5" -> "HTTP/1.1 200 OK\r\nContent-Length: 7\r\nConnection: close\r\n\r\nAPKDATA"
                                "/too-many" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/hop0\r\nConnection: close\r\n\r\n"
                                "/to-evil" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:$port/evil\r\nConnection: close\r\n\r\n"
                                "/evil" -> {
                                    evilHit.set(true)
                                    "HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\nEVIL"
                                }
                                else -> "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            }
                            out.write(resp.toByteArray())
                            out.flush()
                        }
                    }.start()
                }
            } catch (_: SocketException) {
            }
        }.apply {
            isDaemon = true
            start()
        }

        val dir = Files.createTempDirectory("cadence-upd-test").toFile()
        try {
            val base = "http://127.0.0.1:${ss.localPort}"
            val allowLocalNonEvil = { u: String -> u.startsWith(base) && !u.endsWith("/evil") }

            val okFile = dir.resolve("ok.apk")
            downloadTrustedRelease("$base/hop0", okFile, isTrustedUrl = allowLocalNonEvil)
            assertEquals("APKDATA", okFile.readText())

            val tooManyFile = dir.resolve("many.apk")
            val manyErr = runCatching {
                downloadTrustedRelease("$base/too-many", tooManyFile, isTrustedUrl = allowLocalNonEvil)
            }.exceptionOrNull()
            assertTrue(manyErr != null)
            assertFalse(tooManyFile.exists())

            val evilFile = dir.resolve("evil.apk")
            val evilErr = runCatching {
                downloadTrustedRelease("$base/to-evil", evilFile, isTrustedUrl = allowLocalNonEvil)
            }.exceptionOrNull()
            assertTrue(evilErr != null)
            assertFalse(evilHit.get())
            assertFalse(evilFile.exists())

            val err404File = dir.resolve("missing.apk")
            val err404 = runCatching {
                downloadTrustedRelease("$base/missing", err404File, isTrustedUrl = allowLocalNonEvil)
            }.exceptionOrNull()
            assertTrue(err404 != null)
            assertFalse(err404File.exists())

            val oversizedFile = dir.resolve("big.apk")
            val oversizedErr = runCatching {
                downloadTrustedRelease("$base/hop5", oversizedFile, maxBytes = 4L, isTrustedUrl = allowLocalNonEvil)
            }.exceptionOrNull()
            assertTrue(oversizedErr != null)
            assertFalse(oversizedFile.exists())
        } finally {
            ss.close()
            thread.interrupt()
            dir.deleteRecursively()
        }
    }
}
