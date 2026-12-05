package com.cadence.music.data

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.ContentValues
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.edit
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.room.withTransaction
import com.cadence.music.data.db.AlbumEntity
import com.cadence.music.data.db.AlbumArtOverrideEntity
import com.cadence.music.data.db.AppDatabase
import com.cadence.music.data.db.ArtistOverrideEntity
import com.cadence.music.data.db.ArtistTile
import com.cadence.music.data.db.DownloadEntity
import com.cadence.music.data.db.LyricsEntity
import com.cadence.music.data.downloads.DownloadScheduler
import com.cadence.music.data.downloads.DownloadStatus
import com.cadence.music.data.downloads.estimateDownloadBytes
import com.cadence.music.data.downloads.queuedMoveWrites
import com.cadence.music.data.db.TrackArtOverrideEntity
import com.cadence.music.data.db.TrackEntity
import com.cadence.music.data.db.TrackQueries
import com.cadence.music.data.metadata.ArtistInfo
import com.cadence.music.data.prefs.LibraryMode
import com.cadence.music.data.prefs.Prefs
import com.cadence.music.data.prefs.Prefs.SongSort
import com.cadence.music.data.prefs.ServerConfig
import com.cadence.music.data.prefs.ServerEntry
import com.cadence.music.data.prefs.ServerType
import com.cadence.music.data.source.EmbyLikeSource
import com.cadence.music.data.source.EmbySource
import com.cadence.music.data.source.JellyfinSource
import com.cadence.music.data.source.Album
import com.cadence.music.data.source.LocalSource
import com.cadence.music.data.source.PlexSource
import com.cadence.music.data.source.SubsonicSource
import com.cadence.music.data.source.Track
import com.cadence.music.data.tags.albumNormKey
import com.cadence.music.data.tags.primaryArtist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun sourcesFor(mode: LibraryMode): Set<String>? = when (mode) {
    LibraryMode.LOCAL_ONLY -> setOf("local")
    LibraryMode.API_ONLY -> setOf("subsonic", "jellyfin", "emby", "plex", "telegram", "bale")
    LibraryMode.HYBRID -> null // null = all sources (future-proof; never enumerate)
}

/** A server track with a downloaded file belongs to the local set (shows "Downloaded" in UI). */
fun isDownloaded(sourceId: String, path: String?): Boolean =
    sourceId != "local" && path?.startsWith("file:") == true

/** Display predicate: downloaded tracks are visible (and shufflable) in local-only mode. */
fun isIncluded(sourceId: String, path: String?, mode: LibraryMode): Boolean = when (mode) {
    LibraryMode.HYBRID -> true
    LibraryMode.API_ONLY -> sourceId != "local"
    LibraryMode.LOCAL_ONLY -> sourceId == "local" || isDownloaded(sourceId, path)
}

/** Resolves active mode taking one-tap offline mode toggle into account. */
fun effectiveMode(baseMode: LibraryMode, offlineOnly: Boolean): LibraryMode =
    if (offlineOnly) LibraryMode.LOCAL_ONLY else baseMode

/** Strips the "<entryId>:" prefix, recovering the source-level remote key. */
fun remoteKey(serverId: String, entry: ServerEntry): String = serverId.removePrefix("${entry.id}:")

fun isSourceFilterMatched(
    sourceId: String,
    serverId: String?,
    path: String?,
    activeSources: Set<String>,
    offlineServerIds: Set<String>,
): Boolean {
    if (activeSources.isEmpty() && offlineServerIds.isEmpty()) return true
    if (activeSources.isNotEmpty()) {
        if (sourceId == "local") {
            return "local" in activeSources
        }
        val entryId = serverId?.let { entryIdOf(it) } ?: return false
        if (entryId !in activeSources) return false
        if (entryId in offlineServerIds) {
            return !path.isNullOrEmpty()
        }
        return true
    } else {
        if (sourceId == "local") return true
        val entryId = serverId?.let { entryIdOf(it) } ?: return true
        if (entryId in offlineServerIds) {
            return !path.isNullOrEmpty()
        }
        return true
    }
}

sealed interface SyncState {
    data object Idle : SyncState
    data class Running(val doneAlbums: Int, val totalAlbums: Int, val serverUrl: String) : SyncState
    data class Done(val tracksFetched: Int) : SyncState
    data class Failed(val message: String) : SyncState
}

data class LibraryFilterState(
    val mode: LibraryMode,
    val activePrefixes: Set<String>,
    val activeSources: Set<String>,
    val offlineServerIds: Set<String>,
)

/** Thrown when a MediaStore write/delete needs the user's consent (Android 10+). */
class WriteConsentRequired(val intentSender: IntentSender) : Exception()

