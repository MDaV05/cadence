package com.cadence.music.data.source.bale

import com.cadence.music.data.prefs.ServerEntry
import com.cadence.music.data.source.Album
import com.cadence.music.data.source.HttpStatusException
import com.cadence.music.data.source.MusicSource
import com.cadence.music.data.source.Track
import com.cadence.music.data.source.fetchJsonSameOrigin
import com.cadence.music.data.source.optText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

class BaleSource(
    private val entry: ServerEntry,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val fileUrlTtlMs: Long = FILE_URL_TTL_MS,
) : MusicSource {

    override val id: String = entry.id

    private val baseUrl: String = entry.url.ifBlank { "https://tapi.bale.ai" }.trim().removeSuffix("/")
    private val token: String = (entry.token ?: entry.password).orEmpty().trim()
    // Screens.kt defaults blank channel input to "Bale Channel"; treat that display
    // placeholder as unconfigured rather than passing it to getChat?chat_id=.
    private val targetChat: String = entry.user.trim()
        .takeUnless { it.equals("Bale Channel", ignoreCase = true) }
        .orEmpty()

    private data class CachedFileUrl(val url: String, val expiresAtMs: Long)

    private val albumCache = ConcurrentHashMap<String, List<Track>>()
    private val fileUrlCache = ConcurrentHashMap<String, CachedFileUrl>()

    private fun httpGet(path: String): JSONObject {
        if (token.isBlank()) throw IOException("Bale bot token is not configured")
        val obj = fetchJsonSameOrigin("$baseUrl/bot$token/$path") { conn ->
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
        }
        if (!obj.optBoolean("ok", false)) {
            val code = obj.optInt("error_code", 0)
            val desc = obj.optText("description") ?: "ok=false"
            if (code > 0) throw HttpStatusException(code, "Bale API error $code on $path: $desc")
            throw IOException("Bale API error on $path: $desc")
        }
        return obj
    }

    override suspend fun ping(): Boolean = withContext(Dispatchers.IO) {
        runCatching { httpGet("getMe").optBoolean("ok", false) }.getOrDefault(false)
    }

    override suspend fun listAlbums(): List<Album> = withContext(Dispatchers.IO) {
        albumCache.clear()
        val updates = httpGet("getUpdates?limit=100")
        val resultArr = updates.optJSONArray("result")
            ?: throw IOException("Missing result in Bale getUpdates response")

        var resolvedTargetId: String? = null
        var resolvedTargetTitle: String? = null
        var resolvedTargetUsername: String? = null
        if (targetChat.isNotBlank()) {
            val encodedChat = URLEncoder.encode(targetChat, "UTF-8")
            val chatObj = try {
                httpGet("getChat?chat_id=$encodedChat").optJSONObject("result")
            } catch (e: HttpStatusException) {
                if (e.code == 400) null else throw e
            }
            resolvedTargetId = chatObj?.optText("id")
            resolvedTargetTitle = chatObj?.optText("title")
            resolvedTargetUsername = chatObj?.optText("username")
        }

        val chatTracks = mutableMapOf<String, MutableList<Track>>()
        val chatTitles = mutableMapOf<String, String>()

        for (i in 0 until resultArr.length()) {
            val item = resultArr.optJSONObject(i) ?: continue
            val msg = item.optJSONObject("message")
                ?: item.optJSONObject("channel_post")
                ?: item.optJSONObject("edited_message")
                ?: item.optJSONObject("edited_channel_post")
                ?: continue

            val chat = msg.optJSONObject("chat") ?: continue
            val chatId = chat.optText("id") ?: continue
            val chatUsername = chat.optText("username")
            val chatTitle = chat.optText("title") ?: chatUsername ?: "Bale Music Channel"

            if (targetChat.isNotBlank()) {
                val targetHandle = targetChat.removePrefix("@")
                val matches = chatId == resolvedTargetId ||
                    chatId == targetChat ||
                    (chatUsername != null && (chatUsername.equals(targetHandle, ignoreCase = true) || chatUsername.equals(resolvedTargetUsername, ignoreCase = true))) ||
                    chatTitle.equals(targetChat, ignoreCase = true) ||
                    (resolvedTargetTitle != null && chatTitle.equals(resolvedTargetTitle, ignoreCase = true))
                if (!matches) continue
            }

            chatTitles[chatId] = chatTitle

            val audio = msg.optJSONObject("audio")
                ?: msg.optJSONObject("voice")
                ?: msg.optJSONObject("document")?.takeIf {
                    it.optText("mime_type")?.startsWith("audio/") == true
                } ?: continue

            val fileId = audio.optText("file_id") ?: continue

            val title = audio.optText("title") ?: (
                audio.optText("file_name") ?: "Track ${msg.optLong("message_id")}"
            ).substringBeforeLast('.')
            val performer = audio.optText("performer") ?: chatTitle
            val duration = audio.optLong("duration", 0L)
            val albumKey = "bale:chat:$chatId"

            val track = Track(
                key = "bale:$fileId",
                sourceId = id,
                title = title,
                artist = performer,
                album = chatTitle,
                albumKey = albumKey,
                durationMs = duration * 1000L,
                localPath = null,
                streamUrl = null,
                sizeBytes = audio.optLong("file_size", 0),
            )
            chatTracks.getOrPut(albumKey) { mutableListOf() }.add(track)
        }

        val albums = mutableListOf<Album>()
        for ((albumKey, tracks) in chatTracks) {
            if (tracks.isEmpty()) continue
            val chatId = albumKey.removePrefix("bale:chat:")
            val title = chatTitles[chatId] ?: "Bale Channel"
            albumCache[albumKey] = tracks
            albums += Album(
                key = albumKey,
                sourceId = id,
                title = title,
                artist = "Bale",
                year = null,
                remoteCreated = null,
            )
        }
        albums
    }

    override suspend fun albumTracksByKey(albumKey: String): List<Track> {
        albumCache[albumKey]?.let { return it }
        listAlbums()
        return albumCache[albumKey] ?: emptyList()
    }

    private fun resolveFileUrl(fileId: String): String? {
        if (token.isBlank() || fileId.isBlank()) return null
        val now = clockMs()
        fileUrlCache[fileId]?.let { cached ->
            if (now < cached.expiresAtMs) return cached.url
        }
        val encodedId = URLEncoder.encode(fileId, "UTF-8")
        val res = httpGet("getFile?file_id=$encodedId")
        val filePath = res.optJSONObject("result")?.optText("file_path")?.trimStart('/') ?: return null
        if (filePath.isBlank() || filePath.contains("..") || filePath.contains("://")) return null
        val directUrl = "$baseUrl/file/bot$token/$filePath"
        fileUrlCache[fileId] = CachedFileUrl(directUrl, now + fileUrlTtlMs)
        return directUrl
    }

    override suspend fun streamUrl(track: Track): String? = withContext(Dispatchers.IO) {
        resolveFileUrl(track.key.removePrefix("bale:"))
    }

    override suspend fun downloadUrl(songId: String, format: String, bitrate: Int): String? =
        withContext(Dispatchers.IO) {
            resolveFileUrl(songId.removePrefix("bale:"))
        }

    companion object {
        // Bale Bot API file_path URLs expire; keep cached paths well under ~1h.
        internal const val FILE_URL_TTL_MS = 30L * 60 * 1000
    }
}
