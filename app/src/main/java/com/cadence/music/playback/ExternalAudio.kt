package com.cadence.music.playback

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.cadence.music.data.downloads.mimeForExtension

private val SUPPORTED_EXTERNAL_SCHEMES = setOf("content", "file")
private const val FALLBACK_EXTERNAL_TITLE = "Audio Track"

/**
 * The [MediaItem] is parcelled over the MediaController binder, whose
 * transaction buffer is ~1 MB. Oversized embedded covers would raise
 * TransactionTooLargeException, so they are dropped rather than sent.
 */
private const val MAX_ARTWORK_BYTES = 256 * 1024

internal fun isSupportedExternalScheme(scheme: String?): Boolean =
    scheme?.lowercase() in SUPPORTED_EXTERNAL_SCHEMES

internal fun deriveFallbackTitle(displayName: String?, lastPathSegment: String?): String {
    val raw = displayName?.trim()?.takeIf { it.isNotEmpty() }
        ?: lastPathSegment?.trim()?.takeIf { it.isNotEmpty() }
        ?: return FALLBACK_EXTERNAL_TITLE
    val baseName = raw.substringAfterLast('/').substringAfterLast(':').trim()
    if (baseName.isEmpty()) return FALLBACK_EXTERNAL_TITLE
    val dotIdx = baseName.lastIndexOf('.')
    val stripped = if (dotIdx > 0) baseName.substring(0, dotIdx).trim() else baseName
    return stripped.ifEmpty { baseName }
}

/**
 * Keeps UI playing state steady across transient [Player.STATE_BUFFERING] gaps
 * (such as track skips or initial buffering) when [playWhenReady] is true.
 */
internal fun effectiveIsPlaying(
    isPlaying: Boolean,
    playWhenReady: Boolean,
    playbackState: Int,
): Boolean = isPlaying || (playWhenReady && playbackState == Player.STATE_BUFFERING)

internal fun extractAudioViewUri(intent: Intent?): Uri? {
    if (intent?.action != Intent.ACTION_VIEW) return null
    val uri = intent.data ?: return null
    return uri.takeIf { isSupportedExternalScheme(it.scheme) }
}

private fun String?.cleanConcreteMimeType(): String? {
    val cleaned = this?.substringBefore(';')?.trim()?.lowercase() ?: return null
    if (cleaned.isEmpty() || cleaned.endsWith("/*") || cleaned == "application/octet-stream") {
        return null
    }
    return cleaned
}

internal fun resolveExternalMimeType(
    explicitMimeType: String?,
    resolverMimeType: String?,
    retrieverMimeType: String?,
    fileNameHint: String?,
): String? {
    val extCandidate = fileNameHint.orEmpty()
    val extensionMime = if ('.' in extCandidate) {
        mimeForExtension(extCandidate.substringAfterLast('.', ""))
    } else {
        null
    }
    return explicitMimeType.cleanConcreteMimeType()
        ?: resolverMimeType.cleanConcreteMimeType()
        ?: retrieverMimeType.cleanConcreteMimeType()
        ?: extensionMime
}

internal fun buildExternalMediaItem(
    context: Context,
    uri: Uri,
    explicitMimeType: String? = null,
): MediaItem {
    val displayName = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()

    val resolverMimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()

    var title: String? = null
    var artist: String? = null
    var album: String? = null
    var artworkData: ByteArray? = null
    var retrieverMimeType: String? = null

    val retriever = MediaMetadataRetriever()
    try {
        val opened = runCatching { retriever.setDataSource(context, uri) }.isSuccess
        if (opened) {
            title = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            artist = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?.trim()?.takeIf { it.isNotEmpty() }
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                        ?.trim()?.takeIf { it.isNotEmpty() }
            }.getOrNull()
            album = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            artworkData = runCatching { retriever.embeddedPicture }.getOrNull()
            retrieverMimeType = runCatching {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            }.getOrNull()
        }
    } finally {
        runCatching { retriever.release() }
    }

    val resolvedTitle = title ?: deriveFallbackTitle(displayName, uri.lastPathSegment)
    val resolvedMimeType = resolveExternalMimeType(
        explicitMimeType = explicitMimeType,
        resolverMimeType = resolverMimeType,
        retrieverMimeType = retrieverMimeType,
        fileNameHint = displayName ?: uri.lastPathSegment,
    )

    val metadataBuilder = MediaMetadata.Builder()
        .setTitle(resolvedTitle)
    if (artist != null) metadataBuilder.setArtist(artist)
    if (album != null) metadataBuilder.setAlbumTitle(album)
    if (artworkData != null && artworkData.size in 1..MAX_ARTWORK_BYTES) {
        metadataBuilder.setArtworkData(artworkData, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
    }

    return MediaItem.Builder()
        .setUri(uri)
        .setMimeType(resolvedMimeType)
        .setMediaId("external:$uri")
        .setMediaMetadata(metadataBuilder.build())
        .build()
}
