package com.cadence.music.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.cadence.music.data.downloads.mimeForExtension
import com.cadence.music.data.source.Track
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val SCROBBLE_MAX_MS = 240_000L
private const val MIN_LISTEN_MS = 1_000L
private const val DURATION_WAIT_MS = 5_000L
private const val SLEEP_FADE_MS = 15_000L

internal fun calculateVolumeRamp(remainingMs: Long, fadeDurationMs: Long = SLEEP_FADE_MS): Float {
    if (remainingMs >= fadeDurationMs) return 1.0f
    if (remainingMs <= 0L || fadeDurationMs <= 0L) return 0.0f
    return (remainingMs.toFloat() / fadeDurationMs.toFloat()).coerceIn(0.0f, 1.0f)
}

internal fun listenThresholdMs(durationMs: Long): Long {
    val halfOrCap = if (durationMs > 0L) minOf(durationMs / 2L, SCROBBLE_MAX_MS) else SCROBBLE_MAX_MS
    val minFloor = if (durationMs > 0L) minOf(MIN_LISTEN_MS, durationMs) else MIN_LISTEN_MS
    return halfOrCap.coerceAtLeast(minFloor)
}

internal fun playNextInsertIndex(mediaItemCount: Int, currentMediaItemIndex: Int): Int {
    if (mediaItemCount <= 0) return 0
    return (currentMediaItemIndex + 1).coerceIn(0, mediaItemCount)
}

/** Pause-aware active playing elapsed time tracker for scrobble / play-count gating. */
internal class ListenTracker(
    private val nowMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    var mediaId: String? = null
        private set
    var completed: Boolean = false
        private set
    var generation: Long = 0L
        private set

    private var accumulatedPlayMs: Long = 0L
    private var playStartedAtMs: Long? = null

    fun startTrack(mediaId: String?, isPlaying: Boolean, now: Long = nowMs()) {
        generation++
        this.mediaId = mediaId
        accumulatedPlayMs = 0L
        completed = false
        playStartedAtMs = if (mediaId != null && isPlaying) now else null
    }

    fun onPlayingChanged(isPlaying: Boolean, now: Long = nowMs()) {
        if (mediaId == null || completed) {
            playStartedAtMs = null
            return
        }
        if (isPlaying) {
            if (playStartedAtMs == null) playStartedAtMs = now
        } else {
            playStartedAtMs?.let { accumulatedPlayMs += (now - it).coerceAtLeast(0L) }
            playStartedAtMs = null
        }
    }

    fun elapsedPlayMs(now: Long = nowMs()): Long {
        val live = playStartedAtMs?.let { (now - it).coerceAtLeast(0L) } ?: 0L
        return accumulatedPlayMs + live
    }

    fun remainingToThresholdMs(thresholdMs: Long, now: Long = nowMs()): Long? {
        if (mediaId == null || completed || playStartedAtMs == null) return null
        return (thresholdMs - elapsedPlayMs(now)).coerceAtLeast(0L)
    }

    fun tryComplete(thresholdMs: Long, now: Long = nowMs()): Boolean {
        if (mediaId == null || completed) return false
        if (elapsedPlayMs(now) < thresholdMs) return false
        completed = true
        playStartedAtMs = null
        return true
    }
}

internal sealed interface PendingPlaybackCommand {
    data class PlayNow(val tracks: List<Track>, val startIndex: Int) : PendingPlaybackCommand
    data class PlayNext(val track: Track) : PendingPlaybackCommand
    data class AddToQueue(val track: Track) : PendingPlaybackCommand
    data class PlayExternalItem(val item: MediaItem) : PendingPlaybackCommand
}

internal class StartupCommandBuffer {
    private val queue = mutableListOf<PendingPlaybackCommand>()

    val size: Int
        @Synchronized get() = queue.size

    @Synchronized
    fun enqueue(command: PendingPlaybackCommand) {
        if (command is PendingPlaybackCommand.PlayNow && command.tracks.isEmpty()) return
        queue.add(command)
    }

    @Synchronized
    fun drain(): List<PendingPlaybackCommand> {
        if (queue.isEmpty()) return emptyList()
        val copy = queue.toList()
        queue.clear()
        return copy
    }

    @Synchronized
    fun clear() {
        queue.clear()
    }
}

data class NowPlaying(
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val shuffle: Boolean = false,
    // Player.REPEAT_MODE_OFF / _ALL / _ONE
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val mediaId: String = "",
)

