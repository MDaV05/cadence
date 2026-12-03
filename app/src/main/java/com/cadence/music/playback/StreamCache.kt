package com.cadence.music.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

@OptIn(UnstableApi::class)
object StreamCache {

    @Volatile private var instance: SimpleCache? = null
    private var configuredMaxBytes: Long = -1L

    fun get(context: Context, maxBytes: Long = 2L * 1024 * 1024 * 1024): SimpleCache =
        synchronized(this) {
            val existing = instance
            if (existing != null && configuredMaxBytes == maxBytes) {
                return existing
            }
            if (existing != null) {
                runCatching { existing.release() }
                instance = null
                configuredMaxBytes = -1L
            }
            val appContext = context.applicationContext
            // One-time cleanup of the pre-cacheDir location (backed-up dead weight).
            runCatching { File(appContext.filesDir, "stream_cache").deleteRecursively() }
            SimpleCache(
                // cacheDir (not filesDir): excluded from Auto Backup, OS may evict under pressure.
                File(appContext.cacheDir, "stream_cache"),
                LeastRecentlyUsedCacheEvictor(maxBytes),
                StandaloneDatabaseProvider(appContext),
            ).also {
                instance = it
                configuredMaxBytes = maxBytes
            }
        }

    fun release() {
        synchronized(this) {
            runCatching { instance?.release() }
            instance = null
            configuredMaxBytes = -1L
        }
    }

    /**
     * Evicts all stream cache entries via the open [SimpleCache] when active (never
     * deleting files out from under a live index), or removes the directory via
     * [SimpleCache.delete] when idle. Returns approximate bytes freed.
     */
    fun clearCache(context: Context): Long = synchronized(this) {
        val appContext = context.applicationContext
        val legacyDir = File(appContext.filesDir, "stream_cache")
        val legacyFreed = dirSize(legacyDir)
        runCatching { legacyDir.deleteRecursively() }

        val cache = instance
        if (cache != null) {
            val before = cache.cacheSpace
            for (key in cache.keys.toList()) {
                runCatching { cache.removeResource(key) }
            }
            return (before - cache.cacheSpace).coerceAtLeast(0L) + legacyFreed
        }

        val cacheDir = File(appContext.cacheDir, "stream_cache")
        val before = dirSize(cacheDir)
        runCatching { SimpleCache.delete(cacheDir, StandaloneDatabaseProvider(appContext)) }
        runCatching { cacheDir.deleteRecursively() }
        return before + legacyFreed
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists() || !dir.isDirectory) return 0L
        return dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
    }
}
