package com.cadence.music.data.update

import com.cadence.music.data.metadata.MetadataHttpClient
import com.cadence.music.data.source.sameOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseAsset(val name: String, val url: String)
data class ReleaseInfo(val tag: String, val htmlUrl: String?, val body: String?, val assets: List<ReleaseAsset>)

sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data class UpToDate(val checkedAt: Long = System.currentTimeMillis()) : UpdateStatus
    data class Available(
        val tag: String,
        val assetUrl: String,
        val notesUrl: String?,
        val changelog: String? = null,
    ) : UpdateStatus
    data class Failed(val checkedAt: Long = System.currentTimeMillis()) : UpdateStatus
}

private data class SemVer(val core: List<Int>, val pre: List<String>?)

private fun parseSemVer(raw: String): SemVer? {
    val clean = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
    if (clean.isEmpty()) return null
    val dash = clean.indexOf('-')
    val coreStr = if (dash >= 0) clean.substring(0, dash) else clean
    val preStr = if (dash >= 0) clean.substring(dash + 1) else null
    val coreParts = coreStr.split('.')
    if (coreParts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
    val core = coreParts.map { it.toIntOrNull() ?: return null }
    val pre = preStr?.let { p ->
        if (p.isEmpty()) return null
        val ids = p.split('.')
        if (ids.any { it.isEmpty() }) return null
        ids
    }
    return SemVer(core, pre)
}

/** SemVer-aware tag comparison (numeric core + pre-release identifiers); unparseable → false. */
fun isNewerTag(tag: String, installed: String): Boolean {
    val a = parseSemVer(tag) ?: return false
    val b = parseSemVer(installed) ?: return false
    for (i in 0 until maxOf(a.core.size, b.core.size)) {
        val diff = a.core.getOrElse(i) { 0 } - b.core.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    val aPre = a.pre
    val bPre = b.pre
    if (aPre == null && bPre == null) return false
    if (aPre == null) return true
    if (bPre == null) return false
    for (i in 0 until minOf(aPre.size, bPre.size)) {
        val x = aPre[i]
        val y = bPre[i]
        if (x == y) continue
        val xNum = x.takeIf { it.all(Char::isDigit) }?.toLongOrNull()
        val yNum = y.takeIf { it.all(Char::isDigit) }?.toLongOrNull()
        return when {
            xNum != null && yNum != null -> xNum > yNum
            xNum != null -> false // numeric < non-numeric per SemVer 2.0.0
            yNum != null -> true
            else -> x > y
        }
    }
    return aPre.size > bPre.size
}

fun isSafeUpdateTag(tag: String): Boolean =
    tag.isNotBlank() &&
        !tag.contains('/') &&
        !tag.contains('\\') &&
        !tag.contains("..") &&
        !tag.contains('\u0000')

fun pickApkAsset(assets: List<ReleaseAsset>, tag: String): ReleaseAsset? =
    assets.firstOrNull { it.name == "cadence-$tag-release.apk" && it.url.isNotBlank() }

/**
 * Release-asset integrity gate (R3-10): the APK URL comes from the GitHub API
 * response and is downloaded verbatim, so it must be https on a GitHub-owned
 * host — never an attacker-controlled scheme or host from the payload.
 */
fun isTrustedReleaseUrl(url: String): Boolean {
    val parsed = runCatching { URL(url) }.getOrNull() ?: return false
    return parsed.protocol.equals("https", ignoreCase = true) &&
        parsed.host.lowercase() in TRUSTED_RELEASE_HOSTS
}

private val TRUSTED_RELEASE_HOSTS = setOf(
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "codeload.github.com",
    "raw.githubusercontent.com",
)

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }

/**
 * Downloads [url] into [destFile], validating [isTrustedUrl] on the initial URL
 * and every redirect hop (up to [maxRedirects]). Deletes [destFile] on any error.
 */
internal fun downloadTrustedRelease(
    url: String,
    destFile: File,
    maxRedirects: Int = 5,
    maxBytes: Long = 256L * 1024 * 1024,
    isTrustedUrl: (String) -> Boolean = ::isTrustedReleaseUrl,
) {
    if (!isTrustedUrl(url)) throw SecurityException("Untrusted release URL")
    var current = URL(url)
    var hops = 0
    var conn: HttpURLConnection? = null
    try {
        while (true) {
            val c = (current.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Cadence")
                instanceFollowRedirects = false
            }
            conn = c
            val code = c.responseCode
            if (code in 300..399) {
                if (hops >= maxRedirects) throw IOException("Too many redirects")
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without Location")
                val next = URL(current, loc)
                c.disconnect()
                conn = null
                if (!isTrustedUrl(next.toString())) throw SecurityException("Untrusted redirect URL")
                current = next
                hops++
                continue
            }
            if (code !in 200..299) throw IOException("Unexpected HTTP $code")
            val contentLen = c.contentLengthLong
            if (contentLen > maxBytes) throw IOException("Release asset exceeds size limit")
            destFile.parentFile?.mkdirs()
            c.inputStream.use { input ->
                destFile.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n == -1) break
                        total += n
                        if (total > maxBytes) throw IOException("Release asset exceeds size limit")
                        output.write(buf, 0, n)
                    }
                    output.flush()
                }
            }
            return
        }
    } catch (t: Throwable) {
        destFile.delete()
        throw t
    } finally {
        conn?.disconnect()
    }
}

/** Thin Android shell (HTTP + org.json) — covered by build, not unit tests. */
suspend fun fetchLatest(): ReleaseInfo? = withContext(Dispatchers.IO) {
    runCatching {
        // R3-07: no auto-follow — release JSON (and the asset URLs inside it) must
        // come from api.github.com itself, never a redirect target.
        val open = { u: URL ->
            (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Cadence")
                instanceFollowRedirects = false
            }
        }
        var conn = open(URL("https://api.github.com/repos/MDaV05/cadence/releases/latest"))
        try {
            var code = conn.responseCode
            var hops = 0
            while (code in 300..399 && hops < 3) {
                val loc = conn.getHeaderField("Location") ?: break
                val next = URL(conn.getURL(), loc)
                if (!sameOrigin(conn.getURL().toString(), next.toString())) break
                conn.disconnect()
                conn = open(next)
                code = conn.responseCode
                hops++
            }
            if (code !in 200..299) return@runCatching null
            // R3-15: cap the body so a hostile/corrupt response can't exhaust memory.
            val body = conn.inputStream.use {
                MetadataHttpClient.readBounded(it, MetadataHttpClient.MAX_BODY_BYTES)
            }.decodeToString()
            val root = JSONObject(body)
            if (root.optBoolean("prerelease")) return@runCatching null
            val arr = root.optJSONArray("assets") ?: return@runCatching null
            val assets = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ReleaseAsset(o.optString("name"), o.optString("browser_download_url"))
            }
            ReleaseInfo(
                root.getString("tag_name"),
                if (root.isNull("html_url")) null else root.optString("html_url"),
                if (root.isNull("body")) null else root.optString("body"),
                assets,
            )
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
