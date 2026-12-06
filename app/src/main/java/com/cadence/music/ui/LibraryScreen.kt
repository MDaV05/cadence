package com.cadence.music.ui

import android.app.Activity
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.paging.LoadState
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cadence.music.AppContainer
import com.cadence.music.data.DownloadStatusRow
import com.cadence.music.data.WriteConsentRequired
import com.cadence.music.data.db.ArtistTile
import com.cadence.music.data.db.TrackEntity
import com.cadence.music.data.downloads.DownloadStatus
import com.cadence.music.data.tags.artistCandidates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun windowWidthDp(): Dp {
    val density = LocalDensity.current
    val widthPx = LocalWindowInfo.current.containerSize.width
    return with(density) { widthPx.toDp() }
}

internal suspend fun resolveTrackArtModel(
    context: Context,
    container: AppContainer,
    track: TrackEntity,
    artVersion: Int = 0,
): Any? = withContext(Dispatchers.IO) {
    val url = container.artResolver.urlFor(track) ?: return@withContext null
    if (url.startsWith("file://")) {
        val mtime = File(url.removePrefix("file://")).lastModified()
        ImageRequest.Builder(context)
            .data(url)
            .memoryCacheKey("$url#$mtime#$artVersion")
            .build()
    } else {
        url
    }
}