class LibraryRepository(
    private val db: AppDatabase,
    private val local: LocalSource,
    private val prefs: Prefs,
    private val context: android.content.Context,
) {
    private val deviceId: String by lazy {
        android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID) ?: "cadence"
    }

    private val activeUrls = java.util.concurrent.ConcurrentHashMap<String, String>()

    init {
        // The working URL is network-specific: the LAN address is unreachable
        // on cellular, and the public address often cannot hairpin back inside
        // the LAN. Drop the cached choice on a network change so the next
        // request probes the primary URL again.
        runCatching {
            context.getSystemService(android.net.ConnectivityManager::class.java)
                ?.registerDefaultNetworkCallback(
                    object : android.net.ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: android.net.Network) {
                            activeUrls.clear()
                        }

                        override fun onLost(network: android.net.Network) {
                            activeUrls.clear()
                        }
                    },
                )
        }
    }

    private data class ServersSnapshot(
        val rawJson: String?,
        val entries: List<ServerEntry>,
        val byId: Map<String, ServerEntry>,
    )

    private val appPrefs by lazy {
        context.getSharedPreferences("cadence", android.content.Context.MODE_PRIVATE)
    }

    @Volatile
    private var serversCache: ServersSnapshot? = null

    private fun serversSnapshot(): ServersSnapshot {
        val raw = runCatching { appPrefs.getString("servers_json", null) }.getOrNull()
        val cached = serversCache
        if (cached != null) {
            if (raw != null && cached.rawJson == raw) return cached
            if (raw == null && cached.rawJson == null && runCatching { !appPrefs.contains("server_url") }.getOrDefault(true)) {
                return cached
            }
        }
        val list = prefs.servers
        val postRaw = runCatching { appPrefs.getString("servers_json", null) }.getOrNull()
        val fresh = ServersSnapshot(
            rawJson = postRaw,
            entries = list,
            byId = list.associateBy { it.id },
        )
        serversCache = fresh
        return fresh
    }

    fun activeUrlFor(entry: ServerEntry): String {
        if (entry.secondaryUrl.isNullOrBlank()) return entry.url
        return activeUrls[entry.id] ?: entry.url
    }

    fun markActiveUrl(entryId: String, url: String) {
        // Never adopt a new active URL that silently downgrades an active https
        // connection to cleartext unless the entry opts into allowInsecureHttpFallback.
        val entry = serversSnapshot().byId[entryId]
        val current = entry?.let { activeUrlFor(it) }
        if (!com.cadence.music.data.prefs.canUseFallbackUrl(current, url, entry?.allowInsecureHttpFallback ?: false)) {
            return
        }
        activeUrls[entryId] = url
    }

    fun switchActiveUrl(entryId: String): String? {
        val entry = serversSnapshot().byId[entryId] ?: return null
        val sec = entry.secondaryUrl?.takeIf { it.isNotBlank() } ?: return null
        val current = activeUrls[entry.id] ?: entry.url
        val next = if (current == entry.url) sec else entry.url
        if (!com.cadence.music.data.prefs.canUseFallbackUrl(current, next, entry.allowInsecureHttpFallback)) {
            return null
        }
        activeUrls[entry.id] = next
        return next
    }

    /** Switches the active URL for the server that owns [serverId]. */
    fun switchActiveUrlFor(serverId: String): String? {
        val entry = entryForServerId(serverId) ?: return null
        return switchActiveUrl(entry.id)
    }

    fun effectiveEntry(entry: ServerEntry): ServerEntry =
        effectiveServerEntry(entry, activeUrlFor(entry))

    /** Builds a source for exactly [entry].url. Failover callers pass the URL explicitly. */
    private fun sourceFor(entry: ServerEntry): com.cadence.music.data.source.MusicSource =
        when (entry.type) {
            ServerType.SUBSONIC -> SubsonicSource { ServerConfig(entry.url, entry.user, entry.password ?: "") }
            ServerType.JELLYFIN -> JellyfinSource(entry, deviceId)
            ServerType.EMBY -> EmbySource(entry, deviceId)
            ServerType.PLEX -> PlexSource(entry, deviceId)
            ServerType.TELEGRAM -> com.cadence.music.data.source.telegram.TelegramSource(context, entry)
            ServerType.BALE -> com.cadence.music.data.source.bale.BaleSource(entry)
        }

    private fun activeSourceFor(entry: ServerEntry) = sourceFor(effectiveEntry(entry))

    /** Entry id is the segment before the FIRST ':'; null when absent or unknown. */
    fun entryForServerId(serverId: String): ServerEntry? {
        val id = entryIdOf(serverId) ?: return null
        return serversSnapshot().byId[id]
    }

    /** Fresh authenticated stream URL for any namespaced in-memory Track. */
    suspend fun streamUrlFor(track: Track): String? {
        track.localPath?.let { return it }
        val entry = entryForServerId(track.key) ?: return null
        return streamUrlWithFailover(
            entry = entry,
            activeUrl = activeUrlFor(entry),
            track = track,
            remote = remoteKey(track.key, entry),
            sourceFor = ::sourceFor,
            onAdopted = { altUrl -> markActiveUrl(entry.id, altUrl) },
        )
    }

    suspend fun downloadUrlFor(serverId: String, format: String, bitrate: Int): String? {
        val entry = entryForServerId(serverId) ?: return null
        return downloadUrlWithFailover(
            entry = entry,
            activeUrl = activeUrlFor(entry),
            remote = remoteKey(serverId, entry),
            format = format,
            bitrate = bitrate,
            sourceFor = ::sourceFor,
            onAdopted = { altUrl -> markActiveUrl(entry.id, altUrl) },
        )
    }

    suspend fun coverArtFor(albumKey: String): String? {
        val entry = entryForServerId(albumKey) ?: return null
        val remote = remoteKey(albumKey, entry)
        return activeSourceFor(entry).coverArtUrl(remote)
    }

    suspend fun trackCoverArtFor(trackServerId: String): String? {
        val entry = entryForServerId(trackServerId) ?: return null
        val remote = remoteKey(trackServerId, entry)
        return activeSourceFor(entry).trackCoverArtUrl(remote)
    }

    suspend fun setStarredFor(serverId: String, starred: Boolean) {
        val entry = entryForServerId(serverId) ?: return
        val remote = remoteKey(serverId, entry)
        runCatching { activeSourceFor(entry).setStarred(remote, starred) }
    }

    /**
     * Server-provided lyrics for subsonic-family sources — their own lookup
     * beats a fuzzy LRCLIB match. Null for every other source (local,
     * Plex/Jellyfin/Emby/Telegram have no lyrics endpoints here).
     */
    suspend fun fetchServerLyrics(track: TrackEntity): Pair<String, Boolean>? {
        if (track.sourceId != "subsonic") return null
        val entry = entryForServerId(track.serverId) ?: return null
        val remote = remoteKey(track.serverId, entry)
        return runCatching {
            (activeSourceFor(entry) as? SubsonicSource)?.fetchLyrics(remote, track.artistName, track.title)
        }.getOrNull()
    }

    suspend fun pingEntry(entry: ServerEntry): Boolean =
        pingWithFailover(
            entry = entry,
            sourceFor = ::sourceFor,
            onAdopted = { altUrl -> markActiveUrl(entry.id, altUrl) },
        )

    /**
     * Active-entry filter for SQL builders: empty when nothing is disabled
     * (SQL byte-identical to the unfiltered queries), else active ids + "local"
     * so local rows survive the AND.
     */
    private fun activePrefixesFor(list: List<ServerEntry>): Set<String> =
        if (list.any { !it.active }) list.filter { it.active }.map { it.id }.toSet() + "local"
        else emptySet()

    private fun activePrefixesSnapshot(): Set<String> = activePrefixesFor(serversSnapshot().entries)

    private fun observeActivePrefixes(): Flow<Set<String>> =
        prefs.observeServers().map { activePrefixesFor(it) }

    private fun buildFilterState(
        mode: LibraryMode,
        offlineOnly: Boolean,
        servers: List<ServerEntry>,
        libActiveSources: Set<String>,
        offlineServerIds: Set<String>,
    ): LibraryFilterState {
        val allSources = setOf("local") + servers.map { it.id }
        val activeSources = if (libActiveSources.isEmpty()) {
            if (offlineServerIds.isNotEmpty()) allSources else emptySet()
        } else {
            libActiveSources
        }
        return LibraryFilterState(
            mode = effectiveMode(mode, offlineOnly),
            activePrefixes = activePrefixesFor(servers),
            activeSources = activeSources,
            offlineServerIds = offlineServerIds,
        )
    }

    private fun filterSnapshot(): LibraryFilterState = buildFilterState(
        mode = prefs.mode,
        offlineOnly = prefs.offlineOnly,
        servers = serversSnapshot().entries,
        libActiveSources = prefs.libraryActiveSources,
        offlineServerIds = prefs.serverOfflineOnlyIds,
    )

    private fun observeFilterState(): Flow<LibraryFilterState> =
        combine(
            prefs.observeMode(),
            prefs.observeOfflineOnly(),
            prefs.observeServers(),
            prefs.observeLibraryActiveSources(),
            prefs.observeServerOfflineOnlyIds(),
        ) { mode, offlineOnly, servers, libActiveSources, offlineServerIds ->
            buildFilterState(mode, offlineOnly, servers, libActiveSources, offlineServerIds)
        }

    private fun observeModeAndActive(): Flow<Pair<LibraryMode, Set<String>>> =
        observeFilterState().map { it.mode to it.activePrefixes }

    // Full-list read kept ONLY for one-shot shuffle-all (Home + Library FAB).
    // All scrolling UI must use tracksPaged()/searchPaged().
    fun tracks(): Flow<List<TrackEntity>> =
        combine(db.trackDao().observeAll(), observeFilterState(), ::filterAndMergeTracks)
            .flowOn(Dispatchers.Default)

    // Paged reads for big libraries; pageSize 50 ≈ 3 screens, maxSize 300 bounds memory,
    // no placeholders (counts shift during sync anyway).
    private val trackPagingConfig = PagingConfig(pageSize = 50, maxSize = 300, enablePlaceholders = false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun tracksPaged(sort: SongSort, ascending: Boolean): Flow<PagingData<TrackEntity>> =
        observeFilterState().flatMapLatest { filter ->
            Pager(trackPagingConfig) {
                db.trackDao().tracksPaged(
                    TrackQueries.tracksQuery(
                        sort = sort,
                        ascending = ascending,
                        sources = sourcesFor(filter.mode),
                        includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                        activePrefixes = filter.activePrefixes,
                        activeSources = filter.activeSources,
                        offlineServerIds = filter.offlineServerIds,
                    )
                )
            }.flow
        }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun searchPaged(query: String): Flow<PagingData<TrackEntity>> =
        observeFilterState().flatMapLatest { filter ->
            Pager(trackPagingConfig) {
                db.trackDao().tracksPaged(
                    TrackQueries.searchQuery(
                        raw = query,
                        sources = sourcesFor(filter.mode),
                        includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                        activePrefixes = filter.activePrefixes,
                        activeSources = filter.activeSources,
                        offlineServerIds = filter.offlineServerIds,
                    )
                )
            }.flow
        }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun albums(): Flow<List<AlbumEntity>> =
        observeModeAndActive().flatMapLatest { (mode, active) ->
            val base = when (mode) {
                // A downloaded album stays visible via its tracks' files (albums carry no path).
                LibraryMode.LOCAL_ONLY -> db.albumDao().observeAlbumsOffline()
                LibraryMode.API_ONLY -> db.albumDao().observeAlbumsFor(
                    TrackQueries.albumsForQuery(sourcesFor(LibraryMode.API_ONLY)!!, active)
                )
                LibraryMode.HYBRID -> db.albumDao().observeAll()
            }
            base.map { list ->
                if (active.isEmpty()) list
                else list.filter { isEntryActive(it.sourceId, it.serverId, active) }
            }
        }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun artistTiles(): Flow<List<ArtistTile>> =
        observeFilterState().flatMapLatest { filter ->
            val s = sourcesFor(filter.mode)
            db.trackDao().observeArtistTilesFor(
                TrackQueries.artistTilesQuery(
                    sources = s,
                    includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                    activePrefixes = filter.activePrefixes,
                    activeSources = filter.activeSources,
                    offlineServerIds = filter.offlineServerIds,
                )
            )
        }

    /** Names from [names] that have at least one visible track (i.e. a real page). */
    suspend fun artistsWithPages(names: List<String>): List<String> {
        if (names.isEmpty()) return emptyList()
        val filter = observeFilterState().first()
        return db.trackDao().tracksByQuery(
            TrackQueries.artistPagesQuery(
                names = names,
                sources = sourcesFor(filter.mode),
                includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                activePrefixes = filter.activePrefixes,
                activeSources = filter.activeSources,
                offlineServerIds = filter.offlineServerIds,
            )
        ).map { it.artistName }.distinct()
    }
    /** Mode-aware total used for the Library counter; paging-safe (separate COUNT, not itemCount). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeTrackCount(): Flow<Int> =
        observeFilterState().flatMapLatest { filter ->
            val s = sourcesFor(filter.mode)
            if (s == null && filter.activePrefixes.isEmpty() && filter.activeSources.isEmpty() && filter.offlineServerIds.isEmpty()) {
                db.trackDao().observeCountAll()
            } else {
                db.trackDao().observeCountFor(
                    TrackQueries.countQuery(
                        sources = s,
                        includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                        activePrefixes = filter.activePrefixes,
                        activeSources = filter.activeSources,
                        offlineServerIds = filter.offlineServerIds,
                    )
                )
            }
        }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun albumGroups(): Flow<List<com.cadence.music.data.db.AlbumGroup>> =
        observeFilterState().flatMapLatest { filter ->
            val s = sourcesFor(filter.mode)
            if (s == null && filter.activePrefixes.isEmpty() && filter.activeSources.isEmpty() && filter.offlineServerIds.isEmpty()) {
                db.trackDao().observeAlbumGroups()
            } else {
                db.trackDao().observeAlbumGroupsFor(
                    TrackQueries.albumGroupsQuery(
                        sources = s,
                        includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                        activePrefixes = filter.activePrefixes,
                        activeSources = filter.activeSources,
                        offlineServerIds = filter.offlineServerIds,
                    )
                )
            }
        }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeHomeShelf(
        predicateSql: String?,
        orderBySql: String,
        limit: Int,
    ): Flow<List<TrackEntity>> {
        if (limit <= 0) return flowOf(emptyList())
        val fetchLimit = (limit.toLong() * 3L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return observeFilterState()
            .flatMapLatest { filter ->
                db.trackDao().observeTracksFor(
                    homeTracksQuery(
                        predicateSql = predicateSql,
                        orderBySql = orderBySql,
                        limit = fetchLimit,
                        sources = sourcesFor(filter.mode),
                        includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                        activePrefixes = filter.activePrefixes,
                        activeSources = filter.activeSources,
                        offlineServerIds = filter.offlineServerIds,
                    )
                )
            }
            .map { rows -> mergeTrackList(rows).take(limit) }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
    }

    fun observeRecentlyPlayed(limit: Int = 10): Flow<List<TrackEntity>> =
        observeHomeShelf("lastPlayed IS NOT NULL", "lastPlayed DESC", limit)

    fun observeMostPlayed(limit: Int = 10): Flow<List<TrackEntity>> =
        observeHomeShelf("playCount > 0", "playCount DESC, lastPlayed DESC", limit)

    fun observeRecentlyAdded(limit: Int = 10): Flow<List<TrackEntity>> =
        observeHomeShelf(null, "id DESC", limit)

    fun observeTracksByAlbumNorm(norm: String): Flow<List<TrackEntity>> =
        combine(db.trackDao().observeByAlbumNorm(norm), observeFilterState()) { list, filter ->
            sortAlbumTracks(filterAndMergeTracks(list, filter))
        }.flowOn(Dispatchers.Default).distinctUntilChanged()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeAlbumCoverTracks(): Flow<Map<String, TrackEntity>> =
        observeFilterState()
            .flatMapLatest { filter ->
                db.trackDao().observeTracksFor(
                    albumCoverTracksQuery(
                        sources = sourcesFor(filter.mode),
                        includeDownloaded = filter.mode == LibraryMode.LOCAL_ONLY,
                        activePrefixes = filter.activePrefixes,
                        activeSources = filter.activeSources,
                        offlineServerIds = filter.offlineServerIds,
                    )
                )
            }
            .map { list -> list.associateBy { it.albumNorm } }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()

    suspend fun tracksByArtist(name: String): List<TrackEntity> = withContext(Dispatchers.IO) {
        filterAndMergeTracks(db.trackDao().byArtist(name), filterSnapshot())
    }

    suspend fun tracksByAlbumNorm(norm: String): List<TrackEntity> = withContext(Dispatchers.IO) {
        sortAlbumTracks(filterAndMergeTracks(db.trackDao().byAlbumNorm(norm), filterSnapshot()))
    }

    /** Per-entry sync failures (entryId → message); cleared on success. */
    val lastSyncError = MutableStateFlow<Map<String, String>>(emptyMap())

    private val _syncState = MutableStateFlow<SyncState>(SyncState.Idle)
    val syncState: StateFlow<SyncState> = _syncState
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var syncJob: Job? = null
    /** Starts a sync unless one is running (returns the running job). Survives UI navigation. */
    @Synchronized
    fun launchSync(): Job {
        syncJob?.takeIf { it.isActive }?.let { return it }
        return syncScope.launch { runSync() }.also { syncJob = it }
    }

    /**
     * App-scoped sync: same body as [syncAll] plus per-album progress and one
     * retry pass per entry (inside [syncEntry]). One bad server still doesn't
     * abort the rest; the first entry-level message becomes the terminal Failed.
     */
    private suspend fun runSync() {
        try {
            var tracksFetched = 0
            var failure: String? = null
            // Local part honors mode as today (LOCAL_ONLY/HYBRID sync local files);
            // failure here must not abort server syncs.
            if (prefs.mode != LibraryMode.API_ONLY) {
                try {
                    syncLocal()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    failure = e.message ?: "Local scan failed"
                }
            }
            for (entry in serversSnapshot().entries.filter { it.active }) {
                // One bad server must not abort the rest (same isolation as syncAll).
                try {
                    tracksFetched += syncEntry(entry) { done, total ->
                        _syncState.value = SyncState.Running(done, total, entry.url)
                    }.tracksFetched
                    if (lastSyncError.value.containsKey(entry.id)) {
                        lastSyncError.value = lastSyncError.value - entry.id
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    val msg = e.message ?: "Sync failed"
                    lastSyncError.value = lastSyncError.value + (entry.id to msg)
                    if (failure == null) failure = msg
                }
            }
            pruneUnknownEntries()
            _syncState.value = if (failure != null) SyncState.Failed(failure) else SyncState.Done(tracksFetched)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            _syncState.value = SyncState.Failed(e.message ?: "Sync failed")
        }
    }

    suspend fun syncAll(): SyncOutcome {
        var outcome = SyncOutcome.SUCCESS
        fun recordFailure(e: Throwable) {
            outcome = when {
                isTransientSyncError(e) -> SyncOutcome.TRANSIENT_ERROR
                outcome == SyncOutcome.TRANSIENT_ERROR -> SyncOutcome.TRANSIENT_ERROR
                else -> SyncOutcome.PERMANENT_ERROR
            }
        }
        // Local part honors mode as today (LOCAL_ONLY/HYBRID sync local files);
        // permission/MediaStore failures must not abort server syncs.
        if (prefs.mode != LibraryMode.API_ONLY) {
            try {
                syncLocal()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                recordFailure(e)
            }
        }
        for (entry in prefs.servers.filter { it.active }) {
            // One bad server must not abort the rest (same isolation as per-album handling).
            try {
                syncServerEntry(entry)
                if (lastSyncError.value.containsKey(entry.id)) {
                    lastSyncError.value = lastSyncError.value - entry.id
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                lastSyncError.value = lastSyncError.value + (entry.id to (e.message ?: "Sync failed"))
                recordFailure(e)
            }
        }
        pruneUnknownEntries()
        return outcome
    }

    /**
     * One-shot cache repairs, gated by prefs so each runs exactly once:
     * v2 drops all-null artist_info rows (misses are never cached, so they were stale).
     * v3 drops EVERY cached artist bio/picture row once — the pre-v0.15.2 heuristic
     * resolver cached wrong pages (rockets, proteins, letters); the strict
     * MusicBrainz resolver refills them correctly on demand.
     */
    suspend fun repairArtistInfo(): Int = withContext(Dispatchers.IO) {
        var dropped = db.artistInfoDao().deleteNullRows()
        if (!prefs.artistRepairV3) {
            dropped += db.artistInfoDao().deleteAll()
            prefs.artistRepairV3 = true
        }
        dropped
    }

    /**
     * One-shot: empty subsonic lyric rows predate the server-first lyrics
     * pass — they were written after an LRCLIB-only check, so their "checked,
     * none available" verdict never asked the server. Drop them; the worker
     * re-checks those tracks with the server asked first.
     */
    suspend fun repairServerLyricsCache(): Int = withContext(Dispatchers.IO) {
        if (prefs.lyricsServerRepairV1) return@withContext 0
        val dropped = db.lyricsDao().deleteEmptyForSource("subsonic")
        prefs.lyricsServerRepairV1 = true
        dropped
    }

    /**
     * Drops rows for entries no longer configured (deleted servers).
     * Unprefixed non-local rows (shouldn't exist post-v9) are left alone.
     */
    private suspend fun pruneUnknownEntries() {
        val known = serversSnapshot().entries.map { it.id }.toSet() + "local"
        fun unknown(serverId: String): Boolean {
            val prefix = entryIdOf(serverId) ?: return false
            return prefix != "local" && prefix !in known
        }
        val staleTracks = db.trackDao().observeAll().first().filter { unknown(it.serverId) }
        val staleAlbums = db.albumDao().observeAll().first().filter { unknown(it.serverId) }
        val staleDownloads = db.downloadDao().observeAll().first().filter { unknown(it.trackServerId) }
        if (staleTracks.isEmpty() && staleAlbums.isEmpty() && staleDownloads.isEmpty()) return
        val orphanCovers = db.withTransaction {
            staleTracks.forEach { t ->
                if (t.sourceId != "local" && t.path?.startsWith("file:") == true) {
                    runCatching { java.io.File(java.net.URI(t.path)).delete() }
                }
                db.downloadDao().delete(t.serverId, t.sourceId)
                db.trackDao().delete(t)
            }
            staleAlbums.forEach { db.albumDao().deleteByServerId(it.serverId) }
            staleDownloads.forEach { db.downloadDao().delete(it.trackServerId, it.sourceId) }
            cleanupOrphanedTrackDataInTx()
        }
        deleteOrphanCoverFiles(orphanCovers)
    }

    private suspend fun cleanupOrphanedTrackDataInTx(): List<TrackArtOverrideEntity> {
        db.playlistDao().deleteOrphanRows()
        db.lyricsDao().deleteOrphanRows()
        val orphanCovers = db.overrideDao().orphanTrackArts()
        if (orphanCovers.isNotEmpty()) db.overrideDao().deleteOrphanTrackArtRows()
        return orphanCovers
    }

    private fun deleteOrphanCoverFiles(orphanCovers: List<TrackArtOverrideEntity>) {
        if (orphanCovers.isEmpty()) return
        val coversDir = java.io.File(context.filesDir, "covers")
        val canonicalPrefix = runCatching { coversDir.canonicalPath + java.io.File.separator }.getOrNull()
        orphanCovers.forEach { row ->
            runCatching {
                val file = java.io.File(row.path)
                if (canonicalPrefix == null || file.canonicalPath.startsWith(canonicalPrefix)) {
                    file.delete()
                }
            }
        }
    }

    suspend fun syncLocal() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (!hasAudioPermission(context)) return@withContext
        // Preserve previously-read values (tag parsing is file I/O; only parse once per track/modification).
        val known = db.trackDao().observeAll().first().associateBy { it.serverId }
        val rgSp = context.getSharedPreferences("cadence_rg_scanned", android.content.Context.MODE_PRIVATE)
        val rgEdits = mutableMapOf<String, String?>()

        val scanned = local.scan()
        val tracksByAlbum = scanned.groupBy { t ->
            t.albumMediaId?.takeIf { it > 0 }?.toString()
                ?: "${t.album.trim().lowercase()}::${primaryArtist(t.artist).lowercase()}"
        }

        // Upsert with the existing row id so play stats and playlist
        // references survive; REPLACE with a fresh id would orphan both.
        val entities = tracksByAlbum.values.flatMap { albumTracks ->
            val explicitAlbumArtist = albumTracks.firstNotNullOfOrNull { it.albumArtist?.takeIf { a -> a.isNotBlank() } }
            val resolvedAlbumArtist = if (explicitAlbumArtist != null) {
                primaryArtist(explicitAlbumArtist)
            } else {
                albumTracks.map { primaryArtist(it.artist) }
                    .filter { it.isNotBlank() }
                    .groupingBy { it }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key ?: primaryArtist(albumTracks.firstOrNull()?.artist.orEmpty())
            }

            val albumTitle = albumTracks.firstOrNull { it.album.isNotBlank() }?.album ?: "Unknown"
            val albumNorm = albumNormKey(albumTitle, resolvedAlbumArtist)

            albumTracks.map { t ->
                val mediaId = t.key.removePrefix("local:").toLong()
                val uri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId
                )
                val prev = known[t.key]
                val stamp = replayGainStamp(t.sizeBytes, t.modifiedSec)
                val cachedStamp = rgSp.getString(t.key, null)
                val replayGainDb = if (shouldReadReplayGain(prev, cachedStamp, stamp)) {
                    rgEdits[t.key] = stamp
                    com.cadence.music.data.tags.ReplayGainReader.read(context, uri)
                } else {
                    if (cachedStamp == null) rgEdits[t.key] = stamp
                    prev?.replayGainDb
                }
                val trackArtist = primaryArtist(t.artist)
                TrackEntity(
                    id = prev?.id ?: 0,
                    sourceId = "local",
                    serverId = t.key,
                    title = t.title,
                    artistName = trackArtist.ifBlank { resolvedAlbumArtist },
                    artistRaw = t.artist,
                    albumName = t.album.ifBlank { albumTitle },
                    albumNorm = albumNorm,
                    path = uri.toString(),
                    durationMs = t.durationMs,
                    trackNumber = t.trackNumber,
                    replayGainDb = replayGainDb,
                    albumMediaId = t.albumMediaId,
                    playCount = prev?.playCount ?: 0,
                    lastPlayed = prev?.lastPlayed,
                    genre = t.genre,
                    starred = prev?.starred ?: false,
                    sizeBytes = t.sizeBytes,
                )
            }
        }
        // Remove rows for files that vanished from MediaStore — atomically,
        // so a crash between insert and orphan-cleanup can't leave orphans.
        val scannedKeys = entities.map { it.serverId }.toSet()
        val removed = known.values.filter { it.sourceId == "local" && it.serverId !in scannedKeys }
        removed.forEach { rgEdits[it.serverId] = null }
        val orphanCovers = db.withTransaction {
            db.trackDao().insertAll(entities)
            removed.forEach { db.trackDao().delete(it) }
            if (removed.isNotEmpty()) cleanupOrphanedTrackDataInTx() else emptyList()
        }
        deleteOrphanCoverFiles(orphanCovers)
        if (rgEdits.isNotEmpty()) {
            rgSp.edit {
                rgEdits.forEach { (k, v) -> if (v == null) remove(k) else putString(k, v) }
            }
        }
    }

    /**
     * Incremental: lists albums (cheap, 1 request per 500) and only re-fetches
     * tracks for albums that are new or whose server-side change token changed.
     * Subsonic provides `created`; Emby/Jellyfin/Plex provide none, so their
     * albums re-fetch every sync.
     */
    suspend fun syncServerEntry(entry: ServerEntry): SyncResult = syncEntry(entry, null)

    /**
     * Shared per-entry sync body. Albums whose track fetch throws are collected
     * and re-attempted ONCE at the end, then given up. Cancellation is never
     * swallowed. Progress (when observed) starts at (0, total) after listAlbums
     * and ticks after every album.
     */
    private suspend fun syncEntry(entry: ServerEntry, onProgress: ((done: Int, total: Int) -> Unit)?): SyncResult {
        if (serversSnapshot().entries.none { it.active }) return SyncResult(0, 0)
        val sourceId = when (entry.type) {
            ServerType.SUBSONIC -> "subsonic"
            ServerType.JELLYFIN -> "jellyfin"
            ServerType.EMBY -> "emby"
            ServerType.PLEX -> "plex"
            ServerType.TELEGRAM -> "telegram"
            ServerType.BALE -> "bale"
        }
        val (s, remoteAlbums) = listAlbumsWithFailover(
            entry = entry,
            activeUrl = activeUrlFor(entry),
            sourceFor = ::sourceFor,
            onAdopted = { altUrl -> markActiveUrl(entry.id, altUrl) },
        )
        val known = db.albumDao().bySource(sourceId)
            .filter { it.serverId.startsWith("${entry.id}:") }
            .associateBy { it.serverId }

        var fetchedAlbums = 0
        var fetchedTracks = 0
        val seenTrackServerIds = mutableSetOf<String>()
        val candidateRemovedTracks = mutableListOf<TrackEntity>()
        val albumError = syncAlbumsWithRetry(
            source = s,
            remoteAlbums = remoteAlbums,
            isUnchanged = { album ->
                val existing = known[namespacedKey(entry.id, album.key)]
                albumUnchanged(existing, album.remoteCreated)
            },
            onAlbumTracks = { album, tracks ->
                val existing = known[namespacedKey(entry.id, album.key)]
                val (r, write) = storeAlbum(entry, sourceId, album, tracks, existing)
                fetchedAlbums += r.albumsFetched
                fetchedTracks += r.tracksFetched
                seenTrackServerIds += write.seenServerIds
                candidateRemovedTracks += write.removedTracks
            },
            onProgress = onProgress,
        )
        if (shouldPruneDeletedAlbums(sourceId)) {
            pruneDeletedAlbums(entry, known.keys, remoteAlbums.map { namespacedKey(entry.id, it.key) }.toSet())
            if (albumError == null) {
                val trulyRemoved = candidateRemovedTracks.filter { it.serverId !in seenTrackServerIds }
                if (trulyRemoved.isNotEmpty()) {
                    val orphanCovers = db.withTransaction {
                        trulyRemoved.forEach { t ->
                            if (t.sourceId != "local" && t.path?.startsWith("file:") == true) {
                                runCatching { java.io.File(java.net.URI(t.path)).delete() }
                            }
                            db.downloadDao().delete(t.serverId, t.sourceId)
                            db.trackDao().delete(t)
                        }
                        cleanupOrphanedTrackDataInTx()
                    }
                    deleteOrphanCoverFiles(orphanCovers)
                }
            }
        }
        if (albumError != null) throw albumError
        return SyncResult(fetchedAlbums, fetchedTracks)
    }

    private suspend fun storeAlbum(
        entry: ServerEntry,
        sourceId: String,
        album: Album,
        tracks: List<Track>,
        existing: AlbumEntity?,
    ): Pair<SyncResult, MergedAlbumWrite> {
        val nsAlbumKey = namespacedKey(entry.id, album.key)
        val existingAlbumTracks = db.trackDao().byAlbumKey(nsAlbumKey)
        val nsKeys = tracks.map { namespacedKey(entry.id, it.key) }.distinct()
        val existingByServerId = nsKeys.chunked(500)
            .flatMap { db.trackDao().bySourceAndServerIds(sourceId, it) }
            .associateBy { it.serverId }
        val write = mergeAlbumWrite(
            entryId = entry.id,
            sourceId = sourceId,
            album = album,
            tracks = tracks,
            existingAlbum = existing,
            existingAlbumTracks = existingAlbumTracks,
            existingByServerId = existingByServerId,
        )
        db.withTransaction {
            db.albumDao().upsert(write.album)
            if (write.tracks.isNotEmpty()) db.trackDao().insertAll(write.tracks)
            for ((oldId, newId) in write.relinkedIds) {
                if (db.downloadDao().byTrack(sourceId, newId) == null) {
                    db.downloadDao().renameTrack(oldId, newId, sourceId)
                } else {
                    db.downloadDao().delete(oldId, sourceId)
                }
            }
        }
        return SyncResult(if (write.tracks.isNotEmpty()) 1 else 0, write.tracks.size) to write
    }

    /** Drops albums (and their tracks, files, download rows) deleted server-side. */
    private suspend fun pruneDeletedAlbums(entry: ServerEntry, knownKeys: Set<String>, remoteKeys: Set<String>) {
        val gone = knownKeys - remoteKeys
        if (gone.isEmpty()) return
        val staleTracks = gone.flatMap { db.trackDao().byAlbumKey(it) }
        val orphanCovers = db.withTransaction {
            staleTracks.forEach { t ->
                if (t.sourceId != "local" && t.path?.startsWith("file:") == true) {
                    runCatching { java.io.File(java.net.URI(t.path)).delete() }
                }
                db.downloadDao().delete(t.serverId, t.sourceId)
                db.trackDao().delete(t)
            }
            gone.forEach { db.albumDao().deleteByServerId(it) }
            cleanupOrphanedTrackDataInTx()
        }
        deleteOrphanCoverFiles(orphanCovers)
    }

    // ---- Playlists ----

    fun playlists(): Flow<List<com.cadence.music.data.db.PlaylistWithCount>> =
        db.playlistDao().observeAll()

    // ---- Liked songs ----

    fun observeLikedCount(): Flow<Int> = db.trackDao().observeLikedCount()

    suspend fun likedTracks(): List<TrackEntity> = mergeTrackList(db.trackDao().likedTracks())

    suspend fun playlist(id: Long) = db.playlistDao().byId(id)

    suspend fun playlistTracks(id: Long): List<TrackEntity> = db.playlistDao().tracksFor(id)

    suspend fun playlistTracksWithRows(id: Long): List<com.cadence.music.data.db.PlaylistTrackRow> {
        val rows = db.playlistDao().rowsFor(id)
        val tracks = db.playlistDao().tracksFor(id).associateBy { it.id }
        return rows.mapNotNull { r -> tracks[r.trackId]?.let { com.cadence.music.data.db.PlaylistTrackRow(r, it) } }
    }

    suspend fun createPlaylist(name: String): Long =
        db.playlistDao().insertPlaylist(com.cadence.music.data.db.PlaylistEntity(name = name))

    suspend fun renamePlaylist(id: Long, name: String) =
        db.playlistDao().renamePlaylist(id, name)

    suspend fun setPlaylistCover(id: Long, path: String?) =
        db.playlistDao().setCoverPath(id, path)

    /** First track of the playlist — its album art is the default cover. */
    suspend fun playlistFirstTrack(id: Long) = db.playlistDao().firstTrackFor(id)

    suspend fun deletePlaylist(id: Long) {
        db.playlistDao().deletePlaylistCascade(id)
    }

    suspend fun addToPlaylist(playlistId: Long, trackId: Long) {
        val next = db.playlistDao().maxPosition(playlistId) + 1
        db.playlistDao().insertTrack(
            com.cadence.music.data.db.PlaylistTrackEntity(
                playlistId = playlistId, trackId = trackId, position = next,
            )
        )
    }

    suspend fun removeFromPlaylist(rowId: Long) = db.playlistDao().removeTrack(rowId)

    // ---- Downloads ----

    /** Server tracks in the visible library with no local copy yet. */
    suspend fun tracksForBulkDownload(): List<TrackEntity> {
        if (prefs.mode == LibraryMode.LOCAL_ONLY || serversSnapshot().entries.none { it.active }) return emptyList()
        // activePrefixesSnapshot() over the FULL server list — the helper computes
        // "active + local" only when something is disabled; passing a pre-filtered
        // active list would silently disable the filter and include disabled servers.
        return db.trackDao().tracksByQuery(
            TrackQueries.downloadableTracksQuery(sourcesFor(prefs.mode), activePrefixesSnapshot())
        )
    }

    /** Download rows joined with their track for display; live-updates as states change. */
    fun observeDownloads(): Flow<List<DownloadStatusRow>> =
        kotlinx.coroutines.flow.combine(db.downloadDao().observeAll(), db.trackDao().observeAll()) { dls, tracks ->
            val byKey = tracks.associateBy { "${it.sourceId}:${it.serverId}" }
            dls.map { DownloadStatusRow(it, byKey["${it.sourceId}:${it.trackServerId}"]) }
        }

    /** Pending rows plus the finished siblings of their batches — the scope progress surfaces describe. */
    fun observeActiveScope(): Flow<List<DownloadEntity>> = db.downloadDao().observeActiveScope()

    /**
     * Adds tracks to the persistent queue. A user tap gets priority 1 so it
     * jumps ahead of an album or whole-library batch, but still uses the same
     * single drain loop and Wi-Fi policy.
     */
    fun enqueueDownload(track: TrackEntity) = enqueueDownloadsAsync(listOf(track), priority = 1)

    /** Off-main bulk enqueue that survives dialog disposal (app-lifetime scope). */
    fun enqueueDownloadsAsync(tracks: List<TrackEntity>, priority: Int = 0) {
        if (tracks.isEmpty()) return
        syncScope.launch { enqueueDownloads(tracks, priority) }
    }

    suspend fun enqueueDownloads(tracks: List<TrackEntity>, priority: Int = 0) {
        if (tracks.isEmpty()) return
        val format = prefs.downloadFormat
        val bitrate = prefs.downloadBitrate
        val now = System.currentTimeMillis()
        // One id per call: every row of a single button press shares it, so the
        // progress bar can scope itself to the batch the user just started.
        val batchId = System.currentTimeMillis()
        // Read + decide + write under one transaction: the worker can flip a
        // row to RUNNING between the tap and this write, and the check that
        // used to run outside the transaction lost that race.
        val queued = db.withTransaction {
            val out = mutableListOf<DownloadEntity>()
            val seen = mutableSetOf<String>()
            for (track in tracks) {
                if (track.sourceId == "local" || track.path != null) continue
                if (!seen.add("${track.sourceId}:${track.serverId}")) continue
                val existing = db.downloadDao().byTrack(track.sourceId, track.serverId)
                // A running track is already being written; a done row must not
                // be reset to queued by a re-tap (an inconsistent done row is
                // repairInvalidDownloads' job, not the enqueue's).
                if (existing?.status == DownloadStatus.RUNNING || existing?.status == DownloadStatus.DONE) continue
                val estimate = estimateDownloadBytes(track, format, bitrate)
                val row = DownloadEntity(
                    trackServerId = track.serverId,
                    sourceId = track.sourceId,
                    status = DownloadStatus.QUEUED,
                    bytesDone = if (existing?.status == DownloadStatus.QUEUED) existing.bytesDone else 0,
                    transcode = format,
                    updatedAt = now,
                    errorText = null,
                    totalBytes = if (estimate > 0) estimate else -1,
                    enqueuedAt = existing?.enqueuedAt?.takeIf { it > 0 } ?: now,
                    priority = maxOf(priority, existing?.priority ?: 0),
                    attempts = 0,
                    batchId = batchId,
                    nextAttemptAt = 0L,
                )
                out += row
                db.downloadDao().upsert(row)
            }
            out.size
        }
        if (queued == 0) return
        DownloadScheduler.start(context, prefs)
    }

    fun pauseDownloads() = DownloadScheduler.pause(context, prefs)

    fun resumeDownloads() = DownloadScheduler.resume(context, prefs)

    /**
     * Moves a queued row one slot up (-1) or down (+1) in the drain order —
     * the same `priority DESC, enqueuedAt ASC` the worker's nextQueued uses —
     * by swapping the row's order keys with its neighbor's in one transaction.
     * No-op at the queue edges, or when the row is no longer queued; the
     * re-key/swap math lives in [queuedMoveWrites].
     */
    suspend fun moveQueued(row: DownloadEntity, delta: Int) {
        db.withTransaction {
            // Fresh read inside the transaction: a row the worker just picked
            // is no longer queued and must not be reordered mid-download.
            val queued = db.downloadDao().byStatus(DownloadStatus.QUEUED)
                .sortedWith(compareByDescending<DownloadEntity> { it.priority }.thenBy { it.enqueuedAt })
            val writes = queuedMoveWrites(queued, row.trackServerId, row.sourceId, delta)
                ?: return@withTransaction
            writes.forEach { db.downloadDao().upsert(it) }
        }
    }

    /**
     * App-start recovery: a killed process leaves rows stuck on "running" that
     * no WorkManager job will ever pick up. Put them back in the queue (the
     * partial file is preserved) and restart the drain unless the user paused.
     */
    suspend fun recoverDownloadQueue(): Int = withContext(Dispatchers.IO) {
        val dir = java.io.File(context.filesDir, "downloads")
        var requeued = 0
        for (row in db.downloadDao().byStatus(DownloadStatus.RUNNING)) {
            val track = db.trackDao().byServerId(row.trackServerId)
            if (track == null || track.sourceId != row.sourceId) {
                deletePartialDownloadFiles(dir, row.sourceId, row.trackServerId)
                db.downloadDao().delete(row.trackServerId, row.sourceId)
                continue
            }
            if (com.cadence.music.data.downloads.DownloadWorker.isActive(track.id)) continue
            db.downloadDao().update(
                row.trackServerId,
                row.sourceId,
                DownloadStatus.QUEUED,
                row.bytesDone,
                row.totalBytes,
                null,
                row.attempts,
            )
            requeued++
        }
        if (db.downloadDao().queuedCount() > 0) DownloadScheduler.start(context, prefs)
        requeued
    }

    /** Re-applies the Wi-Fi policy after the user flips the setting. */
    fun applyDownloadNetworkPolicy() = DownloadScheduler.start(context, prefs, replace = true)

    suspend fun retryDownload(download: DownloadEntity, track: TrackEntity?) {
        if (track != null) {
            enqueueDownloads(listOf(track), priority = 1)
        } else {
            db.downloadDao().delete(download.trackServerId, download.sourceId)
        }
    }

    private fun fileFromPath(path: String): java.io.File? =
        if (!path.startsWith("file:")) null
        else runCatching { java.io.File(java.net.URI(path)) }.getOrNull()

    private fun deleteDownloadFiles(dir: java.io.File, sourceId: String, serverId: String) {
        val base = com.cadence.music.data.downloads.downloadBaseName(sourceId, serverId)
        dir.listFiles()?.filter {
            it.name == "$base.part" || it.name.startsWith("$base.")
        }?.forEach {
            runCatching { it.delete() }
        }
    }

    private fun deletePartialDownloadFiles(dir: java.io.File, sourceId: String, serverId: String) {
        val base = com.cadence.music.data.downloads.downloadBaseName(sourceId, serverId)
        dir.listFiles()?.filter {
            it.name == "$base.part" || it.name == "$base.part.meta"
        }?.forEach {
            runCatching { it.delete() }
        }
    }

    suspend fun repairInvalidDownloadsOnce(): Int {
        if (prefs.downloadRepairV1) return 0
        val repaired = repairInvalidDownloads()
        prefs.downloadRepairV1 = true
        return repaired
    }

    suspend fun repairInvalidDownloads(): Int = withContext(Dispatchers.IO) {
        val dir = java.io.File(context.filesDir, "downloads").apply { mkdirs() }
        val canonicalDir = runCatching { dir.canonicalFile }.getOrDefault(dir)
        fun insideDownloads(file: java.io.File): Boolean = runCatching {
            file.canonicalPath.startsWith(canonicalDir.path + java.io.File.separator)
        }.getOrDefault(false)

        var repaired = 0
        val filesByBase = dir.listFiles()?.groupBy { it.name.substringBefore('.') } ?: emptyMap()
        val allTracks = db.trackDao().observeAll().first().associateBy { "${it.sourceId}:${it.serverId}" }
        val done = db.downloadDao().byStatus(DownloadStatus.DONE)
        val running = db.downloadDao().byStatus(DownloadStatus.RUNNING)

        repaired += repairRunningDownloads(
            running = running,
            tracksByKey = allTracks,
            isActive = { com.cadence.music.data.downloads.DownloadWorker.isActive(it) },
            onOrphan = { row ->
                deletePartialDownloadFiles(dir, row.sourceId, row.trackServerId)
                db.downloadDao().delete(row.trackServerId, row.sourceId)
            },
            onRequeue = { row ->
                // An interrupted row keeps its resumable partial; the queue picks it
                // up again instead of forcing the user to find and retry it manually.
                db.downloadDao().upsert(
                    row.copy(
                        status = DownloadStatus.QUEUED,
                        updatedAt = System.currentTimeMillis(),
                        errorText = null,
                    )
                )
            },
        )

        for (row in done) {
            val track = allTracks["${row.sourceId}:${row.trackServerId}"]
            if (track != null && com.cadence.music.data.downloads.DownloadWorker.isActive(track.id)) continue
            val base = com.cadence.music.data.downloads.downloadBaseName(row.sourceId, row.trackServerId)
            val candidates = (filesByBase[base] ?: emptyList()).filter {
                insideDownloads(it) && !it.name.endsWith(".part") && !it.name.endsWith(".tmp") && !it.name.endsWith(".meta")
            }
            val tracked = track?.path?.let { fileFromPath(it) }?.takeIf { insideDownloads(it) }
            val validFile = (listOfNotNull(tracked) + candidates).distinctBy { it.absolutePath }.firstOrNull {
                it.exists() && com.cadence.music.data.downloads.audioFileIssue(it) == null
            }
            val file = validFile ?: tracked?.takeIf { it.exists() } ?: candidates.firstOrNull()
            val issue = if (file == null) "file is missing" else com.cadence.music.data.downloads.audioFileIssue(file)

            if (track == null) {
                if (issue != null && file != null) {
                    runCatching { file.delete() }
                    repaired++
                }
                continue
            }

            if (issue == null && file != null) {
                val toDelete = candidates.filter { it != file && com.cadence.music.data.downloads.audioFileIssue(it) != null } +
                    listOfNotNull(tracked?.takeIf { it != file && it.exists() && !candidates.contains(it) })
                toDelete.forEach { runCatching { it.delete() } }

                val currentFile = track.path?.let { fileFromPath(it) }
                val pathChanged = currentFile?.absolutePath != file.absolutePath
                if (pathChanged) {
                    db.trackDao().setPath(track.id, Uri.fromFile(file).toString())
                    repaired++
                }
                if (pathChanged || row.bytesDone != file.length() || row.errorText != null) {
                    db.downloadDao().upsert(
                        row.copy(
                            status = DownloadStatus.DONE,
                            bytesDone = file.length(),
                            totalBytes = file.length(),
                            updatedAt = System.currentTimeMillis(),
                            errorText = null,
                        )
                    )
                }
            } else {
                val toDelete = candidates.filter { com.cadence.music.data.downloads.audioFileIssue(it) != null } +
                    listOfNotNull(tracked?.takeIf { it.exists() && !candidates.contains(it) })
                toDelete.forEach { runCatching { it.delete() } }

                val currentFile = track.path?.let { fileFromPath(it) }
                if (currentFile == null || insideDownloads(currentFile)) {
                    db.trackDao().setPath(track.id, null)
                }

                if (file != null && com.cadence.music.data.downloads.audioFileError(file)?.code == 70) {
                    track.albumKey?.let { db.albumDao().invalidateToken(it) }
                }

                db.downloadDao().upsert(
                    row.copy(
                        status = DownloadStatus.FAILED,
                        bytesDone = 0L,
                        updatedAt = System.currentTimeMillis(),
                        errorText = issue,
                    )
                )
                repaired++
            }
        }

        val doneKeys = done.map { "${it.sourceId}:${it.trackServerId}" }.toSet()
        for (track in allTracks.values) {
            val key = "${track.sourceId}:${track.serverId}"
            if (key in doneKeys || com.cadence.music.data.downloads.DownloadWorker.isActive(track.id)) continue
            val rawPath = track.path ?: continue
            val file = fileFromPath(rawPath) ?: continue
            if (!insideDownloads(file)) continue
            val issue = if (!file.exists()) "file is missing" else com.cadence.music.data.downloads.audioFileIssue(file) ?: continue
            if (file.exists()) runCatching { file.delete() }
            db.trackDao().setPath(track.id, null)
            repaired++
        }

        val failed = db.downloadDao().byStatus(DownloadStatus.FAILED)
        for (row in failed) {
            if (com.cadence.music.data.downloads.isStaleDownloadError(row.errorText)) {
                val track = allTracks["${row.sourceId}:${row.trackServerId}"]
                track?.albumKey?.let { db.albumDao().invalidateToken(it) }
            }
        }

        if (db.downloadDao().queuedCount() > 0) DownloadScheduler.start(context, prefs)
        repaired
    }

    suspend fun retryFailedDownloads(): Int {
        val tracks = db.trackDao().observeAll().first()
            .filter { it.sourceId != "local" }
            .associateBy { "${it.sourceId}:${it.serverId}" }
        val failed = db.downloadDao().byStatus(DownloadStatus.FAILED)
        val targets = failed.mapNotNull { row ->
            tracks["${row.sourceId}:${row.trackServerId}"]
        }
        if (targets.isNotEmpty()) enqueueDownloads(targets, priority = 0)
        return targets.size
    }

    fun refreshLibraryAndRetryFailedAsync() {
        syncScope.launch {
            runCatching { launchSync().join() }
            val stillStale = runCatching {
                db.downloadDao().byStatus(DownloadStatus.FAILED).any {
                    com.cadence.music.data.downloads.isStaleDownloadError(it.errorText)
                }
            }.getOrDefault(false)
            if (stillStale) {
                runCatching { syncAll() }
            }
            runCatching { retryFailedDownloads() }
        }
    }

    /** Removes the downloaded file and its status row; the track stays streamable. */
    suspend fun deleteDownload(download: DownloadEntity, track: TrackEntity?) {
        // Signal an active writer before touching anything it owns (mirrors
        // cancelDownload): it aborts at its next loop check and cleans up its
        // own partial, instead of writing on against a deleted row.
        if (track != null && com.cadence.music.data.downloads.DownloadWorker.isActive(track.id)) {
            com.cadence.music.data.downloads.DownloadWorker.requestCancel(track.id)
        }
        withContext(Dispatchers.IO) {
            val file = track?.path?.takeIf { it.startsWith("file:") }?.let { fileFromPath(it) }
            file?.let { runCatching { it.delete() } }
            if (track != null && track.sourceId != "local") {
                db.trackDao().setPath(track.id, null)
            }
            deleteDownloadFiles(java.io.File(context.filesDir, "downloads"), download.sourceId, download.trackServerId)
            db.downloadDao().delete(download.trackServerId, download.sourceId)
        }
    }

    /**
     * Track-sheet removal for one track ("Remove download"): an active writer
     * is cancelled first — it owns its in-flight partial (see
     * deleteAlbumDownloads) — then the audio file and resumable partial go,
     * the path clears, and the status row is dropped. Rowless leftovers (a
     * path with no queue row) are cleaned up by the same path: the delete is
     * a no-op and the file lookup is keyed by source/server id, not the row.
     */
    suspend fun removeDownloadForTrack(track: TrackEntity) {
        withContext(Dispatchers.IO) {
            val active = com.cadence.music.data.downloads.DownloadWorker.isActive(track.id)
            if (active) com.cadence.music.data.downloads.DownloadWorker.requestCancel(track.id)
            if (!active) {
                track.path?.takeIf { it.startsWith("file:") }?.let { fileFromPath(it) }
                    ?.let { runCatching { it.delete() } }
                deleteDownloadFiles(java.io.File(context.filesDir, "downloads"), track.sourceId, track.serverId)
                if (track.sourceId != "local") db.trackDao().setPath(track.id, null)
            }
            db.downloadDao().delete(track.serverId, track.sourceId)
        }
    }

    /**
     * Drops a queued/running/failed row. A running worker gets a cancel signal
     * and owns cleanup of its in-flight partial; deleting the file from under
     * an open stream would leave the writer pointing at an unlinked inode.
     */
    suspend fun cancelDownload(download: DownloadEntity, track: TrackEntity?) {
        val active = track != null && com.cadence.music.data.downloads.DownloadWorker.isActive(track.id)
        if (track != null) com.cadence.music.data.downloads.DownloadWorker.requestCancel(track.id)
        withContext(Dispatchers.IO) {
            if (!active) {
                deletePartialDownloadFiles(
                    java.io.File(context.filesDir, "downloads"),
                    download.sourceId,
                    download.trackServerId,
                )
            }
            db.downloadDao().delete(download.trackServerId, download.sourceId)
        }
    }

    /** Deletes every completed download; returns how many tracks were removed. */
    suspend fun clearCompletedDownloads(): Int = withContext(Dispatchers.IO) {
        val done = db.downloadDao().byStatus(DownloadStatus.DONE)
        val tracks = db.trackDao().observeAll().first()
            .associateBy { "${it.sourceId}:${it.serverId}" }
        for (row in done) {
            val track = tracks["${row.sourceId}:${row.trackServerId}"]
            track?.path?.takeIf { it.startsWith("file:") }?.let(::fileFromPath)
                ?.let { runCatching { it.delete() } }
            if (track != null && track.sourceId != "local") db.trackDao().setPath(track.id, null)
            deleteDownloadFiles(java.io.File(context.filesDir, "downloads"), row.sourceId, row.trackServerId)
            db.downloadDao().delete(row.trackServerId, row.sourceId)
        }
        done.size
    }

    /**
     * Removes an album's downloads, including queued/running rows, so a bulk
     * delete never leaves a worker writing a file the user just removed.
     */
    suspend fun deleteAlbumDownloads(albumNorm: String): Int = withContext(Dispatchers.IO) {
        // A blank key would match every untagged track, not one album.
        if (albumNorm.isBlank()) return@withContext 0
        val tracks = db.trackDao().byAlbumNorm(albumNorm)
        val dir = java.io.File(context.filesDir, "downloads")
        var removed = 0
        for (track in tracks) {
            val row = db.downloadDao().byTrack(track.sourceId, track.serverId) ?: continue
            val active = com.cadence.music.data.downloads.DownloadWorker.isActive(track.id)
            if (row.status == DownloadStatus.RUNNING || active) {
                com.cadence.music.data.downloads.DownloadWorker.requestCancel(track.id)
            }
            if (!active) {
                track.path?.takeIf { it.startsWith("file:") }?.let(::fileFromPath)
                    ?.let { runCatching { it.delete() } }
                if (track.sourceId != "local") db.trackDao().setPath(track.id, null)
                deleteDownloadFiles(dir, row.sourceId, row.trackServerId)
            }
            db.downloadDao().delete(row.trackServerId, row.sourceId)
            removed++
        }
        removed
    }

    /** Edits a local file's tags via MediaStore, then mirrors them into the DB row. */
    suspend fun updateTrackMetadata(trackId: Long, title: String, artist: String, album: String, genre: String = ""): Boolean =
        withContext(Dispatchers.IO) {
            val t = title.trim()
            val aRaw = artist.trim()
            val al = album.trim()
            if (t.isBlank() || aRaw.isBlank()) return@withContext false
            val row = db.trackDao().byId(trackId) ?: return@withContext false
            val uri = row.path?.let { Uri.parse(it) } ?: return@withContext false
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.TITLE, t)
                put(MediaStore.Audio.Media.ARTIST, aRaw)
                put(MediaStore.Audio.Media.ALBUM, al)
                // Blank = leave the file's genre untouched (no genre column in the DB).
                // The GENRE column only exists from R (API 30); putting it pre-R makes the whole
                // update throw IllegalArgumentException, so on older APIs a non-blank
                // genre simply isn't written (title/artist/album still save).
                if (genre.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    put(MediaStore.Audio.Media.GENRE, genre.trim())
                }
            }
            try {
                if (context.contentResolver.update(uri, values, null, null) <= 0) return@withContext false
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // RecoverableSecurityException exists only on Q+; pre-Q this never fires.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                    throw WriteConsentRequired(e.userAction.actionIntent.intentSender)
                }
                return@withContext false
            }
            val a = primaryArtist(aRaw)
            db.trackDao().updateMetadata(row.id, t, a, aRaw, al, albumNormKey(al, aRaw))
            true
        }

    /** Genre tag of a local file (file-only; no DB column). Blank when unset or pre-R. */
    suspend fun readFileGenre(uri: Uri): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext ""
        runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.GENRE), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty() else ""
            }.orEmpty()
        }.getOrDefault("")
    }

    /** Renames every local track in the album (single consent for the whole batch). */
    suspend fun renameAlbumTracks(norm: String, newTitle: String): Boolean =
        withContext(Dispatchers.IO) {
            val t = newTitle.trim()
            if (t.isBlank()) return@withContext false
            val rows = db.trackDao().byAlbumNorm(norm).filter { it.sourceId == "local" }
            if (rows.isEmpty()) return@withContext false
            renameBatch(
                rows,
                valuesFor = { ContentValues().apply { put(MediaStore.Audio.Media.ALBUM, t) } },
                // Artist unchanged: carry the row's existing raw tag through the UPDATE.
                mirror = { row -> db.trackDao().updateMetadata(row.id, row.title, row.artistName, row.artistRaw, t, albumNormKey(t, row.artistName)) },
            )
        }

    /** Renames every local track of the artist (single consent for the whole batch). */
    suspend fun renameArtistTracks(oldName: String, newName: String): Boolean =
        withContext(Dispatchers.IO) {
            val raw = newName.trim()
            if (raw.isBlank()) return@withContext false
            val rows = db.trackDao().byArtist(oldName).filter { it.sourceId == "local" }
            if (rows.isEmpty()) return@withContext false
            val primary = primaryArtist(raw)
            if (primary.isBlank()) return@withContext false
            renameBatch(
                rows,
                valuesFor = { ContentValues().apply { put(MediaStore.Audio.Media.ARTIST, raw) } },
                mirror = { row -> db.trackDao().updateMetadata(row.id, row.title, primary, raw, row.albumName, albumNormKey(row.albumName, raw)) },
            )
        }

    /**
     * MediaStore writes first (collecting consent denials), DB mirrors after: a consent
     * throw leaves the DB untouched so the UI retry re-runs the whole batch idempotently.
     */
    private suspend fun renameBatch(
        rows: List<TrackEntity>,
        valuesFor: (TrackEntity) -> ContentValues,
        mirror: suspend (TrackEntity) -> Unit,
    ): Boolean {
        val denied = mutableListOf<TrackEntity>()
        val written = mutableListOf<TrackEntity>()
        for (row in rows) {
            val uri = row.path?.let { Uri.parse(it) } ?: return false
            try {
                if (context.contentResolver.update(uri, valuesFor(row), null, null) <= 0) return false
                written.add(row)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                    denied.add(row)
                } else {
                    return false
                }
            }
        }
        if (denied.isNotEmpty()) {
            // MediaStore.createWriteRequest exists only from R; on Q a bare call throws
            // NoSuchMethodError (an Error that escapes catch(Exception)), so the batch
            // consent request is gated on R. runCatching doubles as belt-and-braces:
            // any failure of the batch API falls through to the per-file path below.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val batch = runCatching {
                    MediaStore.createWriteRequest(
                        context.contentResolver,
                        denied.mapNotNull { it.path?.let { p -> Uri.parse(p) } },
                    ).intentSender
                }.getOrNull()
                if (batch != null) throw WriteConsentRequired(batch)
            }
            // API 29 (or failed batch call): replay the denied rows one at a time so each
            // file's RecoverableSecurityException surfaces its own consent intent; the UI
            // retry re-runs the batch idempotently until all files are consented.
            for (row in denied) {
                val uri = row.path?.let { Uri.parse(it) } ?: return false
                try {
                    if (context.contentResolver.update(uri, valuesFor(row), null, null) <= 0) return false
                    written.add(row)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                        throw WriteConsentRequired(e.userAction.actionIntent.intentSender)
                    }
                    return false
                }
            }
        }
        written.forEach { mirror(it) }
        return true
    }

    /** Deletes a local file via MediaStore, then drops its row + orphan playlist rows. */
    suspend fun deleteLocalFile(track: TrackEntity): Boolean = withContext(Dispatchers.IO) {
        val uri = track.path?.let { Uri.parse(it) } ?: return@withContext false
        try {
            if (context.contentResolver.delete(uri, null, null) <= 0) return@withContext false
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // RecoverableSecurityException exists only on Q+; pre-Q this never fires.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                throw WriteConsentRequired(e.userAction.actionIntent.intentSender)
            }
            return@withContext false
        }
        val orphanCovers = db.withTransaction {
            db.trackDao().delete(track)
            cleanupOrphanedTrackDataInTx()
        }
        deleteOrphanCoverFiles(orphanCovers)
        true
    }

    /** User-typed lyrics win over fetched ones; raw text (no timestamps) shows as-is. */
    suspend fun saveUserLyrics(trackId: Long, text: String) =
        withContext(Dispatchers.IO) {
            db.lyricsDao().upsert(LyricsEntity(trackId, syncedLrc = text))
        }

    /**
     * Cover override for a track: track row first, then album norm. Absolute file
     * path, or null when unset (or the file is gone). Survives resync — row ids
     * are preserved by serverId matching.
     */
    suspend fun artOverrideFor(track: TrackEntity): String? = withContext(Dispatchers.IO) {
        val dao = db.overrideDao()
        val path = dao.trackArt(track.id)?.path
            ?: track.albumNorm.takeIf { it.isNotBlank() }?.let { dao.albumArt(it)?.path }
            ?: return@withContext null
        if (java.io.File(path).exists()) path else null
    }

    /** Copies a picked image into filesDir/covers; null when the stream can't be read. */
    private suspend fun copyCoverTo(src: Uri, fileName: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dst = java.io.File(java.io.File(context.filesDir, "covers").apply { mkdirs() }, fileName)
            context.contentResolver.openInputStream(src)?.use { ins ->
                dst.outputStream().use { ins.copyTo(it) }
            } ?: return@runCatching null
            dst.absolutePath
        }.getOrNull()
    }

    suspend fun setTrackCover(trackId: Long, src: Uri): Boolean {
        val path = copyCoverTo(src, "track-$trackId.jpg") ?: return false
        withContext(Dispatchers.IO) {
            db.overrideDao().upsertTrackArt(TrackArtOverrideEntity(trackId, path))
        }
        return true
    }

    suspend fun setAlbumCover(norm: String, src: Uri): Boolean {
        val hash = (norm.hashCode().toLong() and 0xffffffffL).toString(16)
        val path = copyCoverTo(src, "album-$hash.jpg") ?: return false
        withContext(Dispatchers.IO) {
            db.overrideDao().upsertAlbumArt(AlbumArtOverrideEntity(norm, path))
        }
        return true
    }

    /** User bio text; keeps any custom picture. Blank clears back to the fetched bio. */
    suspend fun setArtistBio(name: String, bio: String?) {
        withContext(Dispatchers.IO) {
            val dao = db.overrideDao()
            val prev = dao.artist(name)
            val b = bio?.trim()?.ifBlank { null }
            // Never store an all-null row — that's a miss, not an override.
            if (b == null && prev?.imagePath == null) return@withContext
            dao.upsertArtist(ArtistOverrideEntity(name, b, prev?.imagePath))
        }
    }

    suspend fun setArtistPicture(name: String, src: Uri): Boolean {
        val hash = (name.hashCode().toLong() and 0xffffffffL).toString(16)
        val path = copyCoverTo(src, "artist-$hash.jpg") ?: return false
        withContext(Dispatchers.IO) {
            val prev = db.overrideDao().artist(name)
            db.overrideDao().upsertArtist(ArtistOverrideEntity(name, prev?.bio, path))
        }
        return true
    }

    /**
     * Artist header info: override first, falling through per-field to the cached
     * fetched row when the override field is null.
     */
    suspend fun artistDisplayInfo(name: String): ArtistInfo? =
        withContext(Dispatchers.IO) {
            val cached = db.artistInfoDao().byName(name)
            val o = db.overrideDao().artist(name)
            val bio = o?.bio ?: cached?.bio
            val img = o?.imagePath?.let { "file://$it" } ?: cached?.imageUrl
            if (bio == null && img == null) null
            else ArtistInfo(bio, img, cached?.pageUrl)
        }

    /** Flips star locally, then syncs the server (fire-and-forget on failure). */
    suspend fun toggleStar(track: TrackEntity) {
        val starred = !track.starred
        db.trackDao().setStarred(track.id, starred)
        val all = db.trackDao().observeAll().first()
        val dups = all.filter { isSameTrack(track, it) }
        for (dup in dups) {
            if (dup.id != track.id) {
                db.trackDao().setStarred(dup.id, starred)
            }
            if (dup.sourceId != "local") {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    setStarredFor(dup.serverId, starred)
                }
            }
        }
    }
}

