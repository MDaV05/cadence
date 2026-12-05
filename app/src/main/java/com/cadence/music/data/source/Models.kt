package com.cadence.music.data.source

data class Track(
    val key: String,
    val sourceId: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumKey: String? = null,
    val durationMs: Long,
    val localPath: String?,
    val streamUrl: String? = null,
    // MediaStore ALBUM_ID for local tracks (offline album art).
    val albumMediaId: Long? = null,
    // Server-side starred/favorite state (Subsonic only).
    val starred: Boolean = false,
    val albumArtist: String? = null,
    // First genre tag (local MediaStore reads only; server sources null for now).
    val genre: String? = null,
    // Advertised source file size, when the backend exposes one.
    val sizeBytes: Long = 0,
    val trackNumber: Int = 0,
    // Last modification timestamp in seconds (local MediaStore DATE_MODIFIED).
    val modifiedSec: Long = 0,
)

/** Returns trimmed non-blank string, or null when missing, empty, or explicit JSON null. */
internal fun org.json.JSONObject.optText(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

/** Non-2xx HTTP failure (subclass of IOException so callers treat HTTP failures uniformly). */
internal class HttpStatusException(val code: Int, message: String) : java.io.IOException(message)

data class Album(
    val key: String,
    val sourceId: String,
    val title: String,
    val artist: String,
    val year: Int?,
    val remoteCreated: String? = null,
)