@Composable
fun LibraryScreen(
    container: AppContainer,
    initialTab: Int = 0,
    reselectTrigger: Long = 0L,
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    onOpenPlaylist: (Long) -> Unit = {},
    onOpenLiked: () -> Unit = {},
    onOpenSmart: (String) -> Unit = {},
) {
    val player = container.player

    // Seeded from the entry argument so a "Playlists" quick-tile visit can land on
    // tab 3; keyed like SettingsScreen's initialTab so a fresh entry re-seeds.
    var tab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab) }
    var showNewPlaylist by rememberSaveable { mutableStateOf(false) }
    val songsListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val albumsGridState = rememberLazyGridState()
    val artistsGridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(reselectTrigger) {
        if (reselectTrigger > 0L) {
            showNewPlaylist = false
            if (tab != 0) {
                tab = 0
            } else {
                if (songsListState.firstVisibleItemIndex > 20) {
                    songsListState.scrollToItem(20)
                }
                songsListState.animateScrollToItem(0)
            }
        }
    }

    Scaffold(
        floatingActionButton = {
            when (tab) {
                0 -> ExtendedFloatingActionButton(
                    onClick = {
                        scope.launch {
                            val all = withContext(Dispatchers.IO) { container.library.tracks().first() }
                            player.shuffleAll(all.map { it.toTrack() })
                        }
                    },
                    icon = { Icon(Icons.Filled.Shuffle, null) },
                    text = { Text("Shuffle all") },
                )
                3 -> FloatingActionButton(
                    onClick = { showNewPlaylist = true },
                ) { Icon(Icons.Filled.Add, "New playlist") }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {

            // Large header
            Text(
                "Library",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            )

            ScrollableTabRow(
                selectedTabIndex = tab,
                edgePadding = 16.dp,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                listOf("Songs", "Albums", "Artists", "Playlists").forEachIndexed { i, label ->
                    Tab(
                        selected = tab == i,
                        onClick = { tab = i },
                        text = { Text(label, style = MaterialTheme.typography.labelLarge) },
                    )
                }
            }

            SourceFilterBar(container = container)

            when (tab) {
                0 -> SongsTab(container, onArtistClick, onAlbumClick, player, songsListState)
                1 -> AlbumsTab(container, onAlbumClick, albumsGridState)
                2 -> ArtistsTab(container, onArtistClick, artistsGridState)
                3 -> PlaylistsContent(container, onOpen = onOpenPlaylist, onOpenLiked = onOpenLiked, onOpenSmart = onOpenSmart)
            }
        }
    }

    if (showNewPlaylist) {
        NewPlaylistDialog(
            onCreate = { name ->
                showNewPlaylist = false
                if (name.isNotBlank()) scope.launch { container.library.createPlaylist(name) }
            },
            onDismiss = { showNewPlaylist = false },
        )
    }
}

fun formatStreamTag(
    prefs: com.cadence.music.data.prefs.Prefs,
    sourceId: String,
    serverId: String,
): String {
    val typeName = sourceId.lowercase()
    val entryId = com.cadence.music.data.entryIdOf(serverId)
    val entry = entryId?.let { prefs.entry(it) }
    val customName = entry?.customName?.trim()?.ifBlank { null }
        ?: (if (sourceId == "telegram") entry?.user?.trim()?.takeIf { it != "Telegram Music" && it.isNotBlank() } else null)
    return if (prefs.showServerNameInStreamTag && customName != null) {
        "Stream ($customName/$typeName)"
    } else {
        "Stream ($typeName)"
    }
}

@OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
)
@Composable
fun TrackRow(
    container: AppContainer,
    track: TrackEntity,
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    downloadStatus: String? = null,
    downloadRow: DownloadStatusRow? = null,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    var artVersion by rememberSaveable(track.id) { mutableIntStateOf(0) }
    val art by produceState<Any?>(null, track.id, track.albumKey, track.albumMediaId, artVersion) {
        value = resolveTrackArtModel(context, container, track, artVersion)
    }
    var showSheet by rememberSaveable(track.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val feedback = LocalDownloadFeedback.current

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .combinedClickable(onClick = onClick, onLongClick = { showSheet = true })
                .padding(
                    start = 16.dp,
                    end = if (track.sourceId != "local") 4.dp else 16.dp,
                    top = 12.dp,
                    bottom = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = art,
                contentDescription = null,
                modifier = Modifier
                    .size(48.dp)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = when {
                    track.sourceId == "local" -> listOfNotNull(track.artistName.ifBlank { null }, "Local")
                    else -> listOfNotNull(track.artistName.ifBlank { null }, formatStreamTag(container.prefs, track.sourceId, track.serverId))
                }
                Text(
                    sub.joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                formatDuration(track.durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Server tracks always show their offline state, and the badge is the
        // tap target: queued/running cancels, failed retries — no long-press
        // needed for common work. Isolated outside combinedClickable so
        // mis-taps never wipe the playback queue via playNow.
        if (track.sourceId != "local") {
            val downloaded = track.path != null
            Box(
                modifier = Modifier
                    .padding(end = 4.dp)
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                DownloadStatusIcon(
                    status = downloadRow?.download?.status ?: downloadStatus,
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
                    onCancel = if (downloadRow != null) {
                        { scope.launch { container.library.cancelDownload(downloadRow.download, downloadRow.track) } }
                    } else {
                        null
                    },
                    onRetry = if (downloadRow != null) {
                        { scope.launch { container.library.retryDownload(downloadRow.download, downloadRow.track) } }
                    } else {
                        null
                    },
                )
            }
        }
    }

    if (showSheet) {
        TrackActionsSheet(
            container = container,
            track = track,
            onArtistClick = onArtistClick,
            onAlbumClick = onAlbumClick,
            onDismiss = { showSheet = false },
            onCoverUpdated = { artVersion++ },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TrackActionsSheet(
    container: AppContainer,
    track: TrackEntity,
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onCoverUpdated: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarScope = remember(context, lifecycleOwner) {
        (context.hostActivity() as? LifecycleOwner)?.lifecycleScope ?: lifecycleOwner.lifecycleScope
    }
    val feedback = LocalDownloadFeedback.current
    var showEdit by rememberSaveable(track.id) { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable(track.id) { mutableStateOf(false) }
    var sheetVisible by rememberSaveable(track.id) { mutableStateOf(true) }
    var pendingEdit by rememberSaveable(track.id, stateSaver = PendingEditSaver) {
        mutableStateOf<PendingEdit?>(null)
    }
    var pendingDelete by rememberSaveable(track.id) { mutableStateOf(false) }
    var showNew by rememberSaveable(track.id) { mutableStateOf(false) }

    // Featuring names beyond the primary artist that actually own a library
    // page. The raw tag is authoritative when present; blank counts as absent.
    val extraArtists by produceState<List<String>>(emptyList(), track.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val raw = track.artistRaw?.takeIf { it.isNotBlank() } ?: track.artistName
                val candidates = artistCandidates(raw).filter { !it.equals(track.artistName, true) }
                if (candidates.isEmpty()) emptyList()
                else container.library.artistsWithPages(candidates)
            }.getOrDefault(emptyList())
        }
    }

    fun showSnackbar(msg: String) {
        snackbarScope.launch { feedback.snackbar.showSnackbar(msg) }
    }

    fun close() {
        sheetVisible = false
        onDismiss()
    }

    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = container.library.setTrackCover(track.id, uri)
            if (ok) onCoverUpdated()
            showSnackbar(if (ok) "Cover updated" else "Couldn't set cover")
            close()
        }
    }

    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        scope.launch {
            if (result.resultCode == Activity.RESULT_OK) {
                try {
                    if (pendingDelete) {
                        val ok = container.library.deleteLocalFile(track)
                        showSnackbar(if (ok) "File deleted" else "Couldn't delete file")
                        close()
                    } else {
                        pendingEdit?.let { e ->
                            val ok = container.library.updateTrackMetadata(track.id, e.title, e.artist, e.album, e.genre)
                            showSnackbar(if (ok) "Metadata updated" else "Couldn't update metadata")
                            if (ok) {
                                showEdit = false
                                close()
                            }
                        }
                    }
                } catch (_: WriteConsentRequired) {
                    showSnackbar("Couldn't complete — permission denied")
                    if (pendingDelete) close()
                } finally {
                    pendingEdit = null
                    pendingDelete = false
                }
            } else {
                showSnackbar("Not changed — permission denied")
                if (pendingDelete) close()
                pendingEdit = null
                pendingDelete = false
            }
        }
    }

    fun saveEdit(t: String, a: String, al: String, g: String) {
        scope.launch {
            try {
                val ok = container.library.updateTrackMetadata(track.id, t, a, al, g)
                showSnackbar(if (ok) "Metadata updated" else "Couldn't update metadata")
                if (ok) {
                    showEdit = false
                    close()
                }
            } catch (e: WriteConsentRequired) {
                pendingEdit = PendingEdit(t, a, al, g)
                consentLauncher.launch(IntentSenderRequest.Builder(e.intentSender).build())
            }
        }
    }

    fun deleteLocal() {
        scope.launch {
            try {
                val ok = container.library.deleteLocalFile(track)
                showSnackbar(if (ok) "File deleted" else "Couldn't delete file")
                close()
            } catch (e: WriteConsentRequired) {
                pendingDelete = true
                consentLauncher.launch(IntentSenderRequest.Builder(e.intentSender).build())
            }
        }
    }

    if (sheetVisible) {
        val playlists by container.library.playlists()
            .collectAsStateWithLifecycle(initialValue = emptyList())
        // Live queue row for the sheet's track — the same source the row badge
        // reads, so the sheet's download item always reflects the real state
        // (even while the sheet is open).
        val downloadRows by container.library.observeDownloads()
            .collectAsStateWithLifecycle(initialValue = emptyList())
        ModalBottomSheet(onDismissRequest = { close() }) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                if (track.albumName.isNotBlank()) {
                    item(key = "go-album") {
                        ListItem(
                            headlineContent = { Text("Go to album: ${track.albumName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { Icon(Icons.Filled.Album, null) },
                            modifier = Modifier.clickable {
                                onAlbumClick(track.albumNorm)
                                close()
                            },
                        )
                    }
                }
                if (track.artistName.isNotBlank()) {
                    item(key = "go-artist") {
                        ListItem(
                            headlineContent = { Text("Go to artist: ${track.artistName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { Icon(Icons.Filled.Person, null) },
                            modifier = Modifier.clickable {
                                onArtistClick(track.artistName)
                                close()
                            },
                        )
                    }
                }
                items(extraArtists, key = { "extra:$it" }) { name ->
                    ListItem(
                        headlineContent = { Text("Go to artist: $name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("Featuring") },
                        leadingContent = { Icon(Icons.Filled.Person, null) },
                        modifier = Modifier.clickable {
                            onArtistClick(name)
                            close()
                        },
                    )
                }
                // Like toggle — syncs to the server for server-backed sources;
                // local/telegram/plex tracks keep the like on-device only.
                item(key = "like") {
                    ListItem(
                        headlineContent = { Text(if (track.starred) "Unlike" else "Like") },
                        leadingContent = {
                            Icon(
                                if (track.starred) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                null,
                                tint = if (track.starred) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        modifier = Modifier.clickable {
                            scope.launch {
                                container.library.toggleStar(track)
                                close()
                            }
                        },
                    )
                }
                if (track.sourceId != "local") {
                    item(key = "download") {
                        val downloadRow = downloadRows.firstOrNull {
                            it.download.sourceId == track.sourceId &&
                                it.download.trackServerId == track.serverId
                        }
                        when {
                            downloadRow != null && (
                                downloadRow.download.status == DownloadStatus.QUEUED ||
                                    downloadRow.download.status == DownloadStatus.RUNNING
                                ) ->
                                ListItem(
                                    headlineContent = { Text("Cancel download") },
                                    leadingContent = { Icon(Icons.Filled.Close, null) },
                                    modifier = Modifier.clickable {
                                        scope.launch {
                                            container.library.cancelDownload(downloadRow.download, track)
                                        }
                                        close()
                                    },
                                )
                            downloadRow != null && downloadRow.download.status == DownloadStatus.FAILED ->
                                ListItem(
                                    headlineContent = { Text("Retry download") },
                                    leadingContent = { Icon(Icons.Filled.Refresh, null) },
                                    modifier = Modifier.clickable {
                                        scope.launch {
                                            container.library.retryDownload(downloadRow.download, track)
                                        }
                                        close()
                                    },
                                )
                            downloadRow?.download?.status == DownloadStatus.DONE || track.path != null ->
                                ListItem(
                                    headlineContent = { Text("Remove download") },
                                    leadingContent = { Icon(Icons.Filled.Delete, null) },
                                    modifier = Modifier.clickable {
                                        scope.launch { container.library.removeDownloadForTrack(track) }
                                        close()
                                    },
                                )
                            else ->
                                ListItem(
                                    headlineContent = { Text("Keep offline") },
                                    leadingContent = { Icon(Icons.Filled.Download, null) },
                                    modifier = Modifier.clickable {
                                        enqueueWithFeedback(
                                            listOf(track), scope, container.library, container.prefs,
                                            context, feedback.snackbar, feedback.navigateToQueue, priority = 1,
                                        )
                                        close()
                                    },
                                )
                        }
                    }
                }
                if (track.sourceId == "local") {
                    item(key = "edit") {
                        ListItem(
                            headlineContent = { Text("Edit metadata") },
                            leadingContent = { Icon(Icons.Filled.Edit, null) },
                            modifier = Modifier.clickable {
                                sheetVisible = false
                                showEdit = true
                            },
                        )
                    }
                }
                item(key = "cover") {
                    ListItem(
                        headlineContent = { Text("Set custom cover") },
                        leadingContent = { Icon(Icons.Filled.AddPhotoAlternate, null) },
                        modifier = Modifier.clickable { coverPicker.launch("image/*") },
                    )
                }
                if (track.sourceId == "local") {
                    item(key = "delete") {
                        ListItem(
                            headlineContent = { Text("Delete file") },
                            leadingContent = { Icon(Icons.Filled.Delete, null) },
                            modifier = Modifier.clickable {
                                sheetVisible = false
                                showDeleteConfirm = true
                            },
                        )
                    }
                }
                item(key = "play-next") {
                    ListItem(
                        headlineContent = { Text("Play next") },
                        leadingContent = { Icon(Icons.Filled.SkipNext, null) },
                        modifier = Modifier.clickable {
                            container.player.playNext(track.toTrack())
                            close()
                        },
                    )
                }
                item(key = "add-queue") {
                    ListItem(
                        headlineContent = { Text("Add to queue") },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                        modifier = Modifier.clickable {
                            container.player.addToQueue(track.toTrack())
                            close()
                        },
                    )
                }
                item(key = "new-playlist") {
                    ListItem(
                        headlineContent = { Text("New playlist…") },
                        leadingContent = { Icon(Icons.Filled.Add, null) },
                        modifier = Modifier.clickable { showNew = true },
                    )
                }
                if (playlists.isNotEmpty()) {
                    item(key = "playlists-divider") {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                items(playlists, key = { "playlist:${it.id}" }) { p ->
                    ListItem(
                        headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            Text(if (p.trackCount == 1) "1 song" else "${p.trackCount} songs")
                        },
                        modifier = Modifier.clickable {
                            scope.launch {
                                container.library.addToPlaylist(p.id, track.id)
                                close()
                            }
                        },
                    )
                }
            }
        }
    }

    if (showNew) {
        NewPlaylistDialog(
            onCreate = { name ->
                showNew = false
                scope.launch {
                    val id = container.library.createPlaylist(name)
                    if (id > 0) container.library.addToPlaylist(id, track.id)
                    close()
                }
            },
            onDismiss = { showNew = false },
        )
    }

    if (showEdit) {
        EditMetadataDialog(
            container = container,
            track = track,
            onDismiss = { showEdit = false; onDismiss() },
            onSave = { t, a, al, g -> saveEdit(t, a, al, g) },
        )
    }
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false; onDismiss() },
            title = { Text("Delete from device?") },
            text = { Text("Removes the file and its library entry.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    deleteLocal()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false; onDismiss() }) { Text("Cancel") } },
        )
    }
}

private data class PendingEdit(val title: String, val artist: String, val album: String, val genre: String)

private val PendingEditSaver = listSaver<PendingEdit?, String>(
    save = { e -> if (e == null) emptyList() else listOf(e.title, e.artist, e.album, e.genre) },
    restore = { list -> if (list.size == 4) PendingEdit(list[0], list[1], list[2], list[3]) else null },
)

@Composable
private fun EditMetadataDialog(
    container: AppContainer,
    track: TrackEntity,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String) -> Unit,
) {
    var title by rememberSaveable(track.id) { mutableStateOf(track.title) }
    var artist by rememberSaveable(track.id) { mutableStateOf(track.artistName) }
    var album by rememberSaveable(track.id) { mutableStateOf(track.albumName) }
    var genre by rememberSaveable(track.id) { mutableStateOf("") }
    var genreLoaded by rememberSaveable(track.id) { mutableStateOf(false) }
    var showLyrics by rememberSaveable(track.id) { mutableStateOf(false) }
    // Genre lives only in the file (no DB column); read the current value once.
    LaunchedEffect(track.id) {
        if (genreLoaded) return@LaunchedEffect
        genre = withContext(Dispatchers.IO) {
            runCatching {
                val uri = track.path?.toUri() ?: return@runCatching ""
                container.library.readFileGenre(uri)
            }.getOrDefault("")
        }
        genreLoaded = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit metadata") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true)
                OutlinedTextField(artist, { artist = it }, label = { Text("Artist") }, singleLine = true)
                OutlinedTextField(album, { album = it }, label = { Text("Album") }, singleLine = true)
                OutlinedTextField(genre, { genre = it }, label = { Text("Genre") }, singleLine = true)
                TextButton(onClick = { showLyrics = true }) { Text("Edit lyrics") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title, artist, album, genre) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (showLyrics) {
        LyricsEditorDialog(
            container = container,
            track = track,
            onDismiss = { showLyrics = false },
        )
    }
}

@Composable
private fun LyricsEditorDialog(container: AppContainer, track: TrackEntity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarScope = remember(context, lifecycleOwner) {
        (context.hostActivity() as? LifecycleOwner)?.lifecycleScope ?: lifecycleOwner.lifecycleScope
    }
    val feedback = LocalDownloadFeedback.current
    var text by rememberSaveable(track.id) { mutableStateOf("") }
    var loaded by rememberSaveable(track.id) { mutableStateOf(false) }
    var loadFailed by rememberSaveable(track.id) { mutableStateOf(false) }
    LaunchedEffect(track.id) {
        if (loaded) return@LaunchedEffect
        runCatching {
            withContext(Dispatchers.IO) {
                container.database.lyricsDao().byTrackId(track.id)?.syncedLrc.orEmpty()
            }
        }.onSuccess {
            text = it
            loaded = true
            loadFailed = false
        }.onFailure { loadFailed = true }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Lyrics") },
        text = {
            OutlinedTextField(
                text, { text = it },
                label = {
                    Text(
                        when {
                            loaded -> "Plain text"
                            loadFailed -> "Couldn't load lyrics"
                            else -> "Loading…"
                        }
                    )
                },
                enabled = loaded,
                minLines = 6,
                maxLines = 12,
            )
        },
        confirmButton = {
            // Enabled only once the existing lyrics are in the field — tapping
            // Save mid-load would overwrite them with an empty string.
            TextButton(
                enabled = loaded,
                onClick = {
                    scope.launch {
                        container.library.saveUserLyrics(track.id, text)
                        snackbarScope.launch { feedback.snackbar.showSnackbar("Lyrics saved") }
                        onDismiss()
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun EmptyLibrary(granted: Boolean, deniedForever: Boolean, onGrant: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val title = when {
            deniedForever -> "Audio access is turned off"
            granted -> "No music found"
            else -> "Your library is empty"
        }
        val subtitle = when {
            deniedForever -> "Allow Cadence to read your music files in system settings, or connect a server in Settings."
            granted -> "No audio files were found on this device, or connect a server in Settings."
            else -> "Grant access to your music files, or connect a server in Settings."
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (!granted) {
            Button(onClick = onGrant, modifier = Modifier.padding(top = 16.dp)) {
                Text(if (deniedForever) "Open settings" else "Grant audio access")
            }
        }
    }
}

@Composable
private fun SongsTab(
    container: AppContainer,
    onArtistClick: (String) -> Unit,
    onAlbumClick: (String) -> Unit,
    player: com.cadence.music.playback.PlayerConnection,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var audioGranted by remember { mutableStateOf(isGranted(context, audioPermission())) }
    var audioAsked by rememberSaveable { mutableStateOf(false) }
    var deniedForever by rememberSaveable { mutableStateOf(false) }
    var notifAsked by rememberSaveable { mutableStateOf(false) }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun askNotifications() {
        val permission = notificationsPermission() ?: return
        if (!notifAsked && !isGranted(context, permission)) {
            notifAsked = true
            notifLauncher.launch(permission)
        }
    }

    val audioLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        audioGranted = granted
        if (!granted) {
            context.hostActivity()?.let { deniedForever = permanentlyDenied(it, audioPermission()) }
        } else {
            container.library.launchSync()
        }
        askNotifications()
    }

    // Ask once per session on first entry; never nag again until re-entry.
    LaunchedEffect(Unit) {
        when {
            audioGranted -> askNotifications()
            !audioAsked -> {
                audioAsked = true
                audioLauncher.launch(audioPermission())
            }
        }
    }

    // Return-from-Settings grants/denies must be reflected; remembered state goes stale.
    LifecycleResumeEffect(Unit) {
        audioGranted = isGranted(context, audioPermission())
        context.hostActivity()?.let {
            deniedForever = !audioGranted && permanentlyDenied(it, audioPermission())
        } ?: run { if (audioGranted) deniedForever = false }
        onPauseOrDispose { }
    }

    var sort by remember { mutableStateOf(container.prefs.songSort) }
    var ascending by remember { mutableStateOf(container.prefs.songSortAscending) }
    var sortMenu by rememberSaveable { mutableStateOf(false) }
    // cachedIn lives INSIDE remember: called inline during composition it would
    // return a new Flow instance every recomposition, restarting the pager
    // collection (and its refresh) in a loop — refresh would never settle.
    val pagingItems = remember(sort, ascending) {
        container.library.tracksPaged(sort, ascending).cachedIn(scope)
    }.collectAsLazyPagingItems()
    val songCount by container.library.observeTrackCount()
        .collectAsStateWithLifecycle(initialValue = 0)
    // Running-download keys collected once at the list level, never per item.
    val downloadRows by container.library.observeDownloads()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadRowsByKey = remember(downloadRows) {
        downloadRows.associate {
            "${it.download.sourceId}:${it.download.trackServerId}" to it
        }
    }

    // Empty gate on the mode-aware count + pager state (never on the initial 0
    // while still Loading — the spinner below covers that).
    if (songCount == 0 && pagingItems.loadState.refresh is LoadState.NotLoading) {
        EmptyLibrary(audioGranted, deniedForever) {
            if (!audioGranted) {
                if (deniedForever) openAppSettings(context) else audioLauncher.launch(audioPermission())
            }
        }
        return
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 960.dp).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$songCount song" + if (songCount == 1) "" else "s",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box {
                    val sortLabel = when (sort) {
                        com.cadence.music.data.prefs.Prefs.SongSort.TITLE -> "Title"
                        com.cadence.music.data.prefs.Prefs.SongSort.ARTIST -> "Artist"
                        com.cadence.music.data.prefs.Prefs.SongSort.ALBUM -> "Album"
                        com.cadence.music.data.prefs.Prefs.SongSort.DURATION -> "Duration"
                        com.cadence.music.data.prefs.Prefs.SongSort.RECENTLY_ADDED -> "Recently added"
                        com.cadence.music.data.prefs.Prefs.SongSort.RECENTLY_PLAYED -> "Recently played"
                        com.cadence.music.data.prefs.Prefs.SongSort.MOST_PLAYED -> "Most played"
                    }
                    TextButton(
                        onClick = { sortMenu = true },
                        modifier = Modifier.semantics(mergeDescendants = true) {
                            contentDescription =
                                "Sort by $sortLabel, ${if (ascending) "ascending" else "descending"}"
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(sortLabel, style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.size(4.dp))
                        Icon(
                            if (ascending) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        listOf(
                            com.cadence.music.data.prefs.Prefs.SongSort.TITLE to "Title",
                            com.cadence.music.data.prefs.Prefs.SongSort.ARTIST to "Artist",
                            com.cadence.music.data.prefs.Prefs.SongSort.ALBUM to "Album",
                            com.cadence.music.data.prefs.Prefs.SongSort.DURATION to "Duration",
                            com.cadence.music.data.prefs.Prefs.SongSort.RECENTLY_ADDED to "Recently added",
                            com.cadence.music.data.prefs.Prefs.SongSort.RECENTLY_PLAYED to "Recently played",
                            com.cadence.music.data.prefs.Prefs.SongSort.MOST_PLAYED to "Most played",
                        ).forEach { (s, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                leadingIcon = {
                                    if (s == sort) {
                                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                    } else {
                                        Spacer(Modifier.size(18.dp))
                                    }
                                },
                                onClick = {
                                    sort = s
                                    container.prefs.songSort = s
                                    sortMenu = false
                                },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Ascending") },
                            leadingIcon = {
                                if (ascending) {
                                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                } else {
                                    Spacer(Modifier.size(18.dp))
                                }
                            },
                            onClick = {
                                ascending = true
                                container.prefs.songSortAscending = true
                                sortMenu = false
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Descending") },
                            leadingIcon = {
                                if (!ascending) {
                                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                } else {
                                    Spacer(Modifier.size(18.dp))
                                }
                            },
                            onClick = {
                                ascending = false
                                container.prefs.songSortAscending = false
                                sortMenu = false
                            },
                        )
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(bottom = 88.dp),
            ) {
                items(
                    count = pagingItems.itemCount,
                    key = pagingItems.itemKey { it.id },
                ) { i ->
                    pagingItems[i]?.let { track ->
                        TrackRow(
                            container,
                            track,
                            onArtistClick,
                            onAlbumClick,
                            downloadRow = downloadRowsByKey["${track.sourceId}:${track.serverId}"],
                        ) { player.playNow(listOf(track.toTrack())) }
                    }
                }
                when (pagingItems.loadState.refresh) {
                    is LoadState.Loading -> if (pagingItems.itemCount == 0) {
                        item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        } }
                    }
                    is LoadState.Error -> if (pagingItems.itemCount == 0) {
                        item { Text(
                            "Couldn't load songs.",
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(32.dp),
                        ) }
                    }
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun AlbumsTab(
    container: AppContainer,
    onAlbumClick: (String) -> Unit,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val context = LocalContext.current
    val albums by container.library.albumGroups()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val coverTracks by container.library.observeAlbumCoverTracks()
        .collectAsStateWithLifecycle(initialValue = emptyMap())
    val screenWidth = windowWidthDp()
    val minCellSize = when {
        screenWidth >= 840.dp -> 168.dp
        screenWidth >= 600.dp -> 148.dp
        else -> 104.dp
    }
    val horizontalPad = if (screenWidth >= 600.dp) 20.dp else 12.dp

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minCellSize),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = 12.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(if (screenWidth >= 600.dp) 16.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(albums, key = { it.norm }) { album ->
            val coverTrack = coverTracks[album.norm]
            val art by produceState<Any?>(null, coverTrack?.id, coverTrack?.albumKey, coverTrack?.albumMediaId) {
                value = coverTrack?.let { resolveTrackArtModel(context, container, it) }
            }
            Column(Modifier.clickable { if (album.norm.isNotBlank()) onAlbumClick(album.norm) }) {
                AsyncImage(
                    model = art,
                    contentDescription = album.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                Text(
                    album.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Text(
                    album.artistName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ArtistsTab(
    container: AppContainer,
    onArtistClick: (String) -> Unit,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val tiles by container.library.artistTiles()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val screenWidth = windowWidthDp()
    val minCellSize = when {
        screenWidth >= 840.dp -> 156.dp
        screenWidth >= 600.dp -> 136.dp
        else -> 104.dp
    }
    val avatarSize = when {
        screenWidth >= 840.dp -> 116.dp
        screenWidth >= 600.dp -> 104.dp
        else -> 88.dp
    }
    val horizontalPad = if (screenWidth >= 600.dp) 24.dp else 16.dp

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minCellSize),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = 16.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(tiles, key = { it.name }) { tile ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onArtistClick(tile.name) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (tile.imageUrl == null) {
                    Box(
                        modifier = Modifier
                            .size(avatarSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tile.name.firstOrNull()?.uppercase() ?: "?",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                } else {
                    AsyncImage(
                        model = tile.imageUrl,
                        contentDescription = tile.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(avatarSize)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    )
                }
                Text(
                    text = tile.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

fun TrackEntity.toTrack() = com.cadence.music.data.source.Track(
    key = serverId,
    sourceId = sourceId,
    title = title,
    artist = artistName,
    album = albumName,
    albumKey = albumKey,
    durationMs = durationMs,
    localPath = path,
)


@Composable
fun SourceFilterBar(
    container: AppContainer,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val rawActiveSources by container.prefs.observeLibraryActiveSources()
        .collectAsStateWithLifecycle(initialValue = container.prefs.libraryActiveSources)
    val servers by container.prefs.observeServers()
        .collectAsStateWithLifecycle(initialValue = container.prefs.servers)
    val serverOfflineOnlyIds by container.prefs.observeServerOfflineOnlyIds()
        .collectAsStateWithLifecycle(initialValue = container.prefs.serverOfflineOnlyIds)

    val allSourceIds = remember(servers) {
        setOf("local") + servers.map { it.id }
    }
    val activeSources = remember(rawActiveSources, allSourceIds) {
        if (rawActiveSources.isEmpty()) allSourceIds else rawActiveSources
    }

    fun toggleSource(sourceId: String) {
        val isActive = sourceId in activeSources
        if (isActive) {
            // Guard: minimum 1 active source
            if (activeSources.size > 1) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val newActive = activeSources - sourceId
                container.prefs.libraryActiveSources = newActive
            }
        } else {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val newActive = activeSources + sourceId
            container.prefs.libraryActiveSources = if (newActive.containsAll(allSourceIds)) {
                emptySet()
            } else {
                newActive
            }
        }
    }

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "local") {
            val isLocalActive = "local" in activeSources
            SourceChip(
                selected = isLocalActive,
                onClick = { toggleSource("local") },
                label = { Text("Local") },
                leadingIcon = {
                    Icon(
                        Icons.Filled.Smartphone,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }

        items(servers, key = { it.id }) { entry ->
            val isServerActive = entry.id in activeSources
            val isOfflineOnly = entry.id in serverOfflineOnlyIds
            var showMenu by remember { mutableStateOf(false) }

            val displayName = remember(entry.customName, entry.type) {
                entry.customName?.ifBlank { null }
                    ?: entry.type.name.lowercase().replaceFirstChar { it.uppercase() }
            }

            Box {
                SourceChip(
                    selected = isServerActive,
                    onClick = { toggleSource(entry.id) },
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        showMenu = true
                    },
                    onLongClickLabel = "Configure Downloaded Only",
                    label = {
                        Text(
                            text = if (isOfflineOnly) "$displayName (Offline)" else displayName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    trailingIcon = if (isOfflineOnly) {
                        {
                            Icon(
                                Icons.Filled.Download,
                                contentDescription = "Downloaded Only",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else null,
                )

                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("All Content (Online + Offline)") },
                        onClick = {
                            container.prefs.serverOfflineOnlyIds = serverOfflineOnlyIds - entry.id
                            showMenu = false
                        },
                        leadingIcon = if (!isOfflineOnly) {
                            {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else null,
                    )
                    DropdownMenuItem(
                        text = { Text("Downloaded Only") },
                        onClick = {
                            container.prefs.serverOfflineOnlyIds = serverOfflineOnlyIds + entry.id
                            showMenu = false
                        },
                        leadingIcon = if (isOfflineOnly) {
                            {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else null,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SourceChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        animationSpec = tween(durationMillis = 200),
        label = "chipContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 200),
        label = "chipContent",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = tween(durationMillis = 200),
        label = "chipBorder",
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Checkbox,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = containerColor,
            contentColor = contentColor,
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .indication(interactionSource, ripple()),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                leadingIcon?.invoke()
                androidx.compose.material3.ProvideTextStyle(value = MaterialTheme.typography.labelLarge) {
                    label()
                }
                trailingIcon?.invoke()
            }
        }
    }
}