data class DownloadStatusRow(val download: DownloadEntity, val track: TrackEntity?)

data class SyncResult(val albumsFetched: Int, val tracksFetched: Int)

/** Skippable only when seen before AND the server proves it unchanged. A null
 *  token (Emby/Jellyfin/Plex give none) must never compare equal, or their
 *  albums would be skipped forever.
 *  ponytail: re-fetches every album per sync on those servers; add real tokens
 *  (Plex updatedAt, Jellyfin DateCreated) once verified against a live server
 *  that they bump when tracks inside the album change. */
internal fun albumUnchanged(existing: AlbumEntity?, remoteToken: String?): Boolean =
    existing != null && remoteToken != null && existing.remoteCreated == remoteToken

/**
 * Who owns the like ("starred") flag after a sync. Server-backed sources
 * (Subsonic/Jellyfin/Emby) defer to the server value — an un-star made on the
 * server's own UI must clear locally. Local, Telegram and Plex tracks have no
 * like-capable server truth, so the local flag always survives.
 */
internal fun mergedStarred(sourceId: String, serverStarred: Boolean, prevStarred: Boolean): Boolean =
    if (sourceId == "local" || sourceId == "telegram" || sourceId == "plex" || sourceId == "bale") prevStarred
    else serverStarred

enum class SyncOutcome { SUCCESS, TRANSIENT_ERROR, PERMANENT_ERROR }

