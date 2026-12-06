package com.cadence.music.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.Shape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.cadence.music.AppContainer
import com.cadence.music.data.db.PlaylistTrackRow
import com.cadence.music.data.db.TrackEntity
import com.cadence.music.data.downloads.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class SmartMixItem(
    val title: String,
    val subtitle: String,
    val description: String,
    val icon: ImageVector,
    val tracks: List<TrackEntity>,
)

/**
 * Playlist artwork: the user's uploaded photo if set, otherwise the first
 * track's album art, else a placeholder glyph.
 */
@Composable
fun PlaylistCover(
    container: AppContainer,
    playlistId: Long,
    coverPath: String?,
    size: Dp,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    val fallback by produceState<String?>(null, playlistId, coverPath) {
        if (coverPath != null) return@produceState
        value = withContext(Dispatchers.IO) {
            container.library.playlistFirstTrack(playlistId)?.let { container.artResolver.urlFor(it) }
        }
    }
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val model: Any? = coverPath?.let { File(it) } ?: fallback
        if (model != null) {
            AsyncImage(model, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(
                Icons.AutoMirrored.Filled.QueueMusic,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Downscales the picked image to ≤1024px JPEG under filesDir/playlist_covers. */
suspend fun savePlaylistCover(context: Context, playlistId: Long, uri: Uri): String? {
    val out = File(File(context.filesDir, "playlist_covers").apply { mkdirs() }, "playlist_$playlistId.jpg")
    val ok = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        (context.contentResolver.openInputStream(uri) ?: return@withContext false).use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val decode = BitmapFactory.Options().apply {
            inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1024)
        }
        (context.contentResolver.openInputStream(uri) ?: return@withContext false).use { ins ->
            BitmapFactory.decodeStream(ins, null, decode)?.let { bmp ->
                out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            } ?: false
        }
    }
    return if (ok) out.absolutePath else null
}

/**
 * Playlist browser, embedded as the Library screen's 4th tab. No Scaffold/FAB of
 * its own — the host (LibraryScreen) owns the "+" FAB and its NewPlaylistDialog;
 * this composable owns the list, the empty state and the rename/delete dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsContent(
    container: AppContainer,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onOpenLiked: () -> Unit = {},
    onOpenSmart: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val playlists by container.library.playlists()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val likedCount by container.library.observeLikedCount()
        .collectAsStateWithLifecycle(initialValue = 0)
    val allTracks by container.library.tracks().collectAsStateWithLifecycle(initialValue = emptyList())
    val now = remember { System.currentTimeMillis() }
    val thirtyDaysAgo = remember(now) { now - 30L * 24 * 60 * 60 * 1000 }
    val onRepeatTracks = remember(allTracks) { com.cadence.music.data.SmartMixesFilter.filterOnRepeat(allTracks) }
    val forgottenGemsTracks = remember(allTracks) { com.cadence.music.data.SmartMixesFilter.filterForgottenGems(allTracks, thirtyDaysAgo) }
    val deepCutsTracks = remember(allTracks) { com.cadence.music.data.SmartMixesFilter.filterDeepCuts(allTracks) }
    var selectedMixTitle by rememberSaveable { mutableStateOf<String?>(null) }

    val smartMixes = remember(onRepeatTracks, forgottenGemsTracks, deepCutsTracks) {
        listOf(
            SmartMixItem("On Repeat", "${onRepeatTracks.size} tracks", "Your most played tracks", Icons.Filled.Repeat, onRepeatTracks),
            SmartMixItem("Forgotten Gems", "${forgottenGemsTracks.size} tracks", "Favorites not played in 30d", Icons.Filled.Star, forgottenGemsTracks),
            SmartMixItem("Deep Cuts", "${deepCutsTracks.size} tracks", "Unplayed tracks in your library", Icons.Filled.Shuffle, deepCutsTracks),
        )
    }
    val selectedMix = remember(smartMixes, selectedMixTitle) {
        smartMixes.firstOrNull { it.title == selectedMixTitle }
    }

    var renameTargetId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleteTargetId by rememberSaveable { mutableStateOf<Long?>(null) }
    val renameTarget = remember(playlists, renameTargetId) { playlists.firstOrNull { it.id == renameTargetId } }
    val deleteTarget = remember(playlists, deleteTargetId) { playlists.firstOrNull { it.id == deleteTargetId } }

    // Rule-based presets: the TrackDao queries are the playlist, nothing is stored.
    val smartPresets = remember { smartPlaylists(container) }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(modifier = Modifier.widthIn(max = 960.dp).fillMaxSize()) {
        // Pinned smart playlist: a live view over the liked flag, not a real
        // playlist row — server stars (Navidrome etc.) appear and disappear here
        // through sync without any import step.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenLiked)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Favorite, null, tint = MaterialTheme.colorScheme.primary)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("Liked Songs", maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (likedCount == 1) "1 song" else "$likedCount songs",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Text(
            "Smart Mixes",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(bottom = 12.dp),
        ) {
            items(smartMixes, key = { it.title }) { mix ->
                androidx.compose.material3.Card(
                    colors = androidx.compose.material3.CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .width(140.dp)
                        .clickable { selectedMixTitle = mix.title },
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    mix.icon,
                                    null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (mix.tracks.isNotEmpty()) {
                                IconButton(
                                    onClick = { container.player.playNow(mix.tracks.map { it.toTrack() }) },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        Icons.Filled.PlayArrow,
                                        "Play ${mix.title}",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            mix.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            mix.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(bottom = 88.dp),
        ) {
            if (playlists.isEmpty()) {
                // Full-viewport item: smart rows on top, the empty message
                // centered in the space below — as it was before the Smart
                // section moved into this list.
                item(key = "smart-empty") {
                    Column(Modifier.fillParentMaxSize()) {
                        SmartSection(smartPresets, onOpenSmart)
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("No playlists yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Tap + to create one, then long-press any song to add it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            } else {
                item(key = "smart") {
                    SmartSection(smartPresets, onOpenSmart)
                }
                items(playlists, key = { it.id }) { p ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpen(p.id) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        PlaylistCover(container, p.id, p.coverPath, 56.dp, MaterialTheme.shapes.small)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (p.trackCount == 1) "1 song" else "${p.trackCount} songs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { renameTargetId = p.id }) {
                            Icon(Icons.Filled.Edit, "Rename ${p.name}")
                        }
                        IconButton(onClick = { deleteTargetId = p.id }) {
                            Icon(Icons.Filled.Delete, "Delete ${p.name}")
                        }
                    }
                }
            }
        }
        }
    }

    if (selectedMix != null) {
        val mix = selectedMix
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { selectedMixTitle = null },
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(mix.title, style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "${mix.description} • ${mix.tracks.size} songs",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (mix.tracks.isNotEmpty()) {
                        Row {
                            IconButton(onClick = {
                                container.player.playNow(mix.tracks.map { it.toTrack() })
                                selectedMixTitle = null
                            }) {
                                Icon(Icons.Filled.PlayArrow, "Play all", tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = {
                                container.player.shuffleAll(mix.tracks.map { it.toTrack() })
                                selectedMixTitle = null
                            }) {
                                Icon(Icons.Filled.Shuffle, "Shuffle", tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (mix.tracks.isEmpty()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "No songs in this mix yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                    ) {
                        itemsIndexed(mix.tracks, key = { _, track -> track.id }) { index, track ->
                            val art by produceState<Any?>(null, track.id, track.albumKey, track.albumMediaId) {
                                value = resolveTrackArtModel(context, container, track)
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        container.player.playNow(mix.tracks.map { it.toTrack() }, index)
                                        selectedMixTitle = null
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                ) {
                                    if (art != null) {
                                        AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    }
                                }
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        track.artistName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    if (track.playCount > 0) "${track.playCount} plays" else "Unplayed",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { p ->
        NewPlaylistDialog(
            title = "Rename playlist",
            initialName = p.name,
            confirmLabel = "Rename",
            onCreate = { name ->
                renameTargetId = null
                if (name.isNotBlank()) scope.launch { container.library.renamePlaylist(p.id, name) }
            },
            onDismiss = { renameTargetId = null },
        )
    }

    deleteTarget?.let { p ->
        AlertDialog(
            onDismissRequest = { deleteTargetId = null },
            title = { Text("Delete \"${p.name}\"?") },
            text = { Text("This removes the playlist and its ${p.trackCount} songs from it. The songs themselves stay in your library.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTargetId = null
                    scope.launch {
                        // Drop the uploaded cover file along with the row.
                        container.library.playlist(p.id)?.coverPath?.let { File(it).delete() }
                        container.library.deletePlaylist(p.id)
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetId = null }) { Text("Cancel") }
            },
        )
    }
}

/** "Smart" header plus the five preset rows, shared by the list and the empty state. */
@Composable
private fun SmartSection(smartPresets: List<SmartPlaylist>, onOpenSmart: (String) -> Unit) {
    Text(
        "Smart",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    )
    smartPresets.forEach { preset ->
        SmartPlaylistRow(preset, onClick = { onOpenSmart(preset.id) })
    }
}

/** One preset row in the Playlists browser: same cover-placeholder style as Liked Songs. */
@Composable
private fun SmartPlaylistRow(preset: SmartPlaylist, onClick: () -> Unit) {
    val count by preset.count.collectAsStateWithLifecycle(initialValue = 0)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(preset.icon, null, tint = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(preset.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (count == 1) "1 track" else "$count tracks",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun NewPlaylistDialog(
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = "New playlist",
    initialName: String = "",
    confirmLabel: String = "Create",
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
        },
        confirmButton = { TextButton({ onCreate(name) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(container: AppContainer, playlistId: Long, onBack: () -> Unit = {}) {
    val player = container.player
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val feedback = LocalDownloadFeedback.current
    var name by remember(playlistId) { mutableStateOf("") }
    var coverPath by remember(playlistId) { mutableStateOf<String?>(null) }
    var trackCount by remember(playlistId) { mutableIntStateOf(0) }
    var tracks by remember(playlistId) { mutableStateOf(listOf<PlaylistTrackRow>()) }
    var coverMenu by remember { mutableStateOf(false) }

    suspend fun reload() {
        val playlist = container.library.playlist(playlistId)
        name = playlist?.name ?: "Playlist"
        coverPath = playlist?.coverPath
        tracks = container.library.playlistTracksWithRows(playlistId)
        trackCount = tracks.size
    }

    LaunchedEffect(playlistId) { reload() }

    // Per-track markers and a truthful header count, no full-library spinner.
    val downloadRows by container.library.observeDownloads()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadStatuses = remember(downloadRows) {
        downloadRows.associate {
            "${it.download.sourceId}:${it.download.trackServerId}" to it.download.status
        }
    }
    val downloadRowsByKey = remember(downloadRows) {
        downloadRows.associate {
            "${it.download.sourceId}:${it.download.trackServerId}" to it
        }
    }
    val serverTracks = remember(tracks) { tracks.filter { it.track.sourceId != "local" } }
    val offlineCount = remember(serverTracks, downloadStatuses) {
        serverTracks.count {
            it.track.path != null ||
                downloadStatuses["${it.track.sourceId}:${it.track.serverId}"] == DownloadStatus.DONE
        }
    }
    val pendingCount = remember(serverTracks, downloadStatuses) {
        serverTracks.count {
            val status = downloadStatuses["${it.track.sourceId}:${it.track.serverId}"]
            status == DownloadStatus.QUEUED || status == DownloadStatus.RUNNING
        }
    }
    val playlistDownloading = remember(serverTracks, downloadStatuses) {
        serverTracks.any {
            downloadStatuses["${it.track.sourceId}:${it.track.serverId}"] == DownloadStatus.RUNNING
        }
    }

    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val path = savePlaylistCover(context, playlistId, uri)
            if (path != null) container.library.setPlaylistCover(playlistId, path)
            reload()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        val missing = tracks.map { it.track }
                            .filter { it.sourceId != "local" && it.path == null }
                        enqueueWithFeedback(
                            missing, scope, container.library, container.prefs, context,
                            feedback.snackbar, feedback.navigateToQueue,
                        )
                    }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Download, "Download playlist")
                            if (playlistDownloading) {
                                CircularProgressIndicator(Modifier.size(16.dp))
                            }
                        }
                    }
                    IconButton(onClick = {
                        if (tracks.isNotEmpty()) player.playNow(tracks.map { it.track.toTrack() })
                    }) {
                        Icon(Icons.Filled.PlayArrow, "Play all", tint = MaterialTheme.colorScheme.primary)
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    PlaylistCover(container, playlistId, coverPath, 96.dp, MaterialTheme.shapes.large)
                    Column(Modifier.weight(1f).padding(start = 16.dp)) {
                        Text(
                            buildString {
                                append(if (trackCount == 1) "1 song" else "$trackCount songs")
                                if (serverTracks.isNotEmpty()) {
                                    append(" · $offlineCount offline")
                                    if (pendingCount > 0) append(" · $pendingCount queued")
                                }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (serverTracks.isNotEmpty() && (offlineCount > 0 || pendingCount > 0)) {
                            LinearProgressIndicator(
                                progress = { offlineCount.toFloat() / serverTracks.size },
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Box {
                            TextButton(onClick = { coverMenu = true }) {
                                Text(if (coverPath == null) "Add cover photo" else "Change cover")
                            }
                            DropdownMenu(expanded = coverMenu, onDismissRequest = { coverMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Choose photo…") },
                                    onClick = {
                                        coverMenu = false
                                        pickCover.launch("image/*")
                                    },
                                )
                                if (coverPath != null) {
                                    DropdownMenuItem(
                                        text = { Text("Remove photo") },
                                        onClick = {
                                            coverMenu = false
                                            scope.launch {
                                                val removedPath = coverPath
                                                if (removedPath != null) {
                                                    withContext(Dispatchers.IO) { File(removedPath).delete() }
                                                }
                                                container.library.setPlaylistCover(playlistId, null)
                                                reload()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (tracks.isEmpty()) {
                item {
                    Text(
                        "No songs yet — long-press songs in your library to add them here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            } else {
                itemsIndexed(tracks, key = { _, entry -> entry.row.id }) { index, entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    player.playNow(
                                        tracks.map { it.track.toTrack() },
                                        startIndex = index,
                                    )
                                }
                                .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(entry.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    entry.track.artistName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                formatDuration(entry.track.durationMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (entry.track.sourceId != "local") {
                            val downloaded = entry.track.path != null
                            val row = downloadRowsByKey[
                                "${entry.track.sourceId}:${entry.track.serverId}"
                            ]
                            Box(
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                DownloadStatusIcon(
                                    status = downloadStatuses[
                                        "${entry.track.sourceId}:${entry.track.serverId}"
                                    ],
                                    isDownloaded = downloaded,
                                    onDownload = if (!downloaded) {
                                        {
                                            enqueueWithFeedback(
                                                listOf(entry.track), scope, container.library, container.prefs,
                                                context, feedback.snackbar, feedback.navigateToQueue, priority = 1,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onCancel = if (row != null) {
                                        { scope.launch { container.library.cancelDownload(row.download, row.track) } }
                                    } else {
                                        null
                                    },
                                    onRetry = if (row != null) {
                                        { scope.launch { container.library.retryDownload(row.download, row.track) } }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                scope.launch {
                                    container.library.removeFromPlaylist(entry.row.id)
                                    reload()
                                }
                            },
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Icon(Icons.Filled.Close, "Remove")
                        }
                    }
                }
            }
        }
        }
    }
}

/**
 * Liked Songs: a live view over every track whose like flag is set — server
 * stars (Navidrome/Subsonic/Jellyfin/Emby) and locally liked tracks together.
 * Tapping a row plays the whole liked list from that point.
 */
@Composable
fun LikedSongsScreen(container: AppContainer, onArtistClick: (String) -> Unit = {}) {
    val player = container.player
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val feedback = LocalDownloadFeedback.current
    var liked by remember { mutableStateOf<List<TrackEntity>>(emptyList()) }
    LaunchedEffect(Unit) { liked = container.library.likedTracks() }

    // Running-download rows collected once at the list level, never per item.
    val downloadRows by container.library.observeDownloads()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadRowsByKey = remember(downloadRows) {
        downloadRows.associate {
            "${it.download.sourceId}:${it.download.trackServerId}" to it
        }
    }

    Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 960.dp).fillMaxSize()) {
        Text(
            "Liked Songs",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        )
        if (liked.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    Icons.Filled.Favorite,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "No liked songs yet",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    "Tap the heart on any song and it will show up here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                itemsIndexed(liked, key = { _, track -> track.id }) { index, track ->
                    val art by produceState<Any?>(null, track.id, track.albumKey, track.albumMediaId) {
                        value = resolveTrackArtModel(context, container, track)
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier
                                .weight(1f)
                                .clickable {
                                    player.playNow(liked.map { it.toTrack() }, index)
                                }
                                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(44.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                if (art != null) {
                                    AsyncImage(
                                        art,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(
                                    track.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (track.artistName.isNotBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .clickable(
                                                role = Role.Button,
                                                onClickLabel = "View artist",
                                            ) { onArtistClick(track.artistName) },
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(
                                            track.artistName,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        if (track.sourceId != "local") {
                            val downloaded = track.path != null
                            val row = downloadRowsByKey["${track.sourceId}:${track.serverId}"]
                            Box(
                                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                DownloadStatusIcon(
                                    status = row?.download?.status,
                                    isDownloaded = downloaded,
                                    onDownload = if (!downloaded) {
                                        {
                                            enqueueWithFeedback(
                                                listOf(track), scope, container.library, container.prefs,
                                                context, feedback.snackbar, feedback.navigateToQueue, priority = 1,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onCancel = if (row != null) {
                                        { scope.launch { container.library.cancelDownload(row.download, row.track) } }
                                    } else {
                                        null
                                    },
                                    onRetry = if (row != null) {
                                        { scope.launch { container.library.retryDownload(row.download, row.track) } }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                scope.launch {
                                    container.library.toggleStar(track)
                                    liked = container.library.likedTracks()
                                }
                            },
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Icon(
                                Icons.Filled.Favorite,
                                "Unlike ${track.title}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
        }
    }
}
