package com.cadence.music.playback

import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.cadence.music.CadenceApp
import com.cadence.music.data.db.TrackEntity
import com.cadence.music.data.downloads.mimeForExtension
import com.cadence.music.data.prefs.cacheBytes
import com.cadence.music.data.resumeLookupIds
import com.cadence.music.data.source.Track
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import kotlin.math.pow

internal fun replayGainMultiplier(replayGainDb: Float?): Float {
    if (replayGainDb == null || replayGainDb.isNaN()) return 1.0f
    return 10.0.pow(replayGainDb.toDouble() / 20.0).toFloat().coerceIn(0.0f, 1.0f)
}

internal fun combinedVolume(rgGain: Float, fadeFactor: Float): Float =
    (rgGain.coerceIn(0.0f, 1.0f) * fadeFactor.coerceIn(0.0f, 1.0f)).coerceIn(0.0f, 1.0f)

internal class PlaybackVolumeState {
    var rgGain: Float = 1.0f
        private set
    var fadeFactor: Float = 1.0f
        private set

    fun setReplayGainDb(db: Float?): Float {
        rgGain = replayGainMultiplier(db)
        return combinedVolume(rgGain, fadeFactor)
    }

    fun setFadeFactor(factor: Float): Float {
        fadeFactor = factor.coerceIn(0.0f, 1.0f)
        return combinedVolume(rgGain, fadeFactor)
    }
}

internal class PlaybackRetryGuard {
    private val retriedIds = mutableSetOf<String>()
    private var pendingRetryId: String? = null

    @Synchronized
    fun beginRetry(mediaId: String): Boolean = retriedIds.add(mediaId)

    @Synchronized
    fun markPendingReplace(mediaId: String) {
        pendingRetryId = mediaId
    }

    @Synchronized
    fun onMediaItemTransition(mediaId: String?, isPlaylistChanged: Boolean) {
        if (isPlaylistChanged && mediaId != null && mediaId == pendingRetryId) {
            pendingRetryId = null
            return
        }
        pendingRetryId = null
        retriedIds.clear()
    }

    @Synchronized
    fun onPlaybackReady(mediaId: String?) {
        pendingRetryId = null
        if (mediaId != null) retriedIds.remove(mediaId)
    }

    fun shouldApplyReplace(currentMediaId: String?, targetMediaId: String): Boolean =
        currentMediaId == targetMediaId
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {

    private var session: MediaLibrarySession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var replayGainJob: Job? = null
    private var widgetJob: Job? = null
    private var lastWidgetMediaId: String? = null
    private var lastWidgetArtUrl: String? = null
    private val volumeState = PlaybackVolumeState()
    private val retryGuard = PlaybackRetryGuard()

    private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // saveResumeState() writes resume_* on every transition — must not re-program the EQ.
        when (key) {
            "eq_enabled", "eq_bands", "eq_bass" -> EqManager.apply()
            "rg_enabled" -> applyReplayGain(session?.player?.currentMediaItem?.mediaId)
        }
    }