internal fun replayGainStamp(sizeBytes: Long, modifiedSec: Long): String = "$sizeBytes:$modifiedSec"

internal fun shouldReadReplayGain(
    prev: TrackEntity?,
    cachedStamp: String?,
    currentStamp: String,
): Boolean {
    if (prev == null) return true
    if (prev.replayGainDb != null) return cachedStamp != null && cachedStamp != currentStamp
    return cachedStamp != currentStamp
}

internal fun hasAudioPermission(context: android.content.Context): Boolean {
    val perm = if (Build.VERSION.SDK_INT >= 33) {
        android.Manifest.permission.READ_MEDIA_AUDIO
    } else {
        android.Manifest.permission.READ_EXTERNAL_STORAGE
    }
    return context.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED
}

internal fun isTransientSyncError(t: Throwable): Boolean = when (t) {
    is CancellationException -> false
    is com.cadence.music.data.source.HttpStatusException -> t.code !in 400..404 && t.code != 410
    is java.io.IOException -> true
    else -> t.message?.contains("not ready", ignoreCase = true) == true
}

internal fun shouldPruneDeletedAlbums(sourceId: String): Boolean = sourceId != "bale"

internal fun filterAndMergeTracks(
    list: List<TrackEntity>,
    filter: LibraryFilterState,
): List<TrackEntity> {
    val filtered = list.filter {
        isIncluded(it.sourceId, it.path, filter.mode) &&
            (filter.activePrefixes.isEmpty() || isEntryActive(it.sourceId, it.serverId, filter.activePrefixes)) &&
            isSourceFilterMatched(it.sourceId, it.serverId, it.path, filter.activeSources, filter.offlineServerIds)
    }
    return mergeTrackList(filtered)
}

