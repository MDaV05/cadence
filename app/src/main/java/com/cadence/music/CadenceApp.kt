package com.cadence.music

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.cadence.music.data.LibraryRepository
import com.cadence.music.data.SyncWorker
import com.cadence.music.data.db.AppDatabase
import com.cadence.music.data.downloads.DownloadNotifications
import com.cadence.music.data.metadata.ArtResolver
import com.cadence.music.data.metadata.MetadataSync
import com.cadence.music.data.prefs.Prefs
import com.cadence.music.data.prefs.cacheBytes
import com.cadence.music.data.prefs.canUseFallbackUrl
import com.cadence.music.data.source.LocalSource
import com.cadence.music.data.update.UpdateStatus
import com.cadence.music.data.update.UpdateStatus.Available
import com.cadence.music.data.update.UpdateStatus.Checking
import com.cadence.music.data.update.UpdateStatus.Failed
import com.cadence.music.data.update.UpdateStatus.Idle
import com.cadence.music.data.update.UpdateStatus.UpToDate
import com.cadence.music.data.update.downloadTrustedRelease
import com.cadence.music.data.update.fetchLatest
import com.cadence.music.data.update.isNewerTag
import com.cadence.music.data.update.isSafeUpdateTag
import com.cadence.music.data.update.isTrustedReleaseUrl
import com.cadence.music.data.update.pickApkAsset
import com.cadence.music.data.update.sha256Hex
import com.cadence.music.playback.PlayerConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(val tag: String) : UpdateDownloadState
    data class Failed(val tag: String, val message: String) : UpdateDownloadState
}

internal fun startTrackedUpdateDownload(
    tag: String,
    assetUrl: String,
    activeDownloads: MutableMap<String, Job>,
    scope: CoroutineScope,
    state: MutableStateFlow<UpdateDownloadState>,
    isTrustedUrl: (String) -> Boolean = ::isTrustedReleaseUrl,
    runDownload: () -> Unit,
): Job {
    require(isSafeUpdateTag(tag)) { "Unsafe update tag" }
    require(isTrustedUrl(assetUrl)) { "Untrusted update URL" }
    synchronized(activeDownloads) {
        val existing = activeDownloads[tag]
        if (existing != null && existing.isActive) return existing
        state.value = UpdateDownloadState.Downloading(tag)
        lateinit var job: Job
        job = scope.launch {
            try {
                runDownload()
                if (state.value == UpdateDownloadState.Downloading(tag)) {
                    state.value = UpdateDownloadState.Idle
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) {
                    if (state.value == UpdateDownloadState.Downloading(tag)) {
                        state.value = UpdateDownloadState.Idle
                    }
                    throw e
                }
                state.value = UpdateDownloadState.Failed(
                    tag = tag,
                    message = e.message?.takeIf { it.isNotBlank() } ?: "Update download failed",
                )
            } finally {
                synchronized(activeDownloads) {
                    if (activeDownloads[tag] === job) activeDownloads.remove(tag)
                }
            }
        }
        activeDownloads[tag] = job
        return job
    }
}

