package com.cadence.music.data.source.telegram

import android.content.Context
import com.cadence.music.data.prefs.ServerEntry
import com.cadence.music.data.source.Album
import com.cadence.music.data.source.MusicSource
import com.cadence.music.data.source.Track
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Parses comma- or semicolon-separated chat IDs or 'me' into distinct Long chat IDs.
 */
fun parseTelegramChatIds(rawUrl: String, myUserId: Long?): List<Long> {
    val raw = rawUrl.trim()
    if (raw.isBlank() || raw.equals("me", ignoreCase = true) || raw.equals("saved", ignoreCase = true)) {
        return if (myUserId != null && myUserId != 0L) listOf(myUserId) else emptyList()
    }
    return raw.split(',', ';')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .mapNotNull { token ->
            if (token.equals("me", ignoreCase = true) || token.equals("saved", ignoreCase = true)) {
                if (myUserId != null && myUserId != 0L) myUserId else null
            } else {
                token.toLongOrNull()
            }
        }
        .distinct()
}

class TelegramSource internal constructor(
    private val entry: ServerEntry,
    private val manager: TelegramManager,
    private val proxy: TelegramStreamProxy,
) : MusicSource {

    constructor(context: Context, entry: ServerEntry) : this(
        entry = entry,
        manager = TelegramManager.get(context),
        proxy = TelegramStreamProxy.get(context),
    )

    override val id: String = "telegram"

    // Cache of fetched audio messages by album key
    private val albumCache = ConcurrentHashMap<String, List<Track>>()

    private fun urlNeedsMyUserId(rawUrl: String): Boolean {
        val raw = rawUrl.trim()
        if (raw.isBlank() || raw.equals("me", ignoreCase = true) || raw.equals("saved", ignoreCase = true)) {
            return true
        }
        return raw.split(',', ';')
            .map { it.trim() }
            .any { it.equals("me", ignoreCase = true) || it.equals("saved", ignoreCase = true) }
    }

    private suspend fun targetChatIds(): List<Long> {
        val configuredId = entry.userId?.toLongOrNull()
        val myUserId = configuredId ?: if (urlNeedsMyUserId(entry.url)) {
            manager.getMyUserId() ?: throw IllegalStateException("Telegram user ID unavailable")
        } else {
            null
        }
        return parseTelegramChatIds(entry.url, myUserId)
    }

    override suspend fun ping(): Boolean {
        return manager.isReady()
    }

    private fun tracksFromMessages(
        messages: List<TdApi.Message>,
        chatTitle: String,
        albumKey: String,
    ): List<Track> {
        val tracks = mutableListOf<Track>()
        for (msg in messages) {
            val audio = (msg.content as? TdApi.MessageAudio)?.audio ?: continue
            val remoteId = audio.audio?.remote?.id ?: continue

            val thumb = audio.albumCoverThumbnail ?: audio.externalAlbumCovers?.firstOrNull()
            val thumbRemoteId = thumb?.file?.remote?.id
            if (thumbRemoteId != null) {
                manager.registerAudioArtwork(remoteId, thumbRemoteId)
                thumb.file?.takeIf { it.local?.isDownloadingCompleted != true }?.let {
                    manager.downloadFileAsync(it.id)
                }
            }

            val title = audio.title.ifBlank {
                audio.fileName.ifBlank { "Track ${msg.id}" }.substringBeforeLast('.')
            }
            val artist = audio.performer.ifBlank { chatTitle }
            tracks += Track(
                key = "tg:$remoteId",
                sourceId = id,
                title = title,
                artist = artist,
                album = chatTitle,
                albumKey = albumKey,
                durationMs = audio.duration * 1000L,
                localPath = null,
                streamUrl = proxy.streamUrl(remoteId),
                sizeBytes = audio.audio?.size ?: 0,
            )
        }
        return tracks
    }

    override suspend fun listAlbums(): List<Album> {
        if (!manager.isReady()) throw IllegalStateException("Telegram client not ready")

        val chatIds = targetChatIds()
        if (chatIds.isEmpty()) return emptyList()

        val albums = mutableListOf<Album>()
        val newCache = HashMap<String, List<Track>>()

        for (chatId in chatIds) {
            val chat = manager.getChat(chatId)
            val savedId = entry.userId?.toLongOrNull() ?: manager.myUserId
            val chatTitle = chat?.title?.ifBlank { null }
                ?: if (chatId == savedId) "Saved Messages" else "Chat $chatId"
            val messages = manager.getAudioMessages(chatId)
            val albumKey = "tg:chat:$chatId"
            val tracks = tracksFromMessages(messages, chatTitle, albumKey)

            // Register chat photo as album cover
            val chatPhoto = chat?.photo?.small ?: chat?.photo?.big
            val photoRemoteId = chatPhoto?.remote?.id
            if (photoRemoteId != null) {
                manager.registerChatArtwork(albumKey, photoRemoteId)
                if (chatPhoto.local?.isDownloadingCompleted != true) {
                    manager.downloadFileAsync(chatPhoto.id)
                }
            }

            if (tracks.isNotEmpty()) {
                newCache[albumKey] = tracks
                albums += Album(
                    key = albumKey,
                    sourceId = id,
                    title = chatTitle,
                    artist = "Telegram ($chatTitle)",
                    year = null,
                    remoteCreated = null,
                )
            }
        }
        albumCache.clear()
        albumCache.putAll(newCache)
        return albums
    }

    override suspend fun albumTracksByKey(albumKey: String): List<Track> {
        albumCache[albumKey]?.let { return it }
        val chatId = albumKey.removePrefix("tg:chat:").toLongOrNull() ?: return emptyList()
        if (!manager.isReady()) throw IllegalStateException("Telegram client not ready")
        val chatTitle = manager.getChatTitle(chatId) ?: "Chat $chatId"
        val messages = manager.getAudioMessages(chatId)
        val tracks = tracksFromMessages(messages, chatTitle, albumKey)
        albumCache[albumKey] = tracks
        return tracks
    }

    override suspend fun streamUrl(track: Track): String? {
        val remoteId = track.key.removePrefix("tg:")
        return proxy.streamUrl(remoteId)
    }

    override suspend fun downloadUrl(songId: String, format: String, bitrate: Int): String? {
        val remoteId = songId.removePrefix("tg:")
        return proxy.streamUrl(remoteId)
    }

    override suspend fun trackCoverArtUrl(remoteTrackKey: String): String? {
        val remoteId = remoteTrackKey.removePrefix("tg:")
        val thumbRemoteId = manager.getAudioArtwork(remoteId)
        if (thumbRemoteId != null) {
            val local = manager.getLocalFilePath(thumbRemoteId)
            if (local != null && File(local).exists()) {
                return "file://$local"
            }
            return proxy.thumbUrl(thumbRemoteId)
        }
        return null
    }

    override suspend fun coverArtUrl(albumKey: String): String? {
        val photoRemoteId = manager.getChatArtwork(albumKey)
        if (photoRemoteId != null) {
            val local = manager.getLocalFilePath(photoRemoteId)
            if (local != null && File(local).exists()) {
                return "file://$local"
            }
            return proxy.thumbUrl(photoRemoteId)
        }
        val firstTrack = albumCache[albumKey]?.firstOrNull()
        if (firstTrack != null) {
            return trackCoverArtUrl(firstTrack.key)
        }
        return null
    }
}