internal fun sortAlbumTracks(list: List<TrackEntity>): List<TrackEntity> =
    list.sortedWith(
        compareBy<TrackEntity> { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE }
            .thenBy { it.title.lowercase() }
    )

private fun buildTrackWhereParts(
    sources: Set<String>?,
    includeDownloaded: Boolean,
    activePrefixes: Set<String>,
    activeSources: Set<String>,
    offlineServerIds: Set<String>,
): Pair<List<String>, MutableList<Any>> {
    val clauses = mutableListOf<String>()
    val args = mutableListOf<Any>()
    if (sources != null) {
        val sorted = sources.sorted()
        val placeholders = sorted.joinToString(", ") { "?" }
        val downloaded = if (includeDownloaded) " OR (sourceId != 'local' AND path LIKE 'file:%')" else ""
        clauses += "(sourceId IN ($placeholders)$downloaded)"
        args.addAll(sorted)
    }
    if (activePrefixes.isNotEmpty()) {
        val sorted = activePrefixes.sorted()
        clauses += "(" + sorted.joinToString(" OR ") { "serverId LIKE ?" } + ")"
        sorted.forEach { args += "$it:%" }
    }
    val (sourceSql, sourceArgs) = TrackQueries.activeSourceFilter(activeSources, offlineServerIds)
    if (sourceSql.isNotEmpty()) {
        clauses += sourceSql.removePrefix(" AND ")
        args.addAll(sourceArgs)
    }
    return clauses to args
}