class CadenceApp : Application(), coil.ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    internal val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        DownloadNotifications.createChannels(this)
        schedulePeriodicSync()
        MetadataSync.schedule(this)
        // Catch up on library changes since the app was last open.
        if (hasAudioPermission() || container.prefs.servers.any { it.active }) {
            appScope.launch {
                val repaired = runCatching { container.library.repairArtistInfo() }.getOrDefault(0)
                // Empty subsonic lyric rows never asked the server — drop them
                // once so the worker re-checks with the server asked first.
                val lyricsRepaired = runCatching { container.library.repairServerLyricsCache() }.getOrDefault(0)
                // Clear downloads that were actually Subsonic error bodies before
                // the sync makes those tracks look "already downloaded" forever.
                runCatching { container.library.repairInvalidDownloadsOnce() }
                runCatching { container.library.syncAll() }
                runCatching { container.flushPendingScrobbles() }
                if (repaired > 0 || lyricsRepaired > 0) runCatching { MetadataSync.runNow(this@CadenceApp) }
            }
        }
        // Downloads interrupted by process death must resume even when no
        // library permission/server exists to trigger the block above.
        appScope.launch { runCatching { container.library.recoverDownloadQueue() } }
        appScope.launch { container.loadCustomThemes() }
        // Update check: tiny JSON, any network, never blocks startup, never dialogs.
        // A new Available tag posts one heads-up notification (About stays the fallback).
        if (BuildConfig.ENABLE_UPDATER && container.prefs.updateAutoCheck) {
            appScope.launch {
                runCatching { container.refreshUpdateStatus() }
                val status = container.updateStatus.value
                if (status is Available && status.tag != container.prefs.lastNotifiedTag) {
                    runCatching { postUpdateNotification(status.tag, status.assetUrl) }
                    container.prefs.lastNotifiedTag = status.tag
                }
            }
        }
    }

    /** Coil loader sized by the image-cache setting; AsyncImage picks this up globally. */
    override fun newImageLoader(): coil.ImageLoader {
        val okHttpClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "Cadence/0.1 ( https://github.com/MDaV05/cadence )")
                    .build()
                chain.proceed(request)
            }
            .build()

        return coil.ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .diskCache {
                coil.disk.DiskCache.Builder()
                    .directory(cacheDir.resolve("metadata_images"))
                    .maxSizeBytes(cacheBytes(container.prefs.imageCacheGb, container.prefs.imageUnlimited))
                    .build()
            }
            .crossfade(true)
            .build()
    }

    private fun hasAudioPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    /** Heads-up "update available": tap lands on About, Download starts the APK fetch. */
    private fun postUpdateNotification(tag: String, assetUrl: String) {
        val openAbout = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .putExtra("open_about", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val download = PendingIntent.getBroadcast(
            this, tag.hashCode(),
            Intent(this, com.cadence.music.data.update.UpdateDownloadReceiver::class.java)
                .putExtra("tag", tag)
                .putExtra("assetUrl", assetUrl),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        postUpdateStatusNotification(
            context = this,
            title = "Cadence $tag available",
            text = "Tap to see what's new, or download directly.",
            contentIntent = openAbout,
            action = NotificationCompat.Action(android.R.drawable.stat_sys_download, "Download", download),
        )
    }

    private fun schedulePeriodicSync() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "library-sync", ExistingPeriodicWorkPolicy.KEEP, request,
        )
    }
}

class AppContainer(app: Application) {
    private val appContext = app.applicationContext
    val prefs = Prefs(app)
    val database: AppDatabase = AppDatabase.build(app)
    val localSource = LocalSource(app)
    val library = LibraryRepository(database, localSource, prefs, app)
    val artResolver = ArtResolver(library, database)
    val player = PlayerConnection(
        app,
        submitScrobble = { artist, title, album -> submitScrobble(artist, title, album) },
        resolveStreamUrl = { track -> library.streamUrlFor(track) },
        onTrackPlayed = { mediaId ->
            database.trackDao().byServerId(mediaId)?.let { database.trackDao().recordPlay(it.id) }
        },
    )

    /**
     * Authority-safe base match (R3-06): the base must be the whole URL or a full
     * path-segment prefix — never the start of a foreign authority or hostname
     * ("http://host" vs "http://hostevil.com/x" must not match).
     */
    private fun urlUnderBase(url: String, base: String): Boolean =
        url == base || url.startsWith("$base/")

    fun resolveFallbackUrl(uri: android.net.Uri): android.net.Uri? {
        val uriStr = uri.toString()
        for (entry in prefs.servers) {
            val sec = entry.secondaryUrl?.trimEnd('/') ?: continue
            val prim = entry.url.trimEnd('/')
            val fallbackStr = when {
                urlUnderBase(uriStr, prim) -> sec + uriStr.substring(prim.length)
                urlUnderBase(uriStr, sec) -> prim + uriStr.substring(sec.length)
                else -> continue
            }
            return if (canUseFallbackUrl(uriStr, fallbackStr, entry.allowInsecureHttpFallback)) {
                fallbackStr.toUri()
            } else {
                null
            }
        }
        return null
    }

    fun onPlaybackUrlFailed(failedUri: android.net.Uri, fallbackUri: android.net.Uri) {
        val failedStr = failedUri.toString()
        val fallbackStr = fallbackUri.toString()
        for (entry in prefs.servers) {
            val sec = entry.secondaryUrl?.trimEnd('/') ?: continue
            val prim = entry.url.trimEnd('/')
            if (urlUnderBase(failedStr, prim) && urlUnderBase(fallbackStr, sec)) {
                // Marked active only when it is not a cleartext downgrade (checked in
                // markActiveUrl).
                library.markActiveUrl(entry.id, entry.secondaryUrl)
                break
            } else if (urlUnderBase(failedStr, sec) && urlUnderBase(fallbackStr, prim)) {
                library.markActiveUrl(entry.id, entry.url)
                break
            }
        }
    }

