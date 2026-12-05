package com.cadence.music.data.db

import com.cadence.music.data.LibraryFilterState
import com.cadence.music.data.albumCoverTracksQuery
import com.cadence.music.data.filterAndMergeTracks
import com.cadence.music.data.homeTracksQuery
import com.cadence.music.data.prefs.LibraryMode
import com.cadence.music.data.sourcesFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeQueriesTest {

    @Test
    fun `homeTracksQuery local mode includes only local and downloaded tracks`() {
        val q = homeTracksQuery(
            predicateSql = "lastPlayed IS NOT NULL",
            orderBySql = "lastPlayed DESC",
            limit = 30,
            sources = sourcesFor(LibraryMode.LOCAL_ONLY),
            includeDownloaded = true,
        )
        assertTrue(q.sql.contains("(lastPlayed IS NOT NULL)"))
        assertTrue(q.sql.contains("sourceId IN (?)"))
        assertTrue(q.sql.contains("OR (sourceId != 'local' AND path LIKE 'file:%')"))
        assertTrue(q.sql.endsWith("ORDER BY lastPlayed DESC LIMIT ?"))
        assertEquals(2, q.argCount)
    }

    @Test
    fun `homeTracksQuery api mode excludes local and downloaded shortcut`() {
        val apiSources = sourcesFor(LibraryMode.API_ONLY)!!
        val q = homeTracksQuery(
            predicateSql = "playCount > 0",
            orderBySql = "playCount DESC, lastPlayed DESC",
            limit = 30,
            sources = apiSources,
            includeDownloaded = false,
            activePrefixes = setOf("s1"),
        )
        assertTrue(q.sql.contains("(playCount > 0)"))
        assertFalse(q.sql.contains("path LIKE 'file:%'"))
        assertTrue(q.sql.contains("(serverId LIKE ?)"))
        assertEquals(apiSources.size + 2, q.argCount)
    }

    @Test
    fun `homeTracksQuery hybrid unfiltered omits extra where clauses`() {
        val q = homeTracksQuery(
            predicateSql = null,
            orderBySql = "id DESC",
            limit = 30,
            sources = null,
        )
        assertEquals("SELECT * FROM tracks ORDER BY id DESC LIMIT ?", q.sql)
        assertEquals(1, q.argCount)
    }

    @Test
    fun `albumCoverTracksQuery groups by albumNorm using PRIORITY_SQL and mode filter`() {
        val q = albumCoverTracksQuery(
            sources = sourcesFor(LibraryMode.LOCAL_ONLY),
            includeDownloaded = true,
            activePrefixes = setOf("local", "s1"),
        )
        assertTrue(q.sql.contains(TrackQueries.PRIORITY_SQL))
        assertTrue(q.sql.contains("albumName != ''"))
        assertTrue(q.sql.contains("GROUP BY albumNorm"))
        assertTrue(q.sql.contains("OR (sourceId != 'local' AND path LIKE 'file:%')"))
        assertEquals(3, q.argCount)
    }

    @Test
    fun `filterAndMergeTracks hides undownloaded server tracks in LOCAL_ONLY and merges duplicates`() {
        val local = TrackEntity(
            id = 1L, sourceId = "local", serverId = "local:1", title = "Song",
            artistName = "Artist", albumName = "Alb", albumNorm = "alb::artist",
            path = "content://media/1", durationMs = 180_000L, trackNumber = 1, playCount = 1,
        )
        val serverUndownloaded = TrackEntity(
            id = 2L, sourceId = "subsonic", serverId = "s1:t2", title = "Remote Only",
            artistName = "Artist", albumName = "Alb", albumNorm = "alb::artist",
            path = null, durationMs = 180_000L, trackNumber = 2, playCount = 5, lastPlayed = 999L,
        )
        val serverDupDownloaded = TrackEntity(
            id = 3L, sourceId = "subsonic", serverId = "s1:t1", title = "Song",
            artistName = "Artist", albumName = "Alb", albumNorm = "alb::artist",
            path = "file:///dl/s1.mp3", durationMs = 180_000L, trackNumber = 1, playCount = 4, lastPlayed = 500L,
        )

        val localOnly = filterAndMergeTracks(
            listOf(local, serverUndownloaded, serverDupDownloaded),
            LibraryFilterState(
                mode = LibraryMode.LOCAL_ONLY,
                activePrefixes = emptySet(),
                activeSources = emptySet(),
                offlineServerIds = emptySet(),
            ),
        )
        assertEquals(1, localOnly.size)
        assertEquals("local:1", localOnly.single().serverId)
        assertEquals(4, localOnly.single().playCount)

        val apiOnly = filterAndMergeTracks(
            listOf(local, serverUndownloaded, serverDupDownloaded),
            LibraryFilterState(
                mode = LibraryMode.API_ONLY,
                activePrefixes = setOf("s1", "local"),
                activeSources = emptySet(),
                offlineServerIds = setOf("s1"),
            ),
        )
        // offlineServerIds = {"s1"} hides serverUndownloaded, keeps serverDupDownloaded
        assertEquals(1, apiOnly.size)
        assertEquals("s1:t1", apiOnly.single().serverId)
    }

    @Test
    fun `homeTracksQuery combines predicateSql with activeSources and offlineServerIds`() {
        val q = homeTracksQuery(
            predicateSql = "lastPlayed IS NOT NULL",
            orderBySql = "lastPlayed DESC",
            limit = 30,
            sources = null,
            activeSources = setOf("local", "s1"),
            offlineServerIds = setOf("s1"),
        )
        assertTrue(q.sql.startsWith("SELECT * FROM tracks WHERE (lastPlayed IS NOT NULL) AND ("))
        assertTrue(q.sql.contains("sourceId = 'local'"))
        assertTrue(q.sql.contains("(serverId LIKE ? AND (path IS NOT NULL AND path != ''))"))
        assertFalse(q.sql.contains("AND AND"))
        assertEquals(2, q.argCount)
    }
}
