package com.cadence.music.data.prefs

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

enum class LibraryMode { LOCAL_ONLY, API_ONLY, HYBRID }

data class ServerConfig(
    val url: String,
    val user: String,
    val password: String,
)

enum class ServerType { SUBSONIC, JELLYFIN, EMBY, PLEX, TELEGRAM, BALE }

data class ServerEntry(
    val id: String,
    val type: ServerType,
    val url: String,
    val user: String,
    val password: String? = null, // subsonic only; jelly/emby/plex use token
    val token: String? = null,
    val userId: String? = null, // jelly/emby remote user id
    val active: Boolean = true,
    val customName: String? = null,
    val secondaryUrl: String? = null,
    val allowInsecureHttpFallback: Boolean = false,
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("id", id).put("type", type.name).put("url", url).put("user", user)
        .put("password", password).put("token", token).put("userId", userId).put("active", active)
        .put("customName", customName).put("secondaryUrl", secondaryUrl)
        .put("allowInsecureHttpFallback", allowInsecureHttpFallback)

    companion object {
        private fun org.json.JSONObject.optNullableString(key: String): String? =
            if (isNull(key)) null else optString(key)

        fun fromJson(o: org.json.JSONObject): ServerEntry = ServerEntry(
            id = o.getString("id"),
            type = ServerType.valueOf(o.getString("type")),
            url = o.getString("url"),
            user = o.optString("user", ""),
            password = o.optNullableString("password"),
            token = o.optNullableString("token"),
            userId = o.optNullableString("userId"),
            active = o.optBoolean("active", true),
            customName = o.optNullableString("customName")?.ifBlank { null },
            secondaryUrl = o.optNullableString("secondaryUrl")?.ifBlank { null },
            allowInsecureHttpFallback = o.optBoolean("allowInsecureHttpFallback", false),
        )
    }
}