    private val _updateStatus = MutableStateFlow<UpdateStatus>(Idle)
    val updateStatus: StateFlow<UpdateStatus> = _updateStatus
    private val _updateDownloadState = MutableStateFlow<UpdateDownloadState>(UpdateDownloadState.Idle)
    val updateDownloadState: StateFlow<UpdateDownloadState> = _updateDownloadState
    private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeDownloads = HashMap<String, Job>()

    fun installedVersion(): String = runCatching {
        val pm = appContext.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(appContext.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(appContext.packageName, 0)
        }
        info.versionName ?: "0.19.0-beta.1"
    }.getOrDefault("0.19.0-beta.1")

    /** Runs one check; every failure path lands on Failed, never throws. */
    suspend fun refreshUpdateStatus() {
        synchronized(activeDownloads) {
            if (activeDownloads.isEmpty()) {
                _updateDownloadState.value = UpdateDownloadState.Idle
            }
        }
        _updateStatus.value = Checking
        val rel = fetchLatest()
        val installed = installedVersion()
        val status = if (rel == null || !isNewerTag(rel.tag, installed)) {
            if (rel == null) Failed() else UpToDate()
        } else {
            val asset = pickApkAsset(rel.assets, rel.tag)
            // Fails like a missing asset when the release tag or download URL is unsafe.
            if (asset == null || !isSafeUpdateTag(rel.tag) || !isTrustedReleaseUrl(asset.url)) Failed()
            else Available(rel.tag, asset.url, rel.htmlUrl, rel.body)
        }
        _updateStatus.value = status
    }

    /**
     * Streams and verifies the release APK directly into app-private storage,
     * rejecting untrusted URLs/redirects and package/signature mismatches.
     */
    fun downloadUpdate(tag: String, assetUrl: String) {
        launchUpdateDownload(tag, assetUrl)
    }

    internal fun launchUpdateDownload(tag: String, assetUrl: String): Job =
        startTrackedUpdateDownload(
            tag = tag,
            assetUrl = assetUrl,
            activeDownloads = activeDownloads,
            scope = updateScope,
            state = _updateDownloadState,
        ) {
            downloadAndVerifyUpdate(tag, assetUrl)
        }

    private fun downloadAndVerifyUpdate(tag: String, assetUrl: String) {
        cleanupLegacyExternalUpdates()
        val updatesDir = File(appContext.filesDir, "updates").apply { mkdirs() }
        val canonicalDir = updatesDir.canonicalFile
        val target = File(updatesDir, "cadence-$tag.apk")
        val tmp = File(updatesDir, "cadence-$tag.tmp.apk")
        if (target.canonicalFile.parentFile != canonicalDir || tmp.canonicalFile.parentFile != canonicalDir) {
            throw SecurityException("Invalid update staging path")
        }
        updatesDir.listFiles()?.forEach { f ->
            if (f.name != target.name && f.name != tmp.name) f.delete()
        }
        if (target.exists()) {
            if (isVerifiedUpdateApk(target)) {
                postUpdateReadyNotification(tag)
                return
            }
            target.delete()
        }
        tmp.delete()
        downloadTrustedRelease(assetUrl, tmp, maxRedirects = 5)
        if (!isVerifiedUpdateApk(tmp)) {
            tmp.delete()
            throw SecurityException("Downloaded update failed package/signature verification")
        }
        target.delete()
        if (!tmp.renameTo(target) || !isVerifiedUpdateApk(target)) {
            tmp.delete()
            target.delete()
            throw IOException("Failed to stage verified update APK")
        }
        postUpdateReadyNotification(tag)
    }