@OptIn(UnstableApi::class)
class PlayerConnection(
    context: Context,
    // Submits one listen; implementers queue it when offline. Called after the
    // listen threshold so skips never reach it.
    private val submitScrobble: suspend (artist: String, title: String, album: String?) -> Unit = { _, _, _ -> },
    // Builds fresh authenticated stream URLs for server tracks at play time;
    // stream URLs are not persisted in the DB (they carry per-request tokens).
    private val resolveStreamUrl: suspend (Track) -> String? = { null },
    // Called with the mediaId of each track once it counts as "listened".
    private val onTrackPlayed: suspend (String) -> Unit = {},
) {

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main +
            CoroutineExceptionHandler { _, _ -> /* playback glue must never crash the app */ }
    )
    private val appContext = context.applicationContext
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() }

    private val _state = MutableStateFlow(NowPlaying())
    val state: StateFlow<NowPlaying> = _state

    private val _sleepRemainingMs = MutableStateFlow<Long?>(null)
    /** Milliseconds left on the sleep timer, or null when inactive. */
    val sleepRemainingMs: StateFlow<Long?> = _sleepRemainingMs
    private var sleepJob: Job? = null
    private var currentFadeFactor: Float = 1.0f

    private val _sleepAtTrackEnd = MutableStateFlow(false)
    /** True when the sleep timer is set to pause at the end of the current track. */
    val sleepAtTrackEnd: StateFlow<Boolean> = _sleepAtTrackEnd

    // Live queue snapshot driven by controller timeline events, so UI observes
    // changes instead of re-reading the controller on every recomposition.
    private val _queue = MutableStateFlow<List<MediaItem>>(emptyList())
    val queueItems: StateFlow<List<MediaItem>> = _queue
    private val _queueIndex = MutableStateFlow(0)
    val queueIndexFlow: StateFlow<Int> = _queueIndex

    // Pending "completed listen" for the current item. Tracks active playing time
    // across pauses so paused time never advances the scrobble threshold.
    private val listenTracker = ListenTracker(clockMs)
    private var listenJob: Job? = null

    private val startupBuffer = StartupCommandBuffer()
    private val commandMutex = Mutex()
    @Volatile private var released = false
    @Volatile private var connectFailed = false

    var controller: MediaController? = null
        private set

    init {
        scope.launch {
            val c = try {
                val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
                MediaController.Builder(appContext, token).buildAsync().await()
            } catch (_: Exception) {
                connectFailed = true
                startupBuffer.clear()
                return@launch // service unavailable; stay inert rather than crash at startup
            }
            if (released || !currentCoroutineContext().isActive) {
                c.release()
                return@launch
            }
            controller = c
            // Reconnects (e.g. process restart while the service plays on) get
            // no transition event — seed the state from the current item.
            val current = c.currentMediaItem
            _state.value = _state.value.copy(
                mediaId = current?.mediaId ?: "",
                title = current?.mediaMetadata?.title?.toString() ?: "",
                artist = current?.mediaMetadata?.artist?.toString() ?: "",
                isPlaying = effectiveIsPlaying(c.isPlaying, c.playWhenReady, c.playbackState),
                shuffle = c.shuffleModeEnabled,
                repeatMode = c.repeatMode,
            )
            refreshQueue(c)
            if (currentFadeFactor < 1.0f) {
                sendSleepFade(c, currentFadeFactor)
            }
            current?.let {
                listenTracker.startTrack(it.mediaId, c.isPlaying, clockMs())
                if (c.isPlaying) armListenJob(c, it)
            }
            c.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.value = _state.value.copy(
                        isPlaying = effectiveIsPlaying(isPlaying, c.playWhenReady, c.playbackState),
                    )
                    listenTracker.onPlayingChanged(isPlaying, clockMs())
                    if (isPlaying) {
                        armListenJob(c, c.currentMediaItem)
                    } else {
                        listenJob?.cancel()
                        listenJob = null
                    }
                }

                override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                    _state.value = _state.value.copy(shuffle = enabled)
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    _state.value = _state.value.copy(repeatMode = repeatMode)
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    // End-of-track sleep: the previous item just completed — pause
                    // before the next one gets going.
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && _sleepAtTrackEnd.value) {
                        endOfTrackPause(c)
                    }
                    val title = mediaItem?.mediaMetadata?.title?.toString() ?: ""
                    val artist = mediaItem?.mediaMetadata?.artist?.toString() ?: ""
                    _state.value = _state.value.copy(
                        mediaId = mediaItem?.mediaId ?: "",
                        title = title,
                        artist = artist,
                        isPlaying = effectiveIsPlaying(c.isPlaying, c.playWhenReady, c.playbackState),
                    )
                    listenTracker.startTrack(mediaItem?.mediaId, c.isPlaying, clockMs())
                    armListenJob(c, mediaItem)
                    refreshQueue(c)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    _state.value = _state.value.copy(
                        isPlaying = effectiveIsPlaying(c.isPlaying, c.playWhenReady, playbackState),
                    )
                    // Queue's very end: no transition event, just STATE_ENDED.
                    if (playbackState == Player.STATE_ENDED && _sleepAtTrackEnd.value) {
                        endOfTrackPause(c)
                    }
                }

                override fun onPositionDiscontinuity(
                    newPosition: Player.PositionInfo,
                    oldPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    // Repeat-one replays the same item with no transition event:
                    // an auto transition inside one item is a completed loop.
                    val looped = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION &&
                        oldPosition.mediaItemIndex == newPosition.mediaItemIndex
                    if (looped) {
                        val item = newPosition.mediaItem ?: c.currentMediaItem
                        if (item != null && item.mediaId == listenTracker.mediaId) {
                            val durMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
                            if (listenTracker.tryComplete(listenThresholdMs(durMs), clockMs())) {
                                scope.launch { completeListen(item) }
                            }
                        }
                        listenTracker.startTrack(item?.mediaId, c.isPlaying, clockMs())
                        armListenJob(c, item)
                        if (_sleepAtTrackEnd.value) {
                            endOfTrackPause(c)
                        }
                    }
                }

                override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                    refreshQueue(c)
                }
            })

            val queued = startupBuffer.drain()
            if (queued.isNotEmpty()) {
                commandMutex.withLock {
                    for (cmd in queued) {
                        executeCommand(c, cmd)
                    }
                }
            }
        }
    }

    /** Arms the listen timer for ONLY the remaining active playing duration. */
    private fun armListenJob(c: MediaController, item: MediaItem?) {
        listenJob?.cancel()
        listenJob = null
        val key = item?.mediaId
        if (item == null || key.isNullOrEmpty() || !c.isPlaying || listenTracker.completed) return
        val gen = listenTracker.generation
        listenJob = scope.launch {
            // Transition fires before prepare finishes, so duration isn't known
            // yet — wait for it (or fall back to the 4-minute cap) rather than
            // collapsing the threshold to its minimum.
            var durMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            var waitedMs = 0L
            while (durMs == 0L && waitedMs < DURATION_WAIT_MS && c.isPlaying) {
                delay(250)
                waitedMs += 250
                durMs = c.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            }
            if (listenTracker.generation != gen || c.currentMediaItem?.mediaId != key || !c.isPlaying) {
                return@launch
            }
            val thresholdMs = listenThresholdMs(durMs)
            val remainingMs = listenTracker.remainingToThresholdMs(thresholdMs, clockMs()) ?: return@launch
            if (remainingMs > 0L) delay(remainingMs)
            if (listenTracker.generation != gen || c.currentMediaItem?.mediaId != key || !c.isPlaying) {
                return@launch
            }
            if (listenTracker.tryComplete(thresholdMs, clockMs())) {
                listenJob = null
                completeListen(item)
            }
        }
    }

    private suspend fun completeListen(item: MediaItem) {
        runCatching { onTrackPlayed(item.mediaId) }
        val title = item.mediaMetadata.title?.toString().orEmpty()
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val album = item.mediaMetadata.albumTitle?.toString()
        if (title.isNotBlank() && artist.isNotBlank()) {
            withContext(Dispatchers.IO) {
                runCatching { submitScrobble(artist, title, album) }
            }
        }
    }

    private fun refreshQueue(c: MediaController) {
        _queue.value = List(c.mediaItemCount) { c.getMediaItemAt(it) }
        _queueIndex.value = c.currentMediaItemIndex
    }

    fun playNow(tracks: List<Track>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        dispatchOrQueue(PendingPlaybackCommand.PlayNow(tracks, startIndex))
    }

    fun shuffleAll(tracks: List<Track>) {
        playNow(tracks.shuffled(), 0)
    }

    /** Inserts a track right after the current one without disturbing the rest. */
    fun playNext(track: Track) {
        dispatchOrQueue(PendingPlaybackCommand.PlayNext(track))
    }

    /** Appends a track to the end of the queue. */
    fun addToQueue(track: Track) {
        dispatchOrQueue(PendingPlaybackCommand.AddToQueue(track))
    }

    /** Replaces the queue with an external audio [MediaItem] opened via ACTION_VIEW. */
    fun playExternalItem(item: MediaItem) {
        dispatchOrQueue(PendingPlaybackCommand.PlayExternalItem(item))
    }

    private fun dispatchOrQueue(command: PendingPlaybackCommand) {
        if (released || connectFailed) return
        val c = controller
        if (c == null) {
            startupBuffer.enqueue(command)
            return
        }
        scope.launch {
            commandMutex.withLock {
                executeCommand(c, command)
            }
        }
    }

    private suspend fun executeCommand(c: MediaController, command: PendingPlaybackCommand) {
        when (command) {
            is PendingPlaybackCommand.PlayNow -> {
                val items = command.tracks.mapNotNull { it.toMediaItem() }
                if (items.isEmpty()) return
                val targetIndex = command.startIndex.coerceIn(0, items.size - 1)
                c.setMediaItems(items, targetIndex, 0L)
                c.prepare()
                c.play()
            }
            is PendingPlaybackCommand.PlayNext -> {
                val item = command.track.toMediaItem() ?: return
                if (c.mediaItemCount == 0) {
                    c.setMediaItem(item)
                    c.prepare()
                    c.play()
                } else {
                    c.addMediaItem(playNextInsertIndex(c.mediaItemCount, c.currentMediaItemIndex), item)
                }
            }
            is PendingPlaybackCommand.AddToQueue -> {
                val item = command.track.toMediaItem() ?: return
                c.addMediaItem(item)
            }
            is PendingPlaybackCommand.PlayExternalItem -> {
                c.setMediaItems(listOf(command.item), 0, 0L)
                c.prepare()
                c.play()
            }
        }
    }

    fun moveQueueItem(from: Int, to: Int) {
        val count = controller?.mediaItemCount ?: 0
        if (count <= 1) return
        controller?.moveMediaItem(from, to.coerceIn(0, count - 1))
    }

    fun togglePlayPause() {
        val c = controller ?: return
        if (effectiveIsPlaying(c.isPlaying, c.playWhenReady, c.playbackState)) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            c.play()
        }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
    }

    fun next() { controller?.seekToNextMediaItem() }
    fun previous() { controller?.seekToPreviousMediaItem() }

    fun toggleShuffle() {
        val c = controller ?: return
        c.shuffleModeEnabled = !c.shuffleModeEnabled
    }

    /** Cycles repeat OFF -> ALL -> ONE -> OFF. */
    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    private fun setSleepFade(factor: Float) {
        val clamped = factor.coerceIn(0.0f, 1.0f)
        currentFadeFactor = clamped
        controller?.let { sendSleepFade(it, clamped) }
    }

    private fun sendSleepFade(c: MediaController, factor: Float) {
        c.sendCustomCommand(
            SessionCommand(PlaybackService.ACTION_SET_SLEEP_FADE, Bundle.EMPTY),
            Bundle().apply { putFloat(PlaybackService.EXTRA_FADE_FACTOR, factor) },
        )
    }

    /** Pauses playback after [minutes]; shows remaining time via [sleepRemainingMs] with a gentle 15s volume fade-out. */
    fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        if (minutes <= 0) return
        sleepJob = scope.launch {
            val endAt = clockMs() + minutes * 60_000L
            while (true) {
                val remaining = endAt - clockMs()
                if (remaining <= 0) break
                _sleepRemainingMs.value = remaining
                // Gentle fade-out during final 15 seconds, multiplied with ReplayGain in PlaybackService.
                setSleepFade(calculateVolumeRamp(remaining, fadeDurationMs = SLEEP_FADE_MS))
                delay(minOf(1_000L, remaining))
            }
            _sleepRemainingMs.value = null
            controller?.pause()
            delay(150L)
            setSleepFade(1.0f)
        }
    }

    /** Pauses the player when the current track completes ("End of track" sleep). */
    fun sleepAtEndOfTrack() {
        cancelSleepTimer()
        _sleepAtTrackEnd.value = true
    }

    private fun endOfTrackPause(c: MediaController) {
        _sleepAtTrackEnd.value = false
        c.pause()
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        _sleepRemainingMs.value = null
        _sleepAtTrackEnd.value = false
        setSleepFade(1.0f)
    }

    fun jumpTo(index: Int) {
        controller?.seekToDefaultPosition(index)
        controller?.play()
    }

    fun removeFromQueue(index: Int) {
        controller?.removeMediaItem(index)
    }

    fun release() {
        released = true
        startupBuffer.clear()
        listenJob?.cancel()
        cancelSleepTimer()
        controller?.release()
        controller = null
        scope.cancel()
    }

    /** Null when the track has no playable URI (skipped from the queue instead of crashing). */
    private suspend fun Track.toMediaItem(): MediaItem? {
        val uri = localPath ?: runCatching { resolveStreamUrl(this) }.getOrNull() ?: return null
        return MediaItem.Builder()
            .setUri(uri)
            .setMimeType(localPath?.let { mimeForExtension(it.substringAfterLast('.', "")) })
            .setMediaId(key)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .build()
            )
            .build()
    }
}