class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("cadence", Context.MODE_PRIVATE)

    var servers: List<ServerEntry>
        get() {
            migrateLegacyServer()
            return runCatching {
                val arr = org.json.JSONArray(sp.getString("servers_json", "[]") ?: "[]")
                // Read-side scheme filter (R3-05): URLs flow straight into the player.
                // Telegram entries exempt — their url field holds chat targets, not URLs.
                (0 until arr.length()).map { ServerEntry.fromJson(arr.getJSONObject(it)) }
                    .mapNotNull { sanitizeEntry(it) }
            }.getOrDefault(emptyList())
        }
        set(value) = sp.edit().putString(
            "servers_json",
            org.json.JSONArray(value.map { it.toJson() }.toList()).toString(),
        ).apply()

    fun entry(id: String): ServerEntry? = servers.firstOrNull { it.id == id }

    // One-shot: legacy single server becomes entry "primary", then legacy keys are dropped.
    private fun migrateLegacyServer() {
        if (sp.contains("servers_json")) return
        val url = sp.getString("server_url", null) ?: return
        servers = listOf(
            ServerEntry(
                id = "primary", type = ServerType.SUBSONIC, url = url,
                user = sp.getString("server_user", "") ?: "",
                password = sp.getString("server_pass", null),
            )
        )
        sp.edit().remove("server_url").remove("server_user").remove("server_pass").apply()
    }

    var mode: LibraryMode
        get() = runCatching { LibraryMode.valueOf(sp.getString("mode", null) ?: "") }
            .getOrDefault(LibraryMode.HYBRID)
        set(value) = sp.edit().putString("mode", value.name).apply()

    /** Emits the current mode first, then re-emits on every mode change. */
    fun observeMode(): Flow<LibraryMode> = callbackFlow {
        trySend(mode)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "mode") trySend(mode)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var offlineOnly: Boolean
        get() = sp.getBoolean("offline_only", false)
        set(value) = sp.edit().putBoolean("offline_only", value).apply()

    fun observeOfflineOnly(): Flow<Boolean> = callbackFlow {
        trySend(offlineOnly)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "offline_only") trySend(offlineOnly)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var libraryActiveSources: Set<String>
        get() = sp.getStringSet("lib_active_sources", null) ?: emptySet()
        set(value) = sp.edit().putStringSet("lib_active_sources", value).apply()

    fun observeLibraryActiveSources(): Flow<Set<String>> = callbackFlow {
        trySend(libraryActiveSources)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "lib_active_sources") trySend(libraryActiveSources)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var serverOfflineOnlyIds: Set<String>
        get() = sp.getStringSet("server_offline_only_ids", null) ?: emptySet()
        set(value) = sp.edit().putStringSet("server_offline_only_ids", value).apply()

    fun observeServerOfflineOnlyIds(): Flow<Set<String>> = callbackFlow {
        trySend(serverOfflineOnlyIds)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "server_offline_only_ids") trySend(serverOfflineOnlyIds)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /** Emits the current server list first, then re-emits on every servers change. */
    fun observeServers(): Flow<List<ServerEntry>> = callbackFlow {
        trySend(servers)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "servers_json") trySend(servers)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    // "raw" keeps original bitrate; otherwise a Subsonic transcode format like "opus" or "mp3"
    var downloadFormat: String
        get() = sp.getString("download_format", null) ?: "raw"
        set(value) = sp.edit().putString("download_format", value).apply()

    var downloadBitrate: Int
        get() = sp.getInt("download_bitrate", 128)
        set(value) = sp.edit().putInt("download_bitrate", value).apply()

    /** Queue waits for an unmetered link instead of using mobile data. */
    var downloadWifiOnly: Boolean
        get() = sp.getBoolean("download_wifi_only", false)
        set(value) = sp.edit().putBoolean("download_wifi_only", value).apply()

    /** One-shot: the next scheduler start may use metered data even when Wi-Fi-only is on. */
    var allowMeteredOnce: Boolean
        get() = sp.getBoolean("download_allow_metered_once", false)
        set(value) = sp.edit().putBoolean("download_allow_metered_once", value).apply()

    /** One-shot: the next scheduler start waits for unmetered even when Wi-Fi-only is off. */
    var waitWifiOnce: Boolean
        get() = sp.getBoolean("download_wait_wifi_once", false)
        set(value) = sp.edit().putBoolean("download_wait_wifi_once", value).apply()

    /** Persisted so a paused queue stays paused after the process is killed. */
    var downloadsPaused: Boolean
        get() = sp.getBoolean("downloads_paused", false)
        set(value) = sp.edit().putBoolean("downloads_paused", value).apply()

    /** One-shot: cleared downloads that were actually server error bodies. */
    var downloadRepairV1: Boolean
        get() = sp.getBoolean("download_repair_v1", false)
        set(value) = sp.edit().putBoolean("download_repair_v1", value).apply()

    var cacheGb: Int
        get() = sp.getInt("cache_gb", 2)
        set(value) = sp.edit().putInt("cache_gb", value).apply()

    var cacheUnlimited: Boolean
        get() = sp.getBoolean("cache_unlimited", false)
        set(value) = sp.edit().putBoolean("cache_unlimited", value).apply()

    /** Budget for Coil's album-art disk cache, in GB. */
    var imageCacheGb: Int
        get() = sp.getInt("image_cache_gb", 1)
        set(value) = sp.edit().putInt("image_cache_gb", value).apply()

    var imageUnlimited: Boolean
        get() = sp.getBoolean("image_unlimited", false)
        set(value) = sp.edit().putBoolean("image_unlimited", value).apply()

    var listenBrainzToken: String?
        get() = sp.getString("lb_token", null)
        set(value) = sp.edit().putString("lb_token", value).apply()

    enum class TrackGesture { HORIZONTAL, VERTICAL }

    var trackGesture: TrackGesture
        get() = runCatching { TrackGesture.valueOf(sp.getString("track_gesture", null) ?: "") }
            .getOrDefault(TrackGesture.HORIZONTAL)
        set(value) = sp.edit().putString("track_gesture", value.name).apply()

    // Equalizer: band levels in milliBel, comma-separated (e.g. "0,-300,0,200,400")
    var eqEnabled: Boolean
        get() = sp.getBoolean("eq_enabled", false)
        set(value) = sp.edit().putBoolean("eq_enabled", value).apply()

    var eqBands: List<Int>
        get() = (sp.getString("eq_bands", null) ?: "0,0,0,0,0")
            .split(",").mapNotNull { it.toIntOrNull() }
        set(value) = sp.edit().putString("eq_bands", value.joinToString(",")).apply()

    // Bass boost strength 0..1000 (per android.media.audiofx.BassBoost)
    var eqBassBoost: Int
        get() = sp.getInt("eq_bass", 0)
        set(value) = sp.edit().putInt("eq_bass", value).apply()

    // ReplayGain volume normalization from file tags
    var rgEnabled: Boolean
        get() = sp.getBoolean("rg_enabled", false)
        set(value) = sp.edit().putBoolean("rg_enabled", value).apply()

    // ---- Metadata & lyrics auto-downloader ----

    /** Hours between background metadata fetches; 0 disables the periodic job. */
    var metaIntervalHours: Int
        get() = sp.getInt("meta_interval_h", 12)
        set(value) = sp.edit().putInt("meta_interval_h", value).apply()

    var metaWifiOnly: Boolean
        get() = sp.getBoolean("meta_wifi_only", true)
        set(value) = sp.edit().putBoolean("meta_wifi_only", value).apply()

    var metaArtPrewarm: Boolean
        get() = sp.getBoolean("meta_art_prewarm", true)
        set(value) = sp.edit().putBoolean("meta_art_prewarm", value).apply()

    // ---- Appearance ----

    /** Selected theme id: "iris" (built-in default) or "custom:<name>". */
    var themeId: String
        get() = sp.getString("theme_id", null) ?: "iris"
        set(value) = sp.edit().putString("theme_id", value).apply()

    /** Whether the app follows the system dark mode instead of a fixed mode. */
    var themeFollowSystem: Boolean
        get() = sp.getBoolean("theme_follow_system", true)
        set(value) = sp.edit().putBoolean("theme_follow_system", value).apply()

    var themeDarkOverride: Boolean
        get() = sp.getBoolean("theme_dark_override", false)
        set(value) = sp.edit().putBoolean("theme_dark_override", value).apply()

    // ---- Search history (JSON array of queries, newest first) ----

    var searchHistory: List<String>
        get() = runCatching {
            val arr = org.json.JSONArray(sp.getString("search_history", "[]") ?: "[]")
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())
        set(value) = sp.edit()
            .putString("search_history", org.json.JSONArray(value).toString())
            .apply()

    // ---- Library sorting (songs tab) ----

    enum class SongSort { TITLE, ARTIST, ALBUM, DURATION, RECENTLY_ADDED, RECENTLY_PLAYED, MOST_PLAYED }

    var songSort: SongSort
        get() = runCatching { SongSort.valueOf(sp.getString("song_sort", null) ?: "") }
            .getOrDefault(SongSort.TITLE)
        set(value) = sp.edit().putString("song_sort", value.name).apply()

    var songSortAscending: Boolean
        get() = sp.getBoolean("song_sort_asc", true)
        set(value) = sp.edit().putBoolean("song_sort_asc", value).apply()

    var updateAutoCheck: Boolean
        get() = sp.getBoolean("update_auto_check", true)
        set(value) = sp.edit().putBoolean("update_auto_check", value).apply()

    var artistRepairDone: Boolean
        get() = sp.getBoolean("artist_repair_v2", false)
        set(value) = sp.edit().putBoolean("artist_repair_v2", value).apply()

    /** One-shot: wiped every cached artist bio/picture (they predate the strict resolver). */
    var artistRepairV3: Boolean
        get() = sp.getBoolean("artist_repair_v3", false)
        set(value) = sp.edit().putBoolean("artist_repair_v3", value).apply()

    /** One-shot: dropped empty subsonic lyric rows written without consulting the server. */
    var lyricsServerRepairV1: Boolean
        get() = sp.getBoolean("lyrics_server_repair_v1", false)
        set(value) = sp.edit().putBoolean("lyrics_server_repair_v1", value).apply()

    /** Last update tag a heads-up notification was posted for; "" = none yet. */
    var lastNotifiedTag: String
        get() = sp.getString("update_notified_tag", null) ?: ""
        set(value) = sp.edit().putString("update_notified_tag", value).apply()

    /** Last update tag the user dismissed (or started) from the launch popup; "" = none yet. */
    var seenUpdateTag: String
        get() = sp.getString("update_seen_tag", null) ?: ""
        set(value) = sp.edit().putString("update_seen_tag", value).apply()

    /** Whether to show custom server name in stream tags (e.g. Stream (dav/jellyfin) vs Stream (jellyfin)). */
    var showServerNameInStreamTag: Boolean
        get() = sp.getBoolean("show_server_name_stream_tag", true)
        set(value) = sp.edit().putBoolean("show_server_name_stream_tag", value).apply()

    // ---- Telegram Proxy settings ----

    var tgProxyEnabled: Boolean
        get() = sp.getBoolean("tg_proxy_enabled", false)
        set(value) = sp.edit().putBoolean("tg_proxy_enabled", value).apply()

    var tgProxyType: String
        get() = sp.getString("tg_proxy_type", "MTPROTO") ?: "MTPROTO"
        set(value) = sp.edit().putString("tg_proxy_type", value).apply()

    var tgProxyHost: String
        get() = sp.getString("tg_proxy_host", "") ?: ""
        set(value) = sp.edit().putString("tg_proxy_host", value).apply()

    var tgProxyPort: Int
        get() = sp.getInt("tg_proxy_port", 443)
        set(value) = sp.edit().putInt("tg_proxy_port", value).apply()

    var tgProxySecret: String
        get() = sp.getString("tg_proxy_secret", "") ?: ""
        set(value) = sp.edit().putString("tg_proxy_secret", value).apply()

    var tgProxyUser: String
        get() = sp.getString("tg_proxy_user", "") ?: ""
        set(value) = sp.edit().putString("tg_proxy_user", value).apply()

    var tgProxyPass: String
        get() = sp.getString("tg_proxy_pass", "") ?: ""
        set(value) = sp.edit().putString("tg_proxy_pass", value).apply()
}
