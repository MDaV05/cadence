package com.cadence.music.data.source

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore

@SuppressLint("InlinedApi")
internal fun localMediaProjection(sdkInt: Int): Array<String> = buildList {
    add(MediaStore.Audio.Media._ID)
    add(MediaStore.Audio.Media.TITLE)
    add(MediaStore.Audio.Media.ARTIST)
    add(MediaStore.Audio.Media.ALBUM)
    add(MediaStore.Audio.Media.ALBUM_ID)
    add(MediaStore.Audio.Media.DURATION)
    add(MediaStore.Audio.Media.SIZE)
    add(MediaStore.Audio.Media.TRACK)
    add(MediaStore.Audio.Media.DATE_MODIFIED)
    // Genre and album_artist became direct Media columns in R (API 30); Q (API 29) crashes on GENRE.
    if (sdkInt >= Build.VERSION_CODES.R) {
        add(MediaStore.Audio.Media.GENRE)
        add("album_artist")
    }
}.toTypedArray()

internal fun parseLocalTrackNumber(rawTrack: Int): Int {
    if (rawTrack <= 0) return 0
    val discTrack = rawTrack % 1000
    return if (rawTrack >= 1000 && discTrack > 0) discTrack else rawTrack
}

class LocalSource(private val context: Context) : MusicSource {

    override val id = "local"

    // ContentResolver.query does blocking Binder I/O — never run on Main.
    suspend fun scan(): List<Track> = kotlinx.coroutines.withContext(
        kotlinx.coroutines.Dispatchers.IO
    ) {
        val tracks = mutableListOf<Track>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = localMediaProjection(Build.VERSION.SDK_INT)
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        context.contentResolver.query(collection, projection, selection, null, null)?.use { c ->
            val idC = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val sizeC = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val trackC = c.getColumnIndex(MediaStore.Audio.Media.TRACK)
            val modC = c.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
            val genreC = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                c.getColumnIndex(MediaStore.Audio.Media.GENRE)
            } else -1
            val albumArtistC = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                c.getColumnIndex("album_artist")
            } else -1
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(collection, c.getLong(idC))
                val genre = if (genreC >= 0) c.getString(genreC)?.trim()?.takeIf { it.isNotBlank() } else null
                val albumArtist = if (albumArtistC >= 0) c.getString(albumArtistC)?.takeIf { it.isNotBlank() } else null
                tracks += Track(
                    key = "local:${c.getLong(idC)}",
                    sourceId = id,
                    title = c.getString(titleC) ?: "Unknown",
                    artist = c.getString(artistC) ?: "Unknown",
                    album = c.getString(albumC) ?: "Unknown",
                    durationMs = c.getLong(durC),
                    localPath = uri.toString(),
                    albumMediaId = c.getLong(albumIdC),
                    albumArtist = albumArtist,
                    genre = genre,
                    sizeBytes = c.getLong(sizeC),
                    trackNumber = parseLocalTrackNumber(if (trackC >= 0) c.getInt(trackC) else 0),
                    modifiedSec = if (modC >= 0) c.getLong(modC) else 0L,
                )
            }
        }
        tracks
    }

    override suspend fun streamUrl(track: Track): String? = track.localPath
}