internal fun homeTracksQuery(
    predicateSql: String?,
    orderBySql: String,
    limit: Int,
    sources: Set<String>? = null,
    includeDownloaded: Boolean = false,
    activePrefixes: Set<String> = emptySet(),
    activeSources: Set<String> = emptySet(),
    offlineServerIds: Set<String> = emptySet(),
): androidx.sqlite.db.SupportSQLiteQuery {
    val (filterClauses, args) = buildTrackWhereParts(
        sources, includeDownloaded, activePrefixes, activeSources, offlineServerIds,
    )
    val clauses = buildList {
        if (!predicateSql.isNullOrBlank()) add("($predicateSql)")
        addAll(filterClauses)
    }
    val where = if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")
    args += limit
    return androidx.sqlite.db.SimpleSQLiteQuery(
        "SELECT * FROM tracks$where ORDER BY $orderBySql LIMIT ?",
        args.toTypedArray(),
    )
}

internal fun albumCoverTracksQuery(
    sources: Set<String>? = null,
    includeDownloaded: Boolean = false,
    activePrefixes: Set<String> = emptySet(),
    activeSources: Set<String> = emptySet(),
    offlineServerIds: Set<String> = emptySet(),
): androidx.sqlite.db.SupportSQLiteQuery {
    val (filterClauses, args) = buildTrackWhereParts(
        sources, includeDownloaded, activePrefixes, activeSources, offlineServerIds,
    )
    val clauses = listOf("albumName != ''", "albumNorm != ''") + filterClauses
    val where = " WHERE " + clauses.joinToString(" AND ")
    val sql = "SELECT * FROM tracks WHERE id IN (" +
        "SELECT id FROM (SELECT id, MIN(${TrackQueries.PRIORITY_SQL}) FROM tracks$where GROUP BY albumNorm)" +
        ")"
    return androidx.sqlite.db.SimpleSQLiteQuery(sql, args.toTypedArray())
}

