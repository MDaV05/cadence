package com.cadence.music.data.source

import com.cadence.music.data.prefs.ServerEntry

/** Value of the X-Emby-Authorization header (both Jellyfin and Emby accept it). */
fun EmbyLikeAuthHeader(client: String, version: String, deviceId: String, token: String?): String =
    buildString {
        append("MediaBrowser Client=\"$client\", Device=\"Android\", DeviceId=\"$deviceId\", Version=\"$version\"")
        if (token != null) append(", Token=\"$token\"")
    }

/**
 * Shared Jellyfin/Emby client core. Subclasses differ only in [id]/key prefix.
 * Network + org.json stay in thin private fns (same ruling as SubsonicSource.get);
 * URL builders are public for tests.
 */
abstract class EmbyLikeSource(
    protected val entry: ServerEntry,
    protected val deviceId: String = "",
) : MusicSource {

    protected fun base(): String = entry.url.trimEnd('/')
    protected fun token(): String = entry.token ?: ""
    protected fun uid(): String = entry.userId ?: ""

    /**
     * POST Users/AuthenticateByName — exchanges user+password for token.
     * Returns (token, userId) or null; the caller persists them via prefs.
     * The source never writes prefs.
     */
    abstract suspend fun authenticate(): Pair<String, String>?

    override suspend fun ping(): Boolean =
        runCatching { get("Users/${uid()}"); true }.getOrDefault(false)

    fun streamUrlFor(remoteId: String): String = "${base()}/Audio/$remoteId/stream?api_key=${token()}"
    override suspend fun downloadUrl(songId: String, format: String, bitrate: Int): String =
        "${base()}/Items/${songId.removePrefix(prefix())}/Download?api_key=${token()}"
    override suspend fun coverArtUrl(albumKey: String): String =
        "${base()}/Items/${albumKey.removePrefix(prefix())}/Images/Primary?api_key=${token()}"

    protected abstract fun prefix(): String // "jelly:" or "emby:"

    override suspend fun streamUrl(track: Track): String? =
        track.streamUrl ?: track.key.removePrefix(prefix()).let { streamUrlFor(it) }

    override suspend fun setStarred(songId: String, starred: Boolean) {
        val id = songId.removePrefix(prefix())
        if (starred) post("Users/${uid()}/FavoriteItems/$id") else delete("Users/${uid()}/FavoriteItems/$id")
    }

    override suspend fun listAlbums(): List<Album> {
        val out = mutableListOf<Album>()
        var start = 0
        while (true) {
            val obj = get(
                "Users/${uid()}/Items?Recursive=true&IncludeItemTypes=MusicAlbum" +
                    "&SortBy=SortName&Fields=ProductionYear&StartIndex=$start&Limit=500",
            )
            val items = obj.optJSONArray("Items")
                ?: throw java.io.IOException("Missing Items in Emby/Jellyfin album response")
            if (items.length() == 0) break
            for (i in 0 until items.length()) {
                val a = items.getJSONObject(i)
                val albumId = a.optText("Id") ?: continue
                out += Album(
                    key = "${prefix()}$albumId",
                    sourceId = id,
                    title = a.optText("Name") ?: "Unknown",
                    artist = a.optText("AlbumArtist") ?: "",
                    year = a.optInt("ProductionYear", 0).takeIf { it > 0 },
                )
            }
            start += items.length()
        }
        return out
    }

    private fun trackArtist(s: org.json.JSONObject): String {
        val artists = s.optJSONArray("Artists")
        if (artists != null && artists.length() > 0) {
            val joined = (0 until artists.length())
                .mapNotNull { i ->
                    if (artists.isNull(i)) null
                    else artists.optString(i, "").takeIf { it.isNotBlank() }
                }
                .joinToString(", ")
            if (joined.isNotBlank()) return joined
        }
        val artistItems = s.optJSONArray("ArtistItems")
        if (artistItems != null && artistItems.length() > 0) {
            val joined = (0 until artistItems.length())
                .mapNotNull { i -> artistItems.optJSONObject(i)?.optText("Name") }
                .joinToString(", ")
            if (joined.isNotBlank()) return joined
        }
        return s.optText("AlbumArtist") ?: ""
    }

    override suspend fun albumTracksByKey(albumKey: String): List<Track> {
        val albumId = albumKey.removePrefix(prefix())
        val obj = get(
            "Users/${uid()}/Items?ParentId=$albumId&Recursive=true" +
                "&IncludeItemTypes=Audio&Fields=RunTimeTicks,IndexNumber,Size",
        )
        val items = obj.optJSONArray("Items")
            ?: throw java.io.IOException("Missing Items in Emby/Jellyfin track response")
        return (0 until items.length()).mapNotNull { i ->
            val s = items.getJSONObject(i)
            val songId = s.optText("Id") ?: return@mapNotNull null
            Track(
                key = "${prefix()}$songId",
                sourceId = id,
                title = s.optText("Name") ?: "Unknown",
                artist = trackArtist(s),
                album = s.optText("Album") ?: "",
                albumKey = s.optText("AlbumId")?.let { "${prefix()}$it" } ?: albumKey,
                durationMs = s.optLong("RunTimeTicks", 0) / 10_000,
                localPath = null,
                streamUrl = streamUrlFor(songId),
                albumArtist = s.optText("AlbumArtist"),
                sizeBytes = s.optLong("Size", 0),
                trackNumber = s.optInt("IndexNumber", 0).coerceAtLeast(0),
            )
        }
    }

    protected suspend fun get(path: String): org.json.JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // R3-07: no auto-follow — X-Emby-Token must never ride to another host.
            fetchJsonSameOrigin("${base()}/$path") { conn ->
                conn.setRequestProperty("X-Emby-Authorization", EmbyLikeAuthHeader("Cadence", "0.2.0", deviceId, null))
                if (token().isNotEmpty()) conn.setRequestProperty("X-Emby-Token", token())
            }
        }

    protected suspend fun post(path: String, body: String = ""): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val conn = java.net.URL("${base()}/$path").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000
                conn.requestMethod = "POST"
                conn.doOutput = body.isNotEmpty()
                // R3-07: never let 3xx carry X-Emby-Token to another host.
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("X-Emby-Authorization", EmbyLikeAuthHeader("Cadence", "0.2.0", deviceId, null))
                if (token().isNotEmpty()) conn.setRequestProperty("X-Emby-Token", token())
                try {
                    if (body.isNotEmpty()) conn.outputStream.bufferedWriter().use { it.write(body) }
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
        }

    protected suspend fun delete(path: String): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val conn = java.net.URL("${base()}/$path").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000
                conn.requestMethod = "DELETE"
                conn.instanceFollowRedirects = false // R3-07
                conn.setRequestProperty("X-Emby-Authorization", EmbyLikeAuthHeader("Cadence", "0.2.0", deviceId, null))
                if (token().isNotEmpty()) conn.setRequestProperty("X-Emby-Token", token())
                try {
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
        }

    protected suspend fun authenticatePost(body: String): Pair<String, String>? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val conn = java.net.URL("${base()}/Users/AuthenticateByName")
                    .openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 30_000
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.instanceFollowRedirects = false // R3-07: body carries credentials
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("X-Emby-Authorization", EmbyLikeAuthHeader("Cadence", "0.2.0", deviceId, null))
                try {
                    conn.outputStream.bufferedWriter().use { it.write(body) }
                    if (conn.responseCode !in 200..299) return@runCatching null
                    val obj = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val token = obj.optText("AccessToken") ?: return@runCatching null
                    val userId = obj.optJSONObject("User")?.optText("Id") ?: return@runCatching null
                    token to userId
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
}
