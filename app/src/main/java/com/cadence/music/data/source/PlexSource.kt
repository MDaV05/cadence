package com.cadence.music.data.source

import com.cadence.music.data.prefs.ServerEntry

/** Pure plex.tv PIN helpers (network stays in the UI polling loop — Task 5). */
object PlexPin {
    fun requestUrl(): String = "https://plex.tv/api/v2/pins?strong=true"
    fun pollUrl(pinId: Long): String = "https://plex.tv/api/v2/pins/$pinId"
    fun resourcesUrl(): String =
        "https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1"
}

class PlexSource(private val entry: ServerEntry, private val deviceId: String) : MusicSource {
    override val id = "plex"

    private fun base(): String = entry.url.trimEnd('/')
    private fun token(): String = entry.token ?: ""

    fun partUrl(partKey: String): String? {
        // Reject authority injection: "@evil.host/..." or "//evil.host/..."
        // would turn base into userinfo and leak X-Plex-Token.
        if (!partKey.startsWith("/") || partKey.startsWith("//")) return null
        return "${base()}$partKey${if (partKey.contains("?")) "&" else "?"}X-Plex-Token=${token()}"
    }

    fun thumbUrl(thumb: String): String =
        "${base()}/photo/:/transcode?url=${java.net.URLEncoder.encode(thumb, "UTF-8").replace("%2F", "/")}&X-Plex-Token=${token()}"

    override suspend fun coverArtUrl(albumKey: String): String? =
        runCatching { metadataFor(albumKey.removePrefix("plex:")) }
            .getOrNull()?.optText("thumb")?.let { thumbUrl(it) }

    override suspend fun downloadUrl(songId: String, format: String, bitrate: Int): String? {
        val ratingKey = songId.removePrefix("plex:")
        // Direct play: downloads use the same direct-play Media[0].Part[0].key as streaming.
        val partKey = metadataFor(ratingKey)
            ?.optJSONArray("Media")?.optJSONObject(0)
            ?.optJSONArray("Part")?.optJSONObject(0)?.optText("key")
        return partKey?.let { partUrl(it) }
    }

    override suspend fun streamUrl(track: Track): String? {
        track.streamUrl?.let { return it }
        // Stateless: every instance is fresh, so resolve the Part live.
        val partKey = metadataFor(track.key.removePrefix("plex:"))
            ?.optJSONArray("Media")?.optJSONObject(0)
            ?.optJSONArray("Part")?.optJSONObject(0)?.optText("key")
        return partKey?.let { partUrl(it) }
    }

    override suspend fun ping(): Boolean =
        runCatching { get("identity"); true }.getOrDefault(false)

    override suspend fun listAlbums(): List<Album> {
        val rootMc = get("library/sections").optJSONObject("MediaContainer")
            ?: throw java.io.IOException("Missing MediaContainer in Plex sections response")
        val sections = rootMc.optJSONArray("Directory") ?: return emptyList()
        val musicKeys = (0 until sections.length()).mapNotNull { i ->
            val d = sections.getJSONObject(i)
            val type = d.optText("type")
            if (type == "music" || type == "artist") d.optText("key") else null
        }
        val out = mutableListOf<Album>()
        for (section in musicKeys) {
            var start = 0
            while (true) {
                val obj = get("library/sections/$section/all?type=9&X-Plex-Container-Start=$start&X-Plex-Container-Size=500")
                val mc = obj.optJSONObject("MediaContainer")
                    ?: throw java.io.IOException("Missing MediaContainer in Plex albums response")
                val items = mc.optJSONArray("Metadata") ?: break
                if (items.length() == 0) break
                for (i in 0 until items.length()) {
                    val a = items.getJSONObject(i)
                    val ratingKey = a.optText("ratingKey") ?: continue
                    out += Album(
                        key = "plex:$ratingKey",
                        sourceId = id,
                        title = a.optText("title") ?: "Unknown",
                        artist = a.optText("parentTitle") ?: "",
                        year = a.optInt("year", 0).takeIf { it > 0 },
                    )
                }
                start += items.length()
            }
        }
        return out
    }

    override suspend fun albumTracksByKey(albumKey: String): List<Track> {
        val albumRatingKey = albumKey.removePrefix("plex:")
        val obj = get("library/metadata/$albumRatingKey/children")
        val mc = obj.optJSONObject("MediaContainer")
            ?: throw java.io.IOException("Missing MediaContainer in Plex tracks response")
        val items = mc.optJSONArray("Metadata") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val m = items.getJSONObject(i)
            val ratingKey = m.optText("ratingKey") ?: return@mapNotNull null
            // Direct play: pick the first audio Part; transcode decision deferred (v1).
            val part = m.optJSONArray("Media")?.optJSONObject(0)
                ?.optJSONArray("Part")?.optJSONObject(0)
            val partKey = part?.optText("key")
            val parentKey = m.optText("parentRatingKey") ?: albumRatingKey
            Track(
                key = "plex:$ratingKey",
                sourceId = id,
                title = m.optText("title") ?: "Unknown",
                artist = m.optText("grandparentTitle") ?: "",
                album = m.optText("parentTitle") ?: "",
                albumKey = "plex:$parentKey",
                durationMs = m.optLong("duration", 0),
                localPath = null,
                streamUrl = partKey?.let { partUrl(it) },
                sizeBytes = part?.optLong("size", 0) ?: 0,
                trackNumber = m.optInt("index", 0).coerceAtLeast(0),
            )
        }
    }

    // Thin HTTP shell (Dispatchers.IO, 10s/30s timeouts, Accept: application/json
    // on every PMS call, token as X-Plex-Token query param, throws IOException on failure).
    // Server picking (Task 5 UI): parse resources JSON — connections[] entries
    // {uri, local, relay}; prefer first non-relay, fallback relay; manual URL
    // override always offered.
    // NOTE: setStarred intentionally absent — Plex starring unsupported v1;
    // repository never routes stars to plex (Task 4).
    // Stateless: streamUrl/coverArtUrl/downloadUrl resolve live via metadataFor (no caches).
    private suspend fun metadataFor(ratingKey: String): org.json.JSONObject? =
        get("library/metadata/$ratingKey")
            .optJSONObject("MediaContainer")?.optJSONArray("Metadata")?.optJSONObject(0)

    protected suspend fun get(path: String): org.json.JSONObject =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // R3-07: no auto-follow — X-Plex-Token query credential must stay on-origin.
            val sep = if (path.contains("?")) "&" else "?"
            fetchJsonSameOrigin("${base()}/$path${sep}X-Plex-Token=${token()}") { conn ->
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("X-Plex-Product", "Cadence")
                conn.setRequestProperty("X-Plex-Client-Identifier", deviceId)
                conn.setRequestProperty("X-Plex-Version", "0.2.0")
            }
        }
}