    override fun onCreate() {
        super.onCreate()
        EqManager.init(this)
        getSharedPreferences("cadence", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(prefsListener)

        val container = (application as? CadenceApp)?.container
        val cacheBytes = container?.prefs?.let { cacheBytes(it.cacheGb, it.cacheUnlimited) }
            ?: cacheBytes(2, false)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(4000)
            .setReadTimeoutMs(8000)
            .setAllowCrossProtocolRedirects(false)
        val baseUpstream: DataSource.Factory = DefaultDataSource.Factory(this, httpFactory)
        val upstream: DataSource.Factory = FallbackDataSource.Factory(
            upstreamFactory = baseUpstream,
            resolveFallback = { uri -> container?.resolveFallbackUrl(uri) },
            onFallbackUsed = { from, to -> container?.onPlaybackUrlFailed(from, to) },
        )
        val cached: DataSource.Factory = CacheDataSource.Factory()
            .setCache(StreamCache.get(applicationContext, cacheBytes))
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cached))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        fun attachEq(sessionId: Int) = EqManager.attach(sessionId)
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) = attachEq(audioSessionId)

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                retryGuard.onMediaItemTransition(
                    mediaItem?.mediaId,
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED,
                )
                pushWidget(mediaItem, player.isPlaying)
                applyReplayGain(mediaItem?.mediaId)
                saveResumeState(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    retryGuard.onPlaybackReady(player.currentMediaItem?.mediaId)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val currentItem = player.currentMediaItem ?: return
                val mediaId = currentItem.mediaId
                val c = (application as? CadenceApp)?.container ?: return
                val entryId = com.cadence.music.data.entryIdOf(mediaId) ?: return
                val entry = c.prefs.entry(entryId) ?: return
                if (entry.secondaryUrl.isNullOrBlank()) return

                if (retryGuard.beginRetry(mediaId)) {
                    c.library.switchActiveUrl(entry.id) ?: return
                    val resumePositionMs = player.currentPosition.coerceAtLeast(0L)
                    serviceScope.launch {
                        val entity = withContext(Dispatchers.IO) {
                            c.database.trackDao().byServerId(mediaId)
                        }
                        val track = entity?.let {
                            Track(
                                key = it.serverId,
                                sourceId = it.sourceId,
                                title = it.title,
                                artist = it.artistName,
                                album = it.albumName,
                                albumKey = it.albumKey,
                                durationMs = it.durationMs,
                                localPath = it.path,
                            )
                        }
                        val newStreamUrl = track?.let { c.library.streamUrlFor(it) } ?: return@launch
                        if (!retryGuard.shouldApplyReplace(player.currentMediaItem?.mediaId, mediaId)) {
                            return@launch
                        }
                        val curIdx = player.currentMediaItemIndex
                        if (curIdx !in 0 until player.mediaItemCount) return@launch
                        val newItem = currentItem.buildUpon().setUri(newStreamUrl).build()
                        retryGuard.markPendingReplace(mediaId)
                        player.replaceMediaItem(curIdx, newItem)
                        if (resumePositionMs > 0L) player.seekTo(curIdx, resumePositionMs)
                        player.prepare()
                        player.play()
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                pushWidget(player.currentMediaItem, isPlaying)
                // Persist the position when playback stops so resumption
                // (media button after swipe-away/reboot) restores it.
                if (!isPlaying) saveResumeState(player)
            }
        })
        attachEq(player.audioSessionId)

        session = MediaLibrarySession.Builder(this, player, object : MediaLibrarySession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult {
                val uid = controller.uid
                val pkg = controller.packageName
                // The session is exported; trust must derive from the real caller, not
                // the client-claimed packageName (a spoofable AIDL field). Primary gate:
                // the binder UID — our own app, or the system/radio UIDs that host the
                // lock-screen/Bluetooth/Auto surfaces — plus media3's server-side
                // isTrusted() (platform MEDIA_CONTENT_CONTROL / notification-listener
                // grant). Package name is only informational for the secondary check.
                val trustedByCaller = uid == android.os.Process.myUid() ||
                    uid == SYSTEM_UID || uid == RADIO_UID || controller.isTrusted
                val trusted = trustedByCaller || isTrustedController(uid, pkg)
                if (!trusted) return MediaSession.ConnectionResult.reject()
                if (uid == android.os.Process.myUid()) {
                    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                        .buildUpon()
                        .add(CMD_SET_SLEEP_FADE)
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(commands)
                        .build()
                }
                return super.onConnect(session, controller)
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> {
                if (customCommand.customAction == ACTION_SET_SLEEP_FADE) {
                    if (controller.uid != android.os.Process.myUid()) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    val factor = args.getFloat(EXTRA_FADE_FACTOR, 1.0f)
                    session.player.volume = volumeState.setFadeFactor(factor)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }

            /** Lets media buttons / Assistant resume playback after swipe-away or reboot. */
            override fun onPlaybackResumption(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
                serviceScope.future { buildResumeQueue() }
        })
            // Tapping the media notification / lock-screen chip must open the app.
            .setSessionActivity(
                android.app.PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, com.cadence.music.MainActivity::class.java),
                    android.app.PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()
    }

    private fun pushWidget(mediaItem: MediaItem?, playing: Boolean) {
        val title = mediaItem?.mediaMetadata?.title?.toString() ?: ""
        val artist = mediaItem?.mediaMetadata?.artist?.toString() ?: ""
        val mediaId = mediaItem?.mediaId
        val c = (application as? CadenceApp)?.container
        widgetJob?.cancel()
        widgetJob = serviceScope.launch {
            val artUrl = if (mediaId != null && c != null) {
                withContext(Dispatchers.IO) {
                    val entity = runCatching { c.database.trackDao().byServerId(mediaId) }.getOrNull()
                    if (entity != null) runCatching { c.artResolver.urlFor(entity) }.getOrNull() else null
                }
            } else null

            lastWidgetMediaId = mediaId
            lastWidgetArtUrl = artUrl

            PlayerWidget.push(
                context = this@PlaybackService,
                title = title,
                artist = artist,
                playing = playing,
                artUrl = artUrl,
            )
        }
    }

    private fun saveResumeState(player: Player) {
        val sp = getSharedPreferences("cadence", MODE_PRIVATE)
        if (player.mediaItemCount == 0 || player.currentMediaItem == null) {
            sp.edit { remove("resume_ids") }
            return
        }
        val ids = JSONArray()
        for (i in 0 until player.mediaItemCount) ids.put(player.getMediaItemAt(i).mediaId)
        sp.edit {
            putString("resume_ids", ids.toString())
            putInt("resume_index", player.currentMediaItemIndex)
            putString("resume_media_id", player.currentMediaItem?.mediaId)
            putLong("resume_position_ms", player.currentPosition.coerceAtLeast(0))
        }
    }

    /** Rebuilds the last queue with fresh stream URLs so the system can resume playback. */
    private suspend fun buildResumeQueue(): MediaSession.MediaItemsWithStartPosition {
        val container = (application as? CadenceApp)?.container
            ?: return MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
        val sp = getSharedPreferences("cadence", MODE_PRIVATE)
        val idsJson = sp.getString("resume_ids", null) ?: return MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
        val savedIndex = sp.getInt("resume_index", 0)
        val savedPosition = sp.getLong("resume_position_ms", 0L)

        val ids = JSONArray(idsJson)
        val items = mutableListOf<MediaItem>()
        var startIndex = 0
        val knownIds = container.prefs.servers.map { it.id }.toSet()
        for (i in 0 until ids.length()) {
            val rawId = ids.optString(i)
            var entity: TrackEntity? = null
            for (candidate in resumeLookupIds(rawId, knownIds)) {
                entity = withContext(Dispatchers.IO) {
                    runCatching { container.database.trackDao().byServerId(candidate) }.getOrNull()
                }
                if (entity != null) break
            }
            entity ?: continue
            if (i == savedIndex) startIndex = items.size
            entity.toMediaItem(container)?.let { items.add(it) }
        }
        if (items.isEmpty()) return MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0)
        // The saved track may have been pruned (DB miss); don't seek the next track mid-way.
        val savedMediaId = sp.getString("resume_media_id", null)
        val position = if (items.getOrNull(startIndex.coerceIn(0, items.size - 1))?.mediaId == savedMediaId) savedPosition else 0L
        return MediaSession.MediaItemsWithStartPosition(items, startIndex.coerceIn(0, items.size - 1), position)
    }

    private suspend fun TrackEntity.toMediaItem(container: com.cadence.music.AppContainer): MediaItem? {
        val uri = path ?: runCatching {
            val track = Track(
                key = serverId, sourceId = sourceId, title = title, artist = artistName,
                album = albumName, albumKey = albumKey, durationMs = durationMs, localPath = null,
            )
            container.library.streamUrlFor(track)
        }.getOrNull() ?: return null
        return MediaItem.Builder()
            .setUri(uri)
            .setMimeType(if (uri.startsWith("file:")) {
                mimeForExtension(uri.substringAfterLast('.', ""))
            } else null)
            .setMediaId(serverId)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artistName)
                    .setAlbumTitle(albumName)
                    .build()
            )
            .build()
    }

    private fun applyReplayGain(mediaId: String?) {
        val p = getSharedPreferences("cadence", MODE_PRIVATE)
        if (!p.getBoolean("rg_enabled", false) || mediaId == null) {
            replayGainJob?.cancel()
            session?.player?.volume = volumeState.setReplayGainDb(null)
            return
        }
        val container = (application as? CadenceApp)?.container ?: return
        // Cancel any in-flight lookup so a slow stale read can't overwrite the
        // volume of a track that already transitioned.
        replayGainJob?.cancel()
        replayGainJob = serviceScope.launch {
            val rg = withContext(Dispatchers.IO) {
                runCatching { container.database.trackDao().byServerId(mediaId)?.replayGainDb }
                    .getOrNull()
            }
            // Stale lookup (slow IO after a fast skip) must not set the new track's volume.
            if (session?.player?.currentMediaItem?.mediaId != mediaId) return@launch
            session?.player?.volume = volumeState.setReplayGainDb(rg)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        widgetJob?.cancel()
        replayGainJob?.cancel()
        session?.player?.let { p ->
            saveResumeState(p)
            val item = p.currentMediaItem
            val cachedArt = if (item?.mediaId != null && item.mediaId == lastWidgetMediaId) lastWidgetArtUrl else null
            PlayerWidget.push(
                context = this,
                title = item?.mediaMetadata?.title?.toString() ?: "Cadence",
                artist = item?.mediaMetadata?.artist?.toString() ?: "Ready to play",
                playing = false,
                artUrl = cachedArt,
            )
        }
        serviceScope.cancel()
        getSharedPreferences("cadence", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(prefsListener)
        EqManager.detach()
        // Media3 order: session first, then player — callbacks must not hit a released player.
        session?.run {
            release()
            player.release()
        }
        session = null
        StreamCache.release()
        super.onDestroy()
    }

    private fun isSystemApp(pkg: String): Boolean = runCatching {
        val flags = packageManager.getApplicationInfo(pkg, 0).flags
        flags and (
            android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            ) != 0
    }.getOrDefault(false)

    // Secondary check: allowlisted controller packages are honored only when the
    // claimed name really belongs to the caller's UID (getPackagesForUid), and the
    // package is a system app or Play-installed. Companion apps (Wear, Auto) are
    // often user apps, not system apps — but a squatted package can never come
    // from Play (name taken by the real listing), while adb/sideloaded installs
    // report a shell/null installer.
    private fun isTrustedController(uid: Int, pkg: String): Boolean {
        if (pkg !in TRUSTED_CONTROLLER_PACKAGES) return false
        val ownerPkgs = packageManager.getPackagesForUid(uid) ?: return false
        if (pkg !in ownerPkgs) return false
        if (isSystemApp(pkg)) return true
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val installer = runCatching {
                packageManager.getInstallSourceInfo(pkg).installingPackageName
            }.getOrNull()
            if (installer == "com.android.vending") return true
        }
        return false
    }

    companion object {
        const val ACTION_SET_SLEEP_FADE = "com.cadence.music.SET_SLEEP_FADE"
        const val EXTRA_FADE_FACTOR = "fade_factor"
        private val CMD_SET_SLEEP_FADE = SessionCommand(ACTION_SET_SLEEP_FADE, Bundle.EMPTY)

        private const val SYSTEM_UID = 1000  // android.uid.system — hosts SystemUI surfaces
        private const val RADIO_UID = 1002   // android.uid.bluetooth — AVRCP (car + headsets)
        // Platform components that legitimately bind a media session's controller.
        private val TRUSTED_CONTROLLER_PACKAGES = setOf(
            "com.android.systemui",                     // lock screen / media resumption
            "com.android.bluetooth",                    // AVRCP (car + headsets)
            "com.google.android.projection.gearhead",   // Android Auto
            "com.google.android.wearable.app",          // Wear OS companion
            "com.samsung.android.app.watchmanager",     // Samsung Galaxy Watch
            "com.google.android.googlequicksearchbox",  // Google app / Assistant
            "com.google.android.as",                    // Pixel ambient services (Assistant)
        )
    }
}