internal suspend fun repairRunningDownloads(
    running: List<DownloadEntity>,
    tracksByKey: Map<String, TrackEntity>,
    isActive: (Long) -> Boolean,
    onOrphan: suspend (DownloadEntity) -> Unit,
    onRequeue: suspend (DownloadEntity) -> Unit,
): Int {
    var repaired = 0
    for (row in running) {
        val track = tracksByKey["${row.sourceId}:${row.trackServerId}"]
        if (track == null) {
            onOrphan(row)
            repaired++
            continue
        }
        if (isActive(track.id)) continue
        onRequeue(row)
        repaired++
    }
    return repaired
}

private fun effectiveServerEntry(entry: ServerEntry, activeUrl: String): ServerEntry =
    if (entry.secondaryUrl.isNullOrBlank() || activeUrl == entry.url) entry else entry.copy(url = activeUrl)

private fun allowedFallbackUrl(entry: ServerEntry, currentUrl: String): String? {
    val sec = entry.secondaryUrl?.takeIf { it.isNotBlank() } ?: return null
    val altUrl = if (currentUrl == entry.url) sec else entry.url
    return altUrl.takeIf {
        com.cadence.music.data.prefs.canUseFallbackUrl(currentUrl, it, entry.allowInsecureHttpFallback)
    }
}