    /** In-app install intent for a verified download; null (and deletes) if absent or invalid. */
    fun installIntent(tag: String): Intent? {
        if (!isSafeUpdateTag(tag)) return null
        cleanupLegacyExternalUpdates()
        val updatesDir = File(appContext.filesDir, "updates")
        val file = File(updatesDir, "cadence-$tag.apk")
        if (!file.exists()) return null
        if (file.canonicalFile.parentFile != updatesDir.canonicalFile || !isVerifiedUpdateApk(file)) {
            file.delete()
            return null
        }
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun cleanupLegacyExternalUpdates() {
        val legacyDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return
        legacyDir.listFiles()?.forEach { f ->
            if (f.name.startsWith("cadence-") && f.name.endsWith(".apk")) f.delete()
        }
    }

    private fun isVerifiedUpdateApk(apkFile: File): Boolean = runCatching {
        val archive = packageInfoWithSigners(apkFile.absolutePath) ?: return false
        if (archive.packageName != appContext.packageName) return false
        val installed = packageInfoWithSigners(null) ?: return false
        val archiveCerts = signingCertDigests(archive)
        val installedCerts = signingCertDigests(installed)
        installedCerts.isNotEmpty() && archiveCerts == installedCerts
    }.getOrDefault(false)

    private fun packageInfoWithSigners(archivePath: String?): android.content.pm.PackageInfo? {
        val pm = appContext.packageManager
        return if (Build.VERSION.SDK_INT >= 33) {
            val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            if (archivePath != null) pm.getPackageArchiveInfo(archivePath, flags)
            else pm.getPackageInfo(appContext.packageName, flags)
        } else {
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
            @Suppress("DEPRECATION")
            if (archivePath != null) pm.getPackageArchiveInfo(archivePath, flags)
            else pm.getPackageInfo(appContext.packageName, flags)
        }
    }

    private fun signingCertDigests(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        return sigs?.map { sha256Hex(it.toByteArray()) }?.toSet().orEmpty()
    }

    private fun postUpdateReadyNotification(tag: String) {
        val install = installIntent(tag) ?: return
        val pi = PendingIntent.getActivity(
            appContext,
            tag.hashCode(),
            install,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        postUpdateStatusNotification(
            context = appContext,
            title = "Cadence $tag ready",
            text = "Tap to install update.",
            contentIntent = pi,
        )
    }

    fun filesDir(): File = appContext.filesDir

    fun cacheDir(): File = appContext.cacheDir

    /** Submits a listen; failed submissions are queued for a later flush. */
    suspend fun submitScrobble(artist: String, title: String, album: String?) {
        val token = prefs.listenBrainzToken ?: return
        val code = com.cadence.music.data.metadata.ListenBrainz.submitBlocking(token, artist, title, album)
        if (code != 200) {
            database.pendingScrobbleDao().insert(
                com.cadence.music.data.db.PendingScrobbleEntity(artist = artist, title = title, album = album)
            )
        }
    }

    /**
     * Retries queued scrobbles newest-first: drops the ones that go through,
     * caps the queue at 500 (pruning the oldest), paces requests at 500 ms, and
     * circuit-breaks the run on the first persistent (4xx) rejection so a
     * malformed queue can never replay forever.
     */
    suspend fun flushPendingScrobbles() {
        val token = prefs.listenBrainzToken ?: return
        val dao = database.pendingScrobbleDao()
        dao.prune()
        for ((index, p) in dao.recent().withIndex()) {
            if (index > 0) kotlinx.coroutines.delay(500)
            val code = com.cadence.music.data.metadata.ListenBrainz.submitBlocking(
                token, p.artist, p.title, p.album, listenedAtSec = p.createdAt / 1000,
            )
            when {
                code == 200 -> dao.delete(p.id)
                // Auth failures mean the token is revoked/invalid — keep the queue
                // intact (rows are timestamped) and stop; any other 4xx is a
                // malformed row: drop it and stop the run.
                code == 401 || code == 403 -> return
                code in 400..499 -> { dao.delete(p.id); return }
                else -> {} // transport / 5xx: leave queued for the next flush
            }
        }
    }

    // ---- Theme state (read by CadenceTheme; mutate + refreshTheme()) ----

    /** Bumped on every theme selection or custom-theme list change. */
    val themeTick = androidx.compose.runtime.mutableIntStateOf(0)

    var customThemes: List<com.cadence.music.data.db.CustomThemeEntity> by mutableStateOf(
        emptyList<com.cadence.music.data.db.CustomThemeEntity>()
    )
        private set

    suspend fun loadCustomThemes() {
        customThemes = runCatching {
            database.themeDao().observeAll().first()
        }.getOrDefault(emptyList())
    }

    fun refreshTheme() {
        themeTick.intValue++
    }
}

private fun postUpdateStatusNotification(
    context: Context,
    title: String,
    text: String,
    contentIntent: PendingIntent,
    action: NotificationCompat.Action? = null,
) {
    if (Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return
    }
    runCatching {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("updates", "Updates", NotificationManager.IMPORTANCE_HIGH)
        )
        val builder = NotificationCompat.Builder(context, "updates")
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
        if (action != null) builder.addAction(action)
        nm.notify("update".hashCode(), builder.build())
    }
}
