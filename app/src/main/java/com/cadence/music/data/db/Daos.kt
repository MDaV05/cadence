package com.cadence.music.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import com.cadence.music.data.stats.ArtistPlays
import com.cadence.music.data.stats.GenrePlays
import com.cadence.music.data.stats.PlayRow
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title")
    fun observeAll(): Flow<List<TrackEntity>>

    @RawQuery(observedEntities = [TrackEntity::class])
    fun tracksPaged(query: SupportSQLiteQuery): PagingSource<Int, TrackEntity>

    @RawQuery(observedEntities = [TrackEntity::class])
    suspend fun tracksByQuery(query: SupportSQLiteQuery): List<TrackEntity>

    @RawQuery(observedEntities = [TrackEntity::class])
    fun observeTracksFor(query: SupportSQLiteQuery): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun byId(id: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE serverId = :serverId LIMIT 1")
    suspend fun byServerId(serverId: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE albumKey = :albumKey")
    suspend fun byAlbumKey(albumKey: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE sourceId = :sourceId AND serverId IN (:serverIds)")
    suspend fun bySourceAndServerIds(sourceId: String, serverIds: List<String>): List<TrackEntity>

    @Query("SELECT COUNT(DISTINCT CASE WHEN albumNorm != '' THEN albumNorm || '::' || LOWER(TRIM(title)) ELSE '::' || LOWER(TRIM(artistName)) || '::' || LOWER(TRIM(title)) END) FROM tracks")
    suspend fun count(): Int

    @Query("SELECT COUNT(DISTINCT artistName) FROM tracks WHERE artistName != ''")
    suspend fun artistCount(): Int

    @Query("SELECT COUNT(DISTINCT CASE WHEN albumNorm != '' THEN albumNorm || '::' || LOWER(TRIM(title)) ELSE '::' || LOWER(TRIM(artistName)) || '::' || LOWER(TRIM(title)) END) FROM tracks")
    fun observeCountAll(): Flow<Int>

    @RawQuery(observedEntities = [TrackEntity::class])
    fun observeCountFor(query: SupportSQLiteQuery): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(tracks: List<TrackEntity>)

    @Delete
    suspend fun delete(track: TrackEntity)

    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayed = :now WHERE id = :id")
    suspend fun recordPlay(id: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE tracks SET starred = :starred WHERE id = :id")
    suspend fun setStarred(id: Long, starred: Boolean)

    @Query("UPDATE tracks SET path = :path WHERE id = :id")
    suspend fun setPath(id: Long, path: String?)

    @Query("UPDATE tracks SET title = :t, artistName = :a, artistRaw = :raw, albumName = :al, albumNorm = :n WHERE id = :id")
    suspend fun updateMetadata(id: Long, t: String, a: String, raw: String?, al: String, n: String)

    /**
     * One artist-tile row per distinct artist name, image preferring the user's
     * override (artist_override) over the cached Wikipedia picture — so a set
     * picture shows everywhere without waiting for a refresh.
     */
    @RawQuery(observedEntities = [TrackEntity::class, ArtistInfoEntity::class, ArtistOverrideEntity::class])
    fun observeArtistTilesFor(query: SupportSQLiteQuery): Flow<List<ArtistTile>>

    @Query("SELECT * FROM tracks WHERE artistName = :name ORDER BY albumName, trackNumber")
    suspend fun byArtist(name: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE albumNorm = :norm ORDER BY trackNumber")
    suspend fun byAlbumNorm(norm: String): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE albumNorm = :norm ORDER BY trackNumber")
    fun observeByAlbumNorm(norm: String): Flow<List<TrackEntity>>

    @Query(
        "SELECT MIN(albumName) AS name, MIN(artistName) AS artistName, albumNorm AS norm, COUNT(DISTINCT LOWER(TRIM(title))) AS trackCount " +
        "FROM tracks WHERE albumName != '' GROUP BY albumNorm ORDER BY name COLLATE NOCASE"
    )
    fun observeAlbumGroups(): Flow<List<AlbumGroup>>

    @RawQuery(observedEntities = [TrackEntity::class])
    fun observeAlbumGroupsFor(query: SupportSQLiteQuery): Flow<List<AlbumGroup>>

    @Query("SELECT * FROM tracks WHERE playCount > 0 ORDER BY playCount DESC, lastPlayed DESC LIMIT 10")
    suspend fun mostPlayed(): List<TrackEntity>

    /** Five most-played tracks for the stats screen. */
    @Query("SELECT * FROM tracks WHERE playCount > 0 ORDER BY playCount DESC, lastPlayed DESC LIMIT 5")
    suspend fun topSongs(): List<TrackEntity>

    /** Most-played genres (local tags only; server tracks carry no genre yet). */
    @Query(
        "SELECT genre AS name, SUM(playCount) AS plays FROM tracks " +
            "WHERE genre IS NOT NULL AND genre != '' AND playCount > 0 " +
            "GROUP BY genre ORDER BY plays DESC LIMIT 5"
    )
    suspend fun topGenres(): List<GenrePlays>

    @Query("SELECT * FROM tracks WHERE lastPlayed IS NOT NULL ORDER BY lastPlayed DESC LIMIT 10")
    suspend fun recentlyPlayed(): List<TrackEntity>

    /** Liked ("starred") tracks, newest play first — backs the Liked Songs view. */
    @Query("SELECT * FROM tracks WHERE starred = 1 ORDER BY lastPlayed DESC")
    suspend fun likedTracks(): List<TrackEntity>

    @Query("SELECT COUNT(DISTINCT CASE WHEN albumNorm != '' THEN albumNorm || '::' || LOWER(TRIM(title)) ELSE '::' || LOWER(TRIM(artistName)) || '::' || LOWER(TRIM(title)) END) FROM tracks WHERE starred = 1")
    fun observeLikedCount(): Flow<Int>

    /** Played-only projection for local listening stats. */
    @Query("SELECT playCount, durationMs, lastPlayed FROM tracks WHERE playCount > 0")
    suspend fun playRows(): List<PlayRow>

    /** Top five artists by total plays, for the stats card. */
    @Query(
        "SELECT artistName AS name, SUM(playCount) AS plays FROM tracks " +
            "WHERE playCount > 0 AND artistName != '' " +
            "GROUP BY artistName ORDER BY plays DESC, name COLLATE NOCASE LIMIT 5"
    )
    suspend fun topArtists(): List<ArtistPlays>

    @Query("SELECT * FROM tracks ORDER BY id DESC LIMIT 10")
    suspend fun recentlyAdded(): List<TrackEntity>

    // Smart playlist presets: live queries over the tracks table, each capped
    // at 100 rows — the query IS the playlist, nothing is stored. Counts apply
    // the same LIMIT so a browser row's subtitle always matches what opening
    // the playlist shows.

    @Query("SELECT * FROM tracks WHERE playCount > 0 ORDER BY playCount DESC, lastPlayed DESC LIMIT 100")
    fun observeMostPlayed(): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM (SELECT 1 FROM tracks WHERE playCount > 0 LIMIT 100)")
    fun observeMostPlayedCount(): Flow<Int>

    // No added-date column exists; autoincrement id is the insertion order.
    @Query("SELECT * FROM tracks ORDER BY id DESC LIMIT 100")
    fun observeRecentlyAdded(): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM (SELECT 1 FROM tracks LIMIT 100)")
    fun observeRecentlyAddedCount(): Flow<Int>

    @Query("SELECT * FROM tracks WHERE lastPlayed IS NOT NULL ORDER BY lastPlayed DESC LIMIT 100")
    fun observeRecentlyPlayed(): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM (SELECT 1 FROM tracks WHERE lastPlayed IS NOT NULL LIMIT 100)")
    fun observeRecentlyPlayedCount(): Flow<Int>

    @Query("SELECT * FROM tracks WHERE playCount = 0 ORDER BY title COLLATE NOCASE ASC LIMIT 100")
    fun observeNeverPlayed(): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM (SELECT 1 FROM tracks WHERE playCount = 0 LIMIT 100)")
    fun observeNeverPlayedCount(): Flow<Int>

    // Non-null path = a local file backs the track (local scan URI or a
    // completed download), i.e. it plays without the network.
    @Query("SELECT * FROM tracks WHERE path IS NOT NULL ORDER BY title COLLATE NOCASE ASC LIMIT 100")
    fun observeOffline(): Flow<List<TrackEntity>>

    @Query("SELECT COUNT(*) FROM (SELECT 1 FROM tracks WHERE path IS NOT NULL LIMIT 100)")
    fun observeOfflineCount(): Flow<Int>
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics WHERE trackId = :trackId")
    suspend fun byTrackId(trackId: Long): LyricsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(lyrics: LyricsEntity)

    @Query("SELECT COUNT(*) FROM lyrics")
    suspend fun count(): Int

    /** Track row ids that have never been checked for lyrics. */
    @Query(
        "SELECT t.id FROM tracks t LEFT JOIN lyrics l ON l.trackId = t.id " +
            "WHERE l.trackId IS NULL"
    )
    suspend fun trackIdsMissingLyrics(): List<Long>

    /** Drops empty (negative-cached) rows for a source so the worker re-checks it. */
    @Query(
        "DELETE FROM lyrics WHERE syncedLrc = '' AND trackId IN " +
            "(SELECT id FROM tracks WHERE sourceId = :sourceId)"
    )
    suspend fun deleteEmptyForSource(sourceId: String): Int

    /** Drops lyrics rows pointing at tracks that no longer exist. */
    @Query("DELETE FROM lyrics WHERE trackId NOT IN (SELECT id FROM tracks)")
    suspend fun deleteOrphanRows(): Int
}

@Dao
interface ArtistInfoDao {
    @Query("SELECT * FROM artist_info WHERE name = :name")
    suspend fun byName(name: String): ArtistInfoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(info: ArtistInfoEntity)

    @Query("SELECT COUNT(*) FROM artist_info")
    suspend fun count(): Int

    /** Artists appearing in the library with no cached info row yet. */
    @Query(
        "SELECT DISTINCT artistName FROM tracks WHERE artistName != '' " +
            "AND artistName NOT IN (SELECT name FROM artist_info)"
    )
    suspend fun missingArtistNames(): List<String>

    /** Cached rows old enough to be worth refreshing. */
    @Query("SELECT name FROM artist_info WHERE fetchedAt < :staleBefore")
    suspend fun staleArtistNames(staleBefore: Long): List<String>

    /** Drops never-resolved rows; returns the count. Misses are no longer cached, so these are stale. */
    @Query("DELETE FROM artist_info WHERE bio IS NULL AND imageUrl IS NULL")
    suspend fun deleteNullRows(): Int

    /** One-shot v3 repair: wipes the whole cache (pre-strict-resolver rows are wrong). */
    @Query("DELETE FROM artist_info")
    suspend fun deleteAll(): Int
}

@Dao
interface OverrideDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackArt(row: TrackArtOverrideEntity)

    @Query("SELECT * FROM track_art_override WHERE trackId = :id")
    suspend fun trackArt(id: Long): TrackArtOverrideEntity?

    @Query("SELECT * FROM track_art_override WHERE trackId NOT IN (SELECT id FROM tracks)")
    suspend fun orphanTrackArts(): List<TrackArtOverrideEntity>

    @Query("DELETE FROM track_art_override WHERE trackId NOT IN (SELECT id FROM tracks)")
    suspend fun deleteOrphanTrackArtRows(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlbumArt(row: AlbumArtOverrideEntity)

    @Query("SELECT * FROM album_art_override WHERE norm = :norm")
    suspend fun albumArt(norm: String): AlbumArtOverrideEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArtist(row: ArtistOverrideEntity)

    @Query("SELECT * FROM artist_override WHERE name = :name")
    suspend fun artist(name: String): ArtistOverrideEntity?
}

@Dao
interface DownloadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(download: DownloadEntity)

    @Query("SELECT * FROM downloads WHERE trackServerId = :serverId AND sourceId = :sourceId")
    suspend fun byTrack(sourceId: String, serverId: String): DownloadEntity?

    @Query("SELECT * FROM downloads ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = :status")
    suspend fun byStatus(status: String): List<DownloadEntity>

    /** Next unit of work; user taps outrank bulk album/library queues. */
    @Query(
        "SELECT * FROM downloads WHERE status = 'queued' AND nextAttemptAt <= :now " +
            "ORDER BY priority DESC, enqueuedAt ASC, updatedAt ASC LIMIT 1"
    )
    suspend fun nextQueued(now: Long): DownloadEntity?

    /**
     * Every pending row plus the finished siblings of any batch that still has
     * pending rows — the scope the progress bar describes, empty when idle.
     */
    @Query(
        "SELECT * FROM downloads " +
            "WHERE status IN ('queued', 'running') " +
            "OR batchId IN (SELECT DISTINCT batchId FROM downloads WHERE status IN ('queued', 'running')) " +
            "ORDER BY priority DESC, enqueuedAt ASC"
    )
    fun observeActiveScope(): Flow<List<DownloadEntity>>

    @Query("SELECT COUNT(*) FROM downloads WHERE status = 'queued'")
    suspend fun queuedCount(): Int

    @Query(
        "UPDATE downloads SET status = :status, bytesDone = :bytesDone, " +
            "totalBytes = :totalBytes, errorText = :errorText, attempts = :attempts, " +
            "nextAttemptAt = :nextAttemptAt, updatedAt = :now " +
            "WHERE trackServerId = :serverId AND sourceId = :sourceId"
    )
    suspend fun update(
        serverId: String,
        sourceId: String,
        status: String,
        bytesDone: Long,
        totalBytes: Long,
        errorText: String?,
        attempts: Int,
        now: Long = System.currentTimeMillis(),
        /** Set on the retry requeue (spec D5); 0 keeps the row eligible now. */
        nextAttemptAt: Long = 0L,
    ): Int

    @Query(
        "UPDATE downloads SET status = :status, bytesDone = :bytesDone, " +
            "totalBytes = :totalBytes, updatedAt = :now " +
            "WHERE trackServerId = :serverId AND sourceId = :sourceId"
    )
    suspend fun updateProgress(
        serverId: String,
        sourceId: String,
        status: String,
        bytesDone: Long,
        totalBytes: Long,
        now: Long = System.currentTimeMillis(),
    ): Int

    @Query(
        "UPDATE downloads SET status = 'done', bytesDone = :bytesDone, " +
            "totalBytes = :totalBytes, transcode = :transcode, errorText = NULL, " +
            "attempts = 0, nextAttemptAt = 0, updatedAt = :now " +
            "WHERE trackServerId = :serverId AND sourceId = :sourceId"
    )
    suspend fun updateCompletedDownload(
        serverId: String,
        sourceId: String,
        bytesDone: Long,
        totalBytes: Long,
        transcode: String?,
        now: Long = System.currentTimeMillis(),
    ): Int

    @Query(
        "UPDATE downloads SET transcode = :transcode, updatedAt = :now " +
            "WHERE trackServerId = :serverId AND sourceId = :sourceId"
    )
    suspend fun updateTranscode(
        serverId: String,
        sourceId: String,
        transcode: String?,
        now: Long = System.currentTimeMillis(),
    ): Int

    @Query("DELETE FROM downloads WHERE trackServerId = :serverId AND sourceId = :sourceId")
    suspend fun delete(serverId: String, sourceId: String)

    /** Notification "Cancel all": drops every row of one status at once. */
    @Query("DELETE FROM downloads WHERE status = :status")
    suspend fun deleteByStatus(status: String): Int

    /** Keeps a download row attached to its track when a sync learns a new server id. */
    @Query("UPDATE downloads SET trackServerId = :newId WHERE trackServerId = :oldId AND sourceId = :sourceId")
    suspend fun renameTrack(oldId: String, newId: String, sourceId: String)

    /** Download rows whose track no longer exists (stale ids after a server-side rescan). */
    @Query(
        "SELECT * FROM downloads WHERE NOT EXISTS (" +
            "SELECT 1 FROM tracks t WHERE t.serverId = downloads.trackServerId AND t.sourceId = downloads.sourceId)"
    )
    suspend fun findOrphans(): List<DownloadEntity>

    /** Drops rows whose track no longer exists (stale ids after a server-side rescan). */
    @Query(
        "DELETE FROM downloads WHERE NOT EXISTS (" +
            "SELECT 1 FROM tracks t WHERE t.serverId = downloads.trackServerId AND t.sourceId = downloads.sourceId)"
    )
    suspend fun deleteOrphans(): Int
}

@Dao
interface AlbumDao {
    @Query("SELECT * FROM albums ORDER BY year DESC, title")
    fun observeAll(): Flow<List<AlbumEntity>>

    @RawQuery(observedEntities = [AlbumEntity::class])
    fun observeAlbumsFor(query: SupportSQLiteQuery): Flow<List<AlbumEntity>>

    /** Local albums plus server albums with at least one downloaded track. */
    @Query(
        "SELECT * FROM albums WHERE sourceId = 'local' OR EXISTS " +
            "(SELECT 1 FROM tracks WHERE tracks.albumKey = albums.serverId AND tracks.path LIKE 'file:%') " +
            "ORDER BY year DESC, title"
    )
    fun observeAlbumsOffline(): Flow<List<AlbumEntity>>

    @Query("SELECT * FROM albums WHERE id = :id")
    suspend fun byId(id: Long): AlbumEntity?

    @Query("SELECT * FROM albums WHERE sourceId = :sourceId")
    suspend fun bySource(sourceId: String): List<AlbumEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(albums: List<AlbumEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(album: AlbumEntity)

    @Query("SELECT COUNT(*) FROM albums")
    suspend fun count(): Int

    @Query("DELETE FROM albums WHERE serverId = :serverId")
    suspend fun deleteByServerId(serverId: String)

    @Query("SELECT * FROM albums WHERE serverId = :serverId LIMIT 1")
    suspend fun byServerId(serverId: String): AlbumEntity?

    @Query("UPDATE albums SET artPath = :artPath, mbid = COALESCE(:mbid, mbid) WHERE serverId = :serverId")
    suspend fun updateArt(serverId: String, artPath: String?, mbid: String? = null)

    /** Forces the next sync to re-fetch this album's tracks (null token never matches). */
    @Query("UPDATE albums SET remoteCreated = NULL WHERE serverId = :serverId")
    suspend fun invalidateToken(serverId: String)
}

@Dao
interface PendingScrobbleDao {
    @Insert
    suspend fun insert(scrobble: PendingScrobbleEntity)

    @Query("SELECT * FROM pending_scrobbles ORDER BY createdAt")
    suspend fun all(): List<PendingScrobbleEntity>

    /** Newest-first window the flush will replay; older rows are pruned instead. */
    @Query("SELECT * FROM pending_scrobbles ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int = 500): List<PendingScrobbleEntity>

    /** Drops everything older than the newest [exceptNewest] rows (queue cap). */
    @Query("DELETE FROM pending_scrobbles WHERE id NOT IN (SELECT id FROM (SELECT id FROM pending_scrobbles ORDER BY createdAt DESC LIMIT :exceptNewest))")
    suspend fun prune(exceptNewest: Int = 500)

    @Query("DELETE FROM pending_scrobbles WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT COUNT(*) FROM pending_scrobbles")
    suspend fun count(): Int
}

/** Row shape for artistTilesQuery: name plus the cached artist-image URL (nullable). */
data class ArtistTile(val name: String, val imageUrl: String?)

data class PlaylistWithCount(
    val id: Long,
    val name: String,
    val coverPath: String?,
    val createdAt: Long,
    val trackCount: Int,
)

@Dao
interface PlaylistDao {
    @Query(
        "SELECT p.id AS id, p.name AS name, p.coverPath AS coverPath, p.createdAt AS createdAt, COUNT(pt.id) AS trackCount " +
        "FROM playlists p LEFT JOIN playlist_tracks pt ON pt.playlistId = p.id " +
        "GROUP BY p.id ORDER BY p.createdAt DESC"
    )
    fun observeAll(): Flow<List<PlaylistWithCount>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    suspend fun byId(id: Long): PlaylistEntity?

    @Insert
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String)

    @Query("UPDATE playlists SET coverPath = :path WHERE id = :id")
    suspend fun setCoverPath(id: Long, path: String?)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id")
    suspend fun deleteTracksFor(id: Long)

    /** Both deletes must succeed or neither — keeps counts consistent. */
    @Transaction
    suspend fun deletePlaylistCascade(id: Long) {
        deleteTracksFor(id)
        deletePlaylist(id)
    }

    /** Drops playlist rows pointing at tracks that no longer exist. */
    @Query("DELETE FROM playlist_tracks WHERE trackId NOT IN (SELECT id FROM tracks)")
    suspend fun deleteOrphanRows()

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :id")
    suspend fun maxPosition(id: Long): Int

    @Insert
    suspend fun insertTrack(track: PlaylistTrackEntity)

    @Query("DELETE FROM playlist_tracks WHERE id = :rowId")
    suspend fun removeTrack(rowId: Long)

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :id ORDER BY position, id")
    suspend fun rowsFor(id: Long): List<PlaylistTrackEntity>

    @Query("SELECT t.* FROM tracks t JOIN playlist_tracks pt ON pt.trackId = t.id WHERE pt.playlistId = :id ORDER BY pt.position, pt.id")
    suspend fun tracksFor(id: Long): List<TrackEntity>

    @Query(
        "SELECT t.* FROM tracks t JOIN playlist_tracks pt ON pt.trackId = t.id " +
        "WHERE pt.playlistId = :id ORDER BY pt.position, pt.id LIMIT 1"
    )
    suspend fun firstTrackFor(id: Long): TrackEntity?
}

@Dao
interface ThemeDao {
    @Query("SELECT * FROM custom_themes ORDER BY name")
    fun observeAll(): Flow<List<CustomThemeEntity>>

    @Upsert
    suspend fun upsert(theme: CustomThemeEntity)

    @Query("DELETE FROM custom_themes WHERE name = :name")
    suspend fun delete(name: String)
}