private inline fun <T> runNonCancelCatching(fallback: T, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    fallback
}

internal suspend fun listAlbumsWithFailover(
    entry: ServerEntry,
    activeUrl: String,
    sourceFor: (ServerEntry) -> com.cadence.music.data.source.MusicSource,
    onAdopted: (String) -> Unit,
): Pair<com.cadence.music.data.source.MusicSource, List<Album>> {
    val eff = effectiveServerEntry(entry, activeUrl)
    val s = sourceFor(eff)
    return try {
        s to s.listAlbums()
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        val altUrl = allowedFallbackUrl(entry, eff.url) ?: throw e
        val altSource = sourceFor(entry.copy(url = altUrl))
        val altAlbums = altSource.listAlbums()
        onAdopted(altUrl)
        altSource to altAlbums
    }
}

internal suspend fun streamUrlWithFailover(
    entry: ServerEntry,
    activeUrl: String,
    track: Track,
    remote: String,
    sourceFor: (ServerEntry) -> com.cadence.music.data.source.MusicSource,
    onAdopted: (String) -> Unit,
): String? {
    val eff = effectiveServerEntry(entry, activeUrl)
    val remoteTrack = track.copy(key = remote)
    val url = runNonCancelCatching(null) { sourceFor(eff).streamUrl(remoteTrack) }
    if (url != null) return url

    val altUrl = allowedFallbackUrl(entry, eff.url) ?: return null
    val altUrlResult = runNonCancelCatching(null) { sourceFor(entry.copy(url = altUrl)).streamUrl(remoteTrack) }
    if (altUrlResult != null) onAdopted(altUrl)
    return altUrlResult
}

internal suspend fun downloadUrlWithFailover(
    entry: ServerEntry,
    activeUrl: String,
    remote: String,
    format: String,
    bitrate: Int,
    sourceFor: (ServerEntry) -> com.cadence.music.data.source.MusicSource,
    onAdopted: (String) -> Unit,
): String? {
    val eff = effectiveServerEntry(entry, activeUrl)
    return try {
        sourceFor(eff).downloadUrl(remote, format, bitrate)
    } catch (e: CancellationException) {
        throw e
    } catch (e: java.io.IOException) {
        val altUrl = allowedFallbackUrl(entry, eff.url) ?: throw e
        val url = sourceFor(entry.copy(url = altUrl)).downloadUrl(remote, format, bitrate)
        onAdopted(altUrl)
        url
    }
}

internal suspend fun pingWithFailover(
    entry: ServerEntry,
    sourceFor: (ServerEntry) -> com.cadence.music.data.source.MusicSource,
    onAdopted: (String) -> Unit,
): Boolean {
    if (runNonCancelCatching(false) { sourceFor(entry.copy(url = entry.url)).ping() }) {
        onAdopted(entry.url)
        return true
    }
    val altUrl = allowedFallbackUrl(entry, entry.url) ?: return false
    if (runNonCancelCatching(false) { sourceFor(entry.copy(url = altUrl)).ping() }) {
        onAdopted(altUrl)
        return true
    }
    return false
}

internal suspend fun syncAlbumsWithRetry(
    source: com.cadence.music.data.source.MusicSource,
    remoteAlbums: List<Album>,
    isUnchanged: suspend (Album) -> Boolean,
    onAlbumTracks: suspend (Album, List<Track>) -> Unit,
    onProgress: ((done: Int, total: Int) -> Unit)? = null,
): Throwable? {
    var done = 0
    onProgress?.invoke(0, remoteAlbums.size)
    val failedKeys = mutableListOf<Album>()
    for (album in remoteAlbums) {
        if (isUnchanged(album)) {
            done++
            onProgress?.invoke(done, remoteAlbums.size)
            continue
        }
        val tracks = try {
            source.albumTracksByKey(album.key)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            failedKeys.add(album)
            done++
            onProgress?.invoke(done, remoteAlbums.size)
            continue
        }
        onAlbumTracks(album, tracks)
        done++
        onProgress?.invoke(done, remoteAlbums.size)
    }
    var lastError: Throwable? = null
    for (album in failedKeys) {
        val tracks = try {
            source.albumTracksByKey(album.key)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            lastError = e
            continue
        }
        onAlbumTracks(album, tracks)
    }
    return lastError
}

internal data class MergedAlbumWrite(
    val album: AlbumEntity,
    val tracks: List<TrackEntity>,
    val relinkedIds: List<Pair<String, String>>,
    val removedTracks: List<TrackEntity>,
    val seenServerIds: Set<String>,
)

internal fun mergeAlbumWrite(
    entryId: String,
    sourceId: String,
    album: Album,
    tracks: List<Track>,
    existingAlbum: AlbumEntity?,
    existingAlbumTracks: List<TrackEntity>,
    existingByServerId: Map<String, TrackEntity>,
): MergedAlbumWrite {
    val nsAlbumKey = namespacedKey(entryId, album.key)
    val dedupedTracks = tracks.distinctBy { it.key }
    val resolvedAlbumArtist = primaryArtist(
        album.artist.ifBlank {
            dedupedTracks.map { primaryArtist(it.artist) }
                .filter { it.isNotBlank() }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key ?: dedupedTracks.firstOrNull()?.artist.orEmpty()
        }
    )
    val albumTitle = album.title.ifBlank { dedupedTracks.firstOrNull()?.album.orEmpty() }
    val albumNorm = albumNormKey(albumTitle, resolvedAlbumArtist)

    val byAlbumServerId = existingAlbumTracks.associateBy { it.serverId }
    val remoteKeys = dedupedTracks.map { namespacedKey(entryId, it.key) }.toSet()
    val unmatchedInAlbum = existingAlbumTracks.filter {
        it.serverId !in remoteKeys && !existingByServerId.containsKey(it.serverId)
    }
    val unmatchedByFp = mutableMapOf<String, ArrayDeque<TrackEntity>>()
    for (old in unmatchedInAlbum) {
        val fp = trackFingerprint(old.title, old.artistName, old.durationMs)
        unmatchedByFp.getOrPut(fp) { ArrayDeque() }.addLast(old)
    }
    val claimedIds = mutableSetOf<Long>()
    val relinkedIds = mutableListOf<Pair<String, String>>()

    val entities = dedupedTracks.map { t ->
        val nsKey = namespacedKey(entryId, t.key)
        val trackArtist = primaryArtist(t.artist)
        val effectiveArtist = trackArtist.ifBlank { resolvedAlbumArtist }
        val exact = existingByServerId[nsKey] ?: byAlbumServerId[nsKey]
        val prev = exact ?: run {
            val fp = trackFingerprint(t.title, effectiveArtist, t.durationMs)
            unmatchedByFp[fp]?.removeFirstOrNull()?.also { old ->
                claimedIds += old.id
                if (old.serverId != nsKey) relinkedIds += old.serverId to nsKey
            }
        }
        TrackEntity(
            id = prev?.id ?: 0,
            sourceId = sourceId,
            serverId = nsKey,
            title = t.title,
            artistName = effectiveArtist,
            artistRaw = t.artist,
            albumName = t.album.ifBlank { albumTitle },
            albumNorm = albumNorm,
            albumKey = t.albumKey?.let { namespacedKey(entryId, it) } ?: nsAlbumKey,
            // Preserve the downloaded file: REPLACE would otherwise wipe it on re-sync.
            path = prev?.path,
            durationMs = t.durationMs,
            trackNumber = t.trackNumber,
            genre = t.genre,
            replayGainDb = prev?.replayGainDb,
            albumMediaId = prev?.albumMediaId,
            playCount = prev?.playCount ?: 0,
            lastPlayed = prev?.lastPlayed,
            // Server sources own the like flag (un-star on Navidrome's web UI
            // must clear here); local/telegram/plex/bale tracks keep the local flag
            // because their worlds have no server truth to defer to.
            starred = mergedStarred(sourceId, t.starred, prev?.starred ?: false),
            sizeBytes = t.sizeBytes,
        )
    }
    val albumEntity = AlbumEntity(
        id = existingAlbum?.id ?: 0,
        sourceId = sourceId,
        serverId = nsAlbumKey,
        title = albumTitle.ifBlank { "Unknown" },
        artistName = resolvedAlbumArtist.ifBlank { album.artist },
        year = album.year,
        remoteCreated = album.remoteCreated,
    )
    // Bale getUpdates rolls forward over a 100-update window, so tracks absent
    // from the latest window must stay in the album (append/merge).
    val removedTracks = if (sourceId == "bale") emptyList()
    else unmatchedInAlbum.filter { it.id !in claimedIds }
    return MergedAlbumWrite(
        album = albumEntity,
        tracks = entities,
        relinkedIds = relinkedIds,
        removedTracks = removedTracks,
        seenServerIds = remoteKeys,
    )
}
