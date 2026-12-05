package com.cadence.music.data.source

import java.net.URL

/**
 * Same-origin test for manual redirect following (R3-07): scheme + host + port,
 * host case-insensitive, absent port compared as the scheme's default port.
 * Redirects are only safe to follow (auth headers and query-param credentials
 * included) when they stay on the configured server's origin.
 */
fun sameOrigin(a: String, b: String): Boolean {
    val ua = runCatching { URL(a) }.getOrNull() ?: return false
    val ub = runCatching { URL(b) }.getOrNull() ?: return false
    return ua.protocol.equals(ub.protocol, ignoreCase = true) &&
        ua.host.equals(ub.host, ignoreCase = true) &&
        effectivePort(ua) == effectivePort(ub)
}

private fun effectivePort(u: URL): Int = if (u.port == -1) u.defaultPort else u.port

/**
 * Fetches JSON with manual same-origin redirects (max 3 hops) and throws
 * [IOException] ([HttpStatusException] for non-2xx) on HTTP, network, or parse error.
 */
internal fun fetchJsonSameOrigin(
    initialUrl: String,
    configure: (java.net.HttpURLConnection) -> Unit = {},
): org.json.JSONObject {
    fun open(url: URL): java.net.HttpURLConnection =
        (url.openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            configure(this)
        }
    var conn = open(URL(initialUrl))
    try {
        var code = conn.responseCode
        var hops = 0
        while (code in 300..399 && hops < 3) {
            val loc = conn.getHeaderField("Location") ?: break
            val next = URL(conn.url, loc)
            if (!sameOrigin(conn.url.toString(), next.toString())) break
            conn.disconnect()
            conn = open(next)
            code = conn.responseCode
            hops++
        }
        if (code !in 200..299) throw HttpStatusException(code, "HTTP $code")
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        return try {
            org.json.JSONObject(body)
        } catch (e: org.json.JSONException) {
            throw java.io.IOException("Invalid JSON response", e)
        }
    } finally {
        conn.disconnect()
    }
}
