package com.cadence.music.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.compose.AsyncImage
import com.cadence.music.AppContainer
import com.cadence.music.data.downloads.DownloadStatus
import com.cadence.music.data.metadata.SyncedLine
import com.cadence.music.ui.theme.findActivity
import com.cadence.music.ui.theme.nowPlayingBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    container: AppContainer,
    onBack: () -> Unit = {},
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
) {
    val player = container.player
    val state by player.state.collectAsStateWithLifecycle()
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    val sleepLeft by player.sleepRemainingMs.collectAsStateWithLifecycle()
    val sleepAtEnd by player.sleepAtTrackEnd.collectAsStateWithLifecycle()
    val queueSnapshot by player.queueItems.collectAsStateWithLifecycle()
    val queueIdx by player.queueIndexFlow.collectAsStateWithLifecycle()
    var showSleepDialog by remember { mutableStateOf(false) }
    var lyrics by remember { mutableStateOf<List<SyncedLine>>(emptyList()) }
    var unsynced by remember { mutableStateOf<String?>(null) }
    var showQueue by remember { mutableStateOf(false) }
    var showFullLyrics by remember { mutableStateOf(false) }

    val currentMediaId = state.mediaId.ifEmpty { null }
        ?: queueSnapshot.getOrNull(queueIdx)?.mediaId?.ifEmpty { null }
        ?: player.controller?.currentMediaItem?.mediaId?.ifEmpty { null }
    val outerScheme = MaterialTheme.colorScheme
    val outerBg = outerScheme.background
    val outerDark = outerBg.luminance() < 0.5f
    val skin = com.cadence.music.ui.theme.LocalSkin.current
    val skinLayout = skin.layout
    val turntable = skinLayout == com.cadence.music.ui.theme.SkinLayout.TURNTABLE
    val spotify = skinLayout == com.cadence.music.ui.theme.SkinLayout.SPOTIFY
    val apple = skinLayout == com.cadence.music.ui.theme.SkinLayout.APPLE

    val view = LocalView.current
    if (!view.isInEditMode) {
        DisposableEffect(view, showFullLyrics, outerDark) {
            val controllerInsets = view.context.findActivity()?.let {
                WindowCompat.getInsetsController(it.window, view)
            }
            // Keep status/nav bar icons light on the scrimmed artwork backdrop,
            // and flip back to outer theme polarity when FullLyrics or back exits.
            val lightBars = if (showFullLyrics) !outerDark else false
            controllerInsets?.isAppearanceLightStatusBars = lightBars
            controllerInsets?.isAppearanceLightNavigationBars = lightBars
            onDispose {
                controllerInsets?.isAppearanceLightStatusBars = !outerDark
                controllerInsets?.isAppearanceLightNavigationBars = !outerDark
            }
        }
    }

    // Ambient tint from the current album art — background gradient only.
    // Retain the prior accent while the next track's art loads so skips
    // cross-fade cleanly instead of flashing back to the skin default.
    val context = LocalContext.current
    val currentMediaItem = player.controller?.currentMediaItem
    val currentArtworkData = currentMediaItem
        ?.takeIf { it.mediaId.isEmpty() || it.mediaId == currentMediaId }
        ?.mediaMetadata?.artworkData
        ?: queueSnapshot.getOrNull(queueIdx)?.mediaMetadata?.artworkData
    var accent by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(currentMediaId, currentArtworkData?.size) {
        val mid = currentMediaId
        if (mid == null) {
            accent = nextAccentOnTrackChange(accent, hasArtSource = false, resolvedAccent = null)
            return@LaunchedEffect
        }
        val url: String? = withContext(Dispatchers.IO) {
            runCatching {
                container.database.trackDao().byServerId(mid)?.let { container.artResolver.urlFor(it) }
            }.getOrNull()
        }
        val artModel: Any? = url ?: currentArtworkData
        if (artModel == null) {
            accent = nextAccentOnTrackChange(accent, hasArtSource = false, resolvedAccent = null)
            return@LaunchedEffect
        }
        val result: coil.request.ImageResult? = runCatching {
            context.imageLoader.execute(
                coil.request.ImageRequest.Builder(context)
                    .data(artModel)
                    .allowHardware(false)
                    .size(128, 128)
                    .build()
            )
        }.getOrNull()
        val drawable = (result as? coil.request.SuccessResult)?.drawable
        val bitmap = drawable?.let { runCatching { it.toBitmap() }.getOrNull() }
        val color = bitmap?.let { bmp ->
            withContext(Dispatchers.Default) {
                runCatching {
                    val palette = Palette.from(bmp).generate()
                    Color(palette.getVibrantColor(palette.getDominantColor(skin.accentDark)))
                }.getOrNull()
            }
        }
        accent = nextAccentOnTrackChange(accent, hasArtSource = true, resolvedAccent = color)
    }

    val controller = player.controller
    DisposableEffect(controller) {
        if (controller == null) return@DisposableEffect onDispose {}
        val (p0, d0) = readPlayerTiming(controller)
        position = p0
        duration = d0
        val listener = object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val (p, d) = readPlayerTiming(controller)
                position = p
                duration = d
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val (p, d) = readPlayerTiming(controller)
                position = p
                duration = d
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                val (p, d) = readPlayerTiming(controller)
                position = p
                duration = d
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val (p, d) = readPlayerTiming(controller)
                position = p
                duration = d
            }
        }
        controller.addListener(listener)
        onDispose { controller.removeListener(listener) }
    }
    LaunchedEffect(currentMediaId, state.isPlaying, controller) {
        val (p0, d0) = readPlayerTiming(controller)
        position = p0
        duration = d0
        while (currentCoroutineContext().isActive && state.isPlaying) {
            delay(400)
            val (p, d) = readPlayerTiming(controller)
            position = p
            duration = d
        }
    }

    val lyricsKey = currentMediaId ?: "${state.title}|${state.artist}"
    LaunchedEffect(lyricsKey) {
        lyrics = emptyList(); unsynced = null
        if (currentMediaId == null && state.title.isBlank() && state.artist.isBlank()) return@LaunchedEffect
        // Read controller state here on the main thread — MediaController is
        // main-thread-only and the DB work below hops to IO.
        val mid = currentMediaId
        val durSec = player.controller?.duration
            ?.takeIf { it != C.TIME_UNSET && it > 0 }?.div(1000) ?: 0L
        val (fetched, raw) = withContext(Dispatchers.IO) {
            // Cached lyrics first; only hit LRCLIB on an unchecked track.
            val entity = mid?.let { container.database.trackDao().byServerId(mid) }
            val cached = entity?.let { container.database.lyricsDao().byTrackId(it.id) }
            when {
                cached != null && cached.syncedLrc.isNotEmpty() -> {
                    // Plain-text lyrics (user-typed or tag-less LRC) parse to
                    // nothing — keep the raw text for the static display path.
                    val parsed = com.cadence.music.data.metadata.LrcLib.parse(cached.syncedLrc)
                    if (parsed.isNotEmpty()) parsed to null
                    else emptyList<SyncedLine>() to cached.syncedLrc
                }
                cached != null -> emptyList<SyncedLine>() to null // checked previously: none available
                else -> {
                    // Server lyrics first — same order as the metadata worker.
                    // Going straight to LRCLIB would cache an empty/fuzzy row
                    // over the server's own text and suppress it forever.
                    val server = entity?.let {
                        runCatching { container.library.fetchServerLyrics(it) }.getOrNull()
                    }
                    if (server != null) {
                        container.database.lyricsDao().upsert(
                            com.cadence.music.data.db.LyricsEntity(
                                trackId = entity.id,
                                syncedLrc = server.first,
                            )
                        )
                        val parsed = com.cadence.music.data.metadata.LrcLib.parse(server.first)
                        if (parsed.isNotEmpty()) parsed to null
                        else emptyList<SyncedLine>() to server.first
                    } else {
                        val f = com.cadence.music.data.metadata.LrcLib.fetchBlocking(
                            state.artist, state.title, durSec,
                        )
                        if (entity != null) {
                            container.database.lyricsDao().upsert(
                                com.cadence.music.data.db.LyricsEntity(
                                    trackId = entity.id,
                                    syncedLrc = com.cadence.music.data.metadata.LrcLib.toLrcText(f),
                                )
                            )
                        }
                        f to null
                    }
                }
            }
        }
        lyrics = fetched; unsynced = raw
        if (fetched.isEmpty() && raw == null) showFullLyrics = false
    }

    val currentLine by remember(lyrics) {
        derivedStateOf {
            if (lyrics.isEmpty()) -1
            else lyrics.indexOfLast { it.timeMs <= position }.takeIf { it >= 0 } ?: -1
        }
    }

    // Swipe left/right (or up/down per Settings) to change track. Bound pages
    // to valid prev/current/next indices and defer scrollToPage until queueIdx
    // catches up so cover art never flashes or reveals blank edges.
    val gesture = container.prefs.trackGesture
    val horizontal = gesture != com.cadence.music.data.prefs.Prefs.TrackGesture.VERTICAL
    val wrap = state.repeatMode == Player.REPEAT_MODE_ALL && queueSnapshot.size > 1
    var displayIdx by remember { mutableIntStateOf(queueIdx) }
    var handlingSwipe by remember { mutableStateOf(false) }
    val safeDisplayIdx = if (queueSnapshot.isEmpty()) -1 else displayIdx.coerceIn(0, queueSnapshot.lastIndex)
    val prevIdx = when {
        safeDisplayIdx > 0 -> safeDisplayIdx - 1
        wrap -> queueSnapshot.lastIndex
        else -> null
    }
    val nextIdx = when {
        safeDisplayIdx in 0 until queueSnapshot.lastIndex -> safeDisplayIdx + 1
        wrap -> 0
        else -> null
    }
    val pages = remember(safeDisplayIdx, prevIdx, nextIdx) {
        buildList {
            prevIdx?.let { add(it) }
            if (safeDisplayIdx >= 0) add(safeDisplayIdx)
            nextIdx?.let { add(it) }
        }
    }
    val centerPage = if (prevIdx != null) 1 else 0
    val pagerState = rememberPagerState(
        initialPage = centerPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0)),
    ) { pages.size.coerceAtLeast(1) }

    val currentPages by rememberUpdatedState(pages)
    val currentCenterPage by rememberUpdatedState(centerPage)
    val currentQueueIdx by rememberUpdatedState(queueIdx)
    val currentWrap by rememberUpdatedState(wrap)
    val currentQueueSize by rememberUpdatedState(queueSnapshot.size)

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val cPage = currentCenterPage
            if (page != cPage && currentPages.size > 1) {
                handlingSwipe = true
                try {
                    val beforeIdx = currentQueueIdx
                    if (page < cPage) player.previous() else player.next()
                    withTimeoutOrNull(400L) {
                        snapshotFlow { currentQueueIdx }.first { it != beforeIdx }
                    }
                    val updatedIdx = currentQueueIdx
                    val hasPrev = updatedIdx > 0 || (currentWrap && currentQueueSize > 1)
                    val targetCenter = if (hasPrev && currentQueueSize > 0) 1 else 0
                    displayIdx = updatedIdx
                    pagerState.scrollToPage(targetCenter)
                } finally {
                    handlingSwipe = false
                }
            }
        }
    }
    LaunchedEffect(queueIdx, wrap, queueSnapshot.size) {
        if (!handlingSwipe && (displayIdx != queueIdx || pagerState.currentPage != centerPage)) {
            displayIdx = queueIdx
            val hasPrev = queueIdx > 0 || (wrap && queueSnapshot.size > 1)
            val targetCenter = if (hasPrev && queueSnapshot.isNotEmpty()) 1 else 0
            pagerState.scrollToPage(targetCenter)
        }
    }

    // The DB row for the playing track, resolved by mediaId (serverId). Retain
    // the previous row until the IO lookup finishes (clearing only when nothing
    // is playing) so action buttons do not disappear and jump on skip.
    var currentTrack by remember {
        mutableStateOf<com.cadence.music.data.db.TrackEntity?>(null)
    }
    LaunchedEffect(currentMediaId) {
        val mid = currentMediaId
        if (mid == null) {
            currentTrack = null
            return@LaunchedEffect
        }
        currentTrack = withContext(Dispatchers.IO) {
            container.database.trackDao().byServerId(mid)
        }
    }
    val activeTrack = currentTrack?.takeIf { it.serverId == currentMediaId }

    // Live queue rows so the download badge reflects the real state of the
    // playing track (queued/running/failed/done) instead of a one-shot flag.
    val downloadRows by container.library.observeDownloads()
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val animatedAccent by animateColorAsState(
        targetValue = accent ?: Color(skin.accentDark),
        animationSpec = tween(durationMillis = 250),
        label = "npBackdropAccent",
    )
    val npPalette = remember(skin, animatedAccent) { nowPlayingBackdrop(skin, animatedAccent) }

    MaterialTheme(colorScheme = npPalette.colorScheme) {
        val npPrimary = MaterialTheme.colorScheme.primary
        val onSeek: (Float) -> Unit = { fraction ->
            if (duration > 0L) {
                val targetMs = (fraction.coerceIn(0f, 1f) * duration).toLong()
                position = targetMs
                player.seekTo(targetMs)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(npPalette.gradientColors)),
        ) {
            Scaffold(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(
                                if (spotify || apple) Icons.Filled.KeyboardArrowDown else Icons.Filled.Close,
                                contentDescription = "Close player",
                            )
                        }
                        if (spotify) {
                            val topBarAlbum = activeTrack?.albumName?.takeIf { it.isNotBlank() }
                                ?: currentMediaItem?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
                                ?: currentTrack?.albumName?.takeIf { it.isNotBlank() }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    spotifySourceHeader(topBarAlbum),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                topBarAlbum?.let {
                                    Text(
                                        it,
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        } else if (apple) {
                            Box(
                                Modifier
                                    .width(36.dp)
                                    .height(5.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f))
                            )
                        }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (apple) {
                            var showMenu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { showMenu = true }) {
                                    Icon(
                                        Icons.Filled.MoreHoriz,
                                        "Options",
                                        Modifier.size(24.dp),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                DropdownMenu(
                                    expanded = showMenu,
                                    onDismissRequest = { showMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Sleep timer") },
                                        leadingIcon = { Icon(Icons.Filled.Bedtime, null) },
                                        onClick = { showMenu = false; showSleepDialog = true }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("View album") },
                                        leadingIcon = { Icon(Icons.Filled.Album, null) },
                                        enabled = activeTrack?.albumNorm?.isNotBlank() == true,
                                        onClick = {
                                            showMenu = false
                                            activeTrack?.albumNorm?.takeIf { it.isNotBlank() }?.let(onAlbumClick)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("View artist") },
                                        leadingIcon = { Icon(Icons.Filled.Person, null) },
                                        enabled = activeTrack?.artistName?.isNotBlank() == true,
                                        onClick = {
                                            showMenu = false
                                            activeTrack?.artistName?.let(onArtistClick)
                                        }
                                    )
                                }
                            }
                        } else if (spotify) {
                            Spacer(Modifier.size(48.dp))
                        } else {
                            IconButton(onClick = { showQueue = true }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.QueueMusic,
                                    "Queue",
                                    Modifier.size(22.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
        ) { padding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding),
            ) {
                val spotifyArtSize = spotifyCoverSize(maxWidth)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                        .navigationBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
        // Spotify balances the leftover height on both sides of the cover:
        // one weight here and one before the title row keeps the art
        // vertically centred instead of leaving a dead gap under it.
        if (spotify) Spacer(Modifier.weight(1f, fill = true))
        // Cover is a fixed-size box in a full-width pager page: without a
        // centering wrapper it hugs the page's start edge.
        val coverForPage: (Int) -> String? = { page ->
            pages.getOrNull(page)?.let { idx -> queueSnapshot.getOrNull(idx)?.mediaId?.ifEmpty { null } }
                ?: currentMediaId
        }
        val artworkDataForPage: (Int) -> ByteArray? = { page ->
            val pageItem = pages.getOrNull(page)?.let { idx -> queueSnapshot.getOrNull(idx) }
            pageItem?.mediaMetadata?.artworkData
                ?: currentArtworkData?.takeIf { coverForPage(page) == currentMediaId }
        }
        if (horizontal) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = pages.size > 1,
                modifier = Modifier.fillMaxWidth(),
            ) { page ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    NpCover(
                        container = container,
                        mediaId = coverForPage(page),
                        layout = skinLayout,
                        playing = state.isPlaying,
                        spotifySize = spotifyArtSize,
                        fallbackArtworkData = artworkDataForPage(page),
                    )
                }
            }
        } else {
            val blockParentVerticalScroll = remember {
                object : NestedScrollConnection {
                    override fun onPostScroll(
                        consumed: Offset,
                        available: Offset,
                        source: NestedScrollSource,
                    ): Offset = Offset(0f, available.y)

                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                        Velocity(0f, available.y)
                }
            }
            val verticalPagerHeight = if (spotify) maxOf(320.dp, spotifyArtSize) else 320.dp
            VerticalPager(
                state = pagerState,
                userScrollEnabled = pages.size > 1,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(verticalPagerHeight)
                    .then(if (pages.size > 1) Modifier.nestedScroll(blockParentVerticalScroll) else Modifier),
            ) { page ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    NpCover(
                        container = container,
                        mediaId = coverForPage(page),
                        layout = skinLayout,
                        playing = state.isPlaying,
                        spotifySize = spotifyArtSize,
                        fallbackArtworkData = artworkDataForPage(page),
                    )
                }
            }
        }
            val track = currentTrack
            val trackArtist = activeTrack?.artistName?.takeIf { it.isNotBlank() }
            val scope = rememberCoroutineScope()
            val starred = (activeTrack ?: currentTrack)?.starred == true
            val feedback = LocalDownloadFeedback.current
            val toggleStar: () -> Unit = {
                val t = activeTrack
                if (t != null) {
                    scope.launch {
                        container.library.toggleStar(t)
                        val updated = withContext(Dispatchers.IO) {
                            container.database.trackDao().byId(t.id)
                        }
                        // Compare against the live id: a skip may have happened
                        // while the star write and re-query were in flight.
                        if (updated != null && player.state.value.mediaId == updated.serverId) {
                            currentTrack = updated
                        }
                    }
                }
            }

            if (spotify) {
                Spacer(Modifier.weight(1f, fill = true))
                // Spotify Title Row: Title & Artist on left, Heart on right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.title.ifEmpty { "Nothing playing" },
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ClickableArtistLabel(
                            text = trackArtist ?: state.artist,
                            enabled = activeTrack?.artistName?.isNotBlank() == true,
                            style = MaterialTheme.typography.bodyMedium,
                            onClick = { activeTrack?.artistName?.takeIf { it.isNotBlank() }?.let(onArtistClick) },
                        )
                    }
                    IconButton(
                        onClick = toggleStar,
                        enabled = activeTrack != null,
                        modifier = Modifier.semantics {
                            stateDescription = if (starred) "Liked" else "Not liked"
                        },
                    ) {
                        Icon(
                            if (starred) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            if (starred) "Unlike" else "Like",
                            Modifier.size(24.dp),
                            tint = when {
                                activeTrack == null -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                                starred -> npPrimary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                SeekBar(
                    value = if (duration > 0) position.toFloat() / duration else 0f,
                    onSeekFinished = onSeek,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatDuration(position), style = MaterialTheme.typography.bodySmall)
                    Text(formatDuration(duration), style = MaterialTheme.typography.bodySmall)
                }

                // Spotify Transport Row
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShuffleButton(
                        active = state.shuffle,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { player.toggleShuffle() },
                    )
                    IconButton(onClick = { player.previous() }) {
                        Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp))
                    }
                    Box(
                        Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface)
                            .semantics { stateDescription = if (state.isPlaying) "Playing" else "Paused" }
                            .clickable(
                                role = Role.Button,
                                onClickLabel = if (state.isPlaying) "Pause" else "Play",
                                onClick = { player.togglePlayPause() },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (state.isPlaying) "Pause" else "Play",
                            Modifier.size(32.dp),
                            tint = MaterialTheme.colorScheme.surface,
                        )
                    }
                    IconButton(onClick = { player.next() }) {
                        Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp))
                    }
                    RepeatButton(
                        repeatMode = state.repeatMode,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { player.cycleRepeat() },
                    )
                }

                // Spotify bottom utilities
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SleepButton(
                        sleepLeft = sleepLeft,
                        sleepAtEnd = sleepAtEnd,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { showSleepDialog = true },
                    )
                    if (lyrics.isNotEmpty() || unsynced != null) {
                        TextButton(
                            onClick = { showFullLyrics = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) { Text("Lyrics") }
                    }
                    IconButton(onClick = { showQueue = true }) {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic, "Queue", Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (apple) {
                Spacer(Modifier.weight(1f, fill = true))
                // Apple Music Title Row: Left-aligned bold title + artist, Star favorite on right
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            state.title.ifEmpty { "Nothing playing" },
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.5).sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        ClickableArtistLabel(
                            text = trackArtist ?: state.artist,
                            enabled = activeTrack?.artistName?.isNotBlank() == true,
                            style = MaterialTheme.typography.bodyLarge,
                            onClick = { activeTrack?.artistName?.takeIf { it.isNotBlank() }?.let(onArtistClick) },
                        )
                    }
                    IconButton(
                        onClick = toggleStar,
                        enabled = activeTrack != null,
                        modifier = Modifier.semantics {
                            stateDescription = if (starred) "Favorited" else "Not favorited"
                        },
                    ) {
                        Icon(
                            if (starred) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            if (starred) "Unfavorite" else "Favorite",
                            Modifier.size(26.dp),
                            tint = when {
                                activeTrack == null -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                                starred -> npPrimary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                SeekBar(
                    value = if (duration > 0) position.toFloat() / duration else 0f,
                    onSeekFinished = onSeek,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        formatDuration(position),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val remaining = (duration - position).coerceAtLeast(0L)
                    Text(
                        "-${formatDuration(remaining)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Apple Music Transport Row
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShuffleButton(
                        active = state.shuffle,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        iconSize = 24.dp,
                        onClick = { player.toggleShuffle() },
                    )
                    IconButton(onClick = { player.previous() }) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            "Previous",
                            Modifier.size(42.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(
                        onClick = { player.togglePlayPause() },
                        modifier = Modifier
                            .size(64.dp)
                            .semantics { stateDescription = if (state.isPlaying) "Playing" else "Paused" },
                    ) {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (state.isPlaying) "Pause" else "Play",
                            Modifier.size(54.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = { player.next() }) {
                        Icon(
                            Icons.Filled.SkipNext,
                            "Next",
                            Modifier.size(42.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    RepeatButton(
                        repeatMode = state.repeatMode,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        iconSize = 24.dp,
                        onClick = { player.cycleRepeat() },
                    )
                }

                // Apple Music In-Player Volume Slider (synced with hardware keys)
                val audioManager = remember(context) {
                    context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                }
                var currentVol by remember {
                    mutableIntStateOf(runCatching { audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0))
                }
                val maxVol = remember {
                    runCatching { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(15)
                }
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(context, audioManager, lifecycleOwner) {
                    val refreshVolume = {
                        currentVol = runCatching {
                            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        }.getOrDefault(currentVol)
                    }
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(ctx: Context?, intent: Intent?) {
                            val stream = intent?.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) ?: -1
                            if (stream == -1 || stream == AudioManager.STREAM_MUSIC) {
                                refreshVolume()
                            }
                        }
                    }
                    ContextCompat.registerReceiver(
                        context,
                        receiver,
                        IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                        ContextCompat.RECEIVER_EXPORTED,
                    )
                    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                        override fun onChange(selfChange: Boolean) {
                            refreshVolume()
                        }
                    }
                    runCatching {
                        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
                    }
                    val lifecycleObserver = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) refreshVolume()
                    }
                    lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
                    onDispose {
                        runCatching { context.unregisterReceiver(receiver) }
                        runCatching { context.contentResolver.unregisterContentObserver(observer) }
                        lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.VolumeDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Slider(
                        value = if (maxVol > 0) (currentVol.toFloat() / maxVol).coerceIn(0f, 1f) else 0f,
                        onValueChange = { fraction ->
                            val target = (fraction * maxVol).roundToInt().coerceIn(0, maxVol)
                            currentVol = target
                            runCatching { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0) }
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.onSurface,
                            activeTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                            inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp)
                            .semantics {
                                contentDescription = "Volume"
                                val pct = if (maxVol > 0) ((currentVol.toFloat() / maxVol) * 100f).roundToInt() else 0
                                stateDescription = "$pct%"
                            },
                    )
                    Icon(
                        Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }

                // Apple Music Bottom Utilities (>= 48dp touch targets)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val hasLyrics = lyrics.isNotEmpty() || unsynced != null
                    IconButton(
                        onClick = { if (hasLyrics) showFullLyrics = true },
                        enabled = hasLyrics,
                        modifier = Modifier
                            .size(48.dp)
                            .then(
                                if (showFullLyrics) Modifier.background(npPrimary.copy(alpha = 0.25f), CircleShape)
                                else Modifier
                            )
                            .semantics { stateDescription = if (showFullLyrics) "Open" else "Closed" },
                    ) {
                        Icon(
                            Icons.Filled.FormatQuote,
                            "Lyrics",
                            Modifier.size(24.dp),
                            tint = if (hasLyrics) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f),
                        )
                    }

                    SleepButton(
                        sleepLeft = sleepLeft,
                        sleepAtEnd = sleepAtEnd,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(48.dp),
                        onClick = { showSleepDialog = true },
                    )

                    IconButton(
                        onClick = { showQueue = true },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.QueueMusic,
                            "Queue",
                            Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Text(
                    state.title.ifEmpty { "Nothing playing" },
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 24.dp),
                )
                val displayAlbum = activeTrack?.albumName?.takeIf { it.isNotBlank() }
                    ?: currentMediaItem?.mediaMetadata?.albumTitle?.toString()?.takeIf { it.isNotBlank() }
                    ?: track?.albumName?.takeIf { it.isNotBlank() }
                val canOpenAlbum = activeTrack?.albumNorm?.isNotBlank() == true
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .defaultMinSize(minWidth = 48.dp)
                        .then(
                            if (canOpenAlbum) {
                                Modifier.clickable(
                                    role = Role.Button,
                                    onClickLabel = "View album",
                                ) { activeTrack?.albumNorm?.let(onAlbumClick) }
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (displayAlbum != null) {
                        Text(
                            displayAlbum,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                ClickableArtistLabel(
                    text = trackArtist ?: state.artist,
                    enabled = activeTrack?.artistName?.isNotBlank() == true,
                    style = MaterialTheme.typography.bodyMedium,
                    centered = true,
                    onClick = { activeTrack?.artistName?.takeIf { it.isNotBlank() }?.let(onArtistClick) },
                )

                Spacer(Modifier.weight(1f, fill = true))

                SeekBar(
                    value = if (duration > 0) position.toFloat() / duration else 0f,
                    onSeekFinished = onSeek,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatDuration(position), style = MaterialTheme.typography.bodySmall)
                    Text(formatDuration(duration), style = MaterialTheme.typography.bodySmall)
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = toggleStar,
                        enabled = activeTrack != null,
                        modifier = Modifier.semantics {
                            stateDescription = if (starred) "Liked" else "Not liked"
                        },
                    ) {
                        Icon(
                            if (starred) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            if (starred) "Unlike" else "Like",
                            Modifier.size(22.dp),
                            tint = when {
                                activeTrack == null -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                                starred -> npPrimary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Spacer(Modifier.size(20.dp))
                    // Real download state for the playing track — same
                    // badge and tap semantics as every track row.
                    val downloadTrack = track
                    if (downloadTrack != null && downloadTrack.sourceId != "local") {
                        val downloadRow = downloadRows.firstOrNull {
                            it.download.sourceId == downloadTrack.sourceId &&
                                it.download.trackServerId == downloadTrack.serverId
                        }
                        val dlStatus = downloadRow?.download?.status
                        val downloaded = downloadTrack.path != null
                        val dlInteractive = !downloaded ||
                            dlStatus == DownloadStatus.RUNNING ||
                            dlStatus == DownloadStatus.QUEUED ||
                            dlStatus == DownloadStatus.FAILED
                        DownloadStatusIcon(
                            status = dlStatus,
                            isDownloaded = downloaded,
                            onDownload = if (!downloaded && activeTrack != null) {
                                {
                                    enqueueWithFeedback(
                                        listOf(activeTrack), scope, container.library, container.prefs,
                                        context, feedback.snackbar, feedback.navigateToQueue, priority = 1,
                                    )
                                }
                            } else {
                                null
                            },
                            onCancel = if (downloadRow != null && activeTrack != null) {
                                { scope.launch { container.library.cancelDownload(downloadRow.download, activeTrack) } }
                            } else {
                                null
                            },
                            onRetry = if (downloadRow != null && activeTrack != null) {
                                { scope.launch { container.library.retryDownload(downloadRow.download, activeTrack) } }
                            } else {
                                null
                            },
                            modifier = if (dlInteractive) {
                                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                            } else {
                                Modifier
                            },
                        )
                        Spacer(Modifier.size(20.dp))
                    }
                    ShuffleButton(
                        active = state.shuffle,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { player.toggleShuffle() },
                    )
                    Spacer(Modifier.size(20.dp))
                    RepeatButton(
                        repeatMode = state.repeatMode,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { player.cycleRepeat() },
                    )
                    Spacer(Modifier.size(20.dp))
                    SleepButton(
                        sleepLeft = sleepLeft,
                        sleepAtEnd = sleepAtEnd,
                        activeTint = npPrimary,
                        inactiveTint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { showSleepDialog = true },
                    )
                    sleepLeft?.let {
                        Spacer(Modifier.size(6.dp))
                        Text(
                            formatDuration(it),
                            style = MaterialTheme.typography.labelMedium,
                            color = npPrimary,
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { player.previous() }) {
                        Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp))
                    }
                    Spacer(Modifier.size(16.dp))
                    if (turntable) {
                        Box(
                            Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(npPrimary)
                                .semantics { stateDescription = if (state.isPlaying) "Playing" else "Paused" }
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = if (state.isPlaying) "Pause" else "Play",
                                    onClick = { player.togglePlayPause() },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (state.isPlaying) "Pause" else "Play",
                                Modifier.size(32.dp),
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    } else {
                        IconButton(
                            onClick = { player.togglePlayPause() },
                            modifier = Modifier
                                .size(56.dp)
                                .semantics { stateDescription = if (state.isPlaying) "Playing" else "Paused" },
                        ) {
                            Icon(
                                if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (state.isPlaying) "Pause" else "Play",
                                Modifier.size(48.dp),
                                tint = npPrimary,
                            )
                        }
                    }
                    Spacer(Modifier.size(16.dp))
                    IconButton(onClick = { player.next() }) {
                        Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp))
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (lyrics.isNotEmpty() || unsynced != null) {
                        TextButton(
                            onClick = { showFullLyrics = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) { Text("Lyrics") }
                    }
                    if (!turntable) {
                        TextButton(
                            onClick = { showQueue = true },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.QueueMusic, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text("Queue")
                        }
                    }
                }
            }

            // Current lyric line preview under transport — fixed minimum slot
            // height with single-line ellipsis so lyrics never shift transport.
            val unsyncedText = unsynced
            if (!spotify && !apple) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!showQueue && lyrics.isNotEmpty() && currentLine >= 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                lyrics[currentLine].text,
                                style = MaterialTheme.typography.bodyLarge,
                                color = npPrimary,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            TextButton(
                                onClick = { showFullLyrics = true },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("Full screen", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    } else if (!showQueue && unsyncedText != null) {
                        // Unsynced static block: no per-line timing, plain styling.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                unsyncedText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            TextButton(
                                onClick = { showFullLyrics = true },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("Full screen", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    } else if (!showQueue && lyrics.isNotEmpty()) {
                        Text(
                            "Lyrics available",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
                }
            }
        }
    }
}

    if (showQueue) {
        ModalBottomSheet(
            onDismissRequest = { showQueue = false },
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Text(
                "Up next",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            var queueQuery by remember { mutableStateOf("") }
            OutlinedTextField(
                queueQuery,
                { queueQuery = it },
                label = { Text("Search queue") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            )
            val q = queueSnapshot
            val slotKeys = remember(q) { queueSlotKeys(q.map { it.mediaId }) }
            // Visible entries keep their original queue index for jump/remove/move.
            val visible: List<Int> = remember(q, queueQuery) {
                if (queueQuery.isBlank()) q.indices.toList()
                else q.indices.filter { i ->
                    q[i].mediaMetadata.title?.toString()?.contains(queueQuery, true) == true ||
                        q[i].mediaMetadata.artist?.toString()?.contains(queueQuery, true) == true
                }
            }
            val density = LocalDensity.current
            var rowHeightPx by remember { mutableFloatStateOf(with(density) { 72.dp.toPx() }) }
            var dragIndex by remember { mutableStateOf<Int?>(null) }
            var dragOffset by remember { mutableFloatStateOf(0f) }

            LaunchedEffect(queueQuery) {
                dragIndex = null
                dragOffset = 0f
            }
            LaunchedEffect(q.size) {
                if (dragIndex != null && dragIndex !in q.indices) {
                    dragIndex = null
                    dragOffset = 0f
                }
            }

            LazyColumn(Modifier.padding(bottom = 32.dp)) {
                itemsIndexed(visible, key = { _, original -> slotKeys[original] }) { _, originalIndex ->
                    val item = q[originalIndex]
                    val dragging = dragIndex == originalIndex
                    val liveOriginalIndex by rememberUpdatedState(originalIndex)
                    val liveVisible by rememberUpdatedState(visible)
                    val visPos = visible.indexOf(originalIndex)
                    val moveUpTarget = if (visPos > 0) visible[visPos - 1] else null
                    val moveDownTarget = if (visPos in 0 until visible.lastIndex) visible[visPos + 1] else null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 72.dp)
                            .onSizeChanged { if (it.height > 0) rowHeightPx = it.height.toFloat() }
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer { translationY = if (dragging) dragOffset else 0f }
                            .semantics {
                                val actions = mutableListOf<CustomAccessibilityAction>()
                                if (moveUpTarget != null) {
                                    actions += CustomAccessibilityAction("Move up") {
                                        player.moveQueueItem(originalIndex, moveUpTarget)
                                        true
                                    }
                                }
                                if (moveDownTarget != null) {
                                    actions += CustomAccessibilityAction("Move down") {
                                        player.moveQueueItem(originalIndex, moveDownTarget)
                                        true
                                    }
                                }
                                if (actions.isNotEmpty()) customActions = actions
                            }
                            .pointerInput(Unit) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { dragIndex = liveOriginalIndex },
                                    onDrag = { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        val current = dragIndex ?: return@detectDragGesturesAfterLongPress
                                        val vis = liveVisible
                                        val curVis = vis.indexOf(current)
                                        if (curVis < 0 || rowHeightPx <= 0f) return@detectDragGesturesAfterLongPress
                                        val moved = (dragOffset / rowHeightPx).roundToInt()
                                        val targetVis = (curVis + moved).coerceIn(0, vis.lastIndex)
                                        val target = vis[targetVis]
                                        if (target != current) {
                                            player.moveQueueItem(current, target)
                                            dragOffset -= (targetVis - curVis) * rowHeightPx
                                            dragIndex = target
                                        }
                                    },
                                    onDragEnd = { dragIndex = null; dragOffset = 0f },
                                    onDragCancel = { dragIndex = null; dragOffset = 0f },
                                )
                            }
                            .clickable { player.jumpTo(originalIndex); showQueue = false }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrackArt(
                            container,
                            item.mediaId.ifEmpty { null },
                            Modifier.size(44.dp).clip(MaterialTheme.shapes.extraSmall),
                            fallbackArtworkData = item.mediaMetadata.artworkData,
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                item.mediaMetadata.title?.toString() ?: "",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (originalIndex == queueIdx) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                            )
                            val artist = item.mediaMetadata.artist?.toString().orEmpty()
                            if (artist.isNotBlank()) {
                                Text(
                                    artist,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        IconButton(onClick = { player.removeFromQueue(originalIndex) }) {
                            Icon(Icons.Filled.Close, "Remove from queue", Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showFullLyrics && (lyrics.isNotEmpty() || unsynced != null)) {
        BackHandler { showFullLyrics = false }
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(currentLine) {
            if (currentLine >= 0) {
                // Keep the active line vertically centered (leaving 2 context lines above)
                val target = maxOf(0, currentLine - 2)
                listState.animateScrollToItem(target)
            }
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(outerBg)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        state.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        state.artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { showFullLyrics = false }) {
                    Icon(Icons.Filled.Close, "Close lyrics")
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 24.dp, vertical = 48.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (lyrics.isEmpty()) {
                    unsynced?.let { raw ->
                        item {
                            Text(
                                raw,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            )
                        }
                    }
                }
                itemsIndexed(
                    lyrics,
                    key = { index, line -> "${index}_${line.timeMs}" },
                ) { i, line ->
                    val isActive = i == currentLine
                    val textColor by androidx.compose.animation.animateColorAsState(
                        targetValue = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        label = "lyricTextColor",
                    )
                    Text(
                        text = line.text,
                        style = if (isActive) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        color = textColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f) else Color.Transparent)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .clickable {
                                position = line.timeMs
                                player.seekTo(line.timeMs)
                            },
                    )
                }
            }
        }
    }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("Sleep timer") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    listOf(5, 10, 15, 30, 45, 60).forEach { minutes ->
                        TextButton(
                            onClick = {
                                player.startSleepTimer(minutes)
                                showSleepDialog = false
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                        ) { Text("$minutes minutes") }
                    }
                    TextButton(
                        onClick = {
                            player.sleepAtEndOfTrack()
                            showSleepDialog = false
                        },
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                    ) { Text("End of track") }
                    if (sleepLeft != null || sleepAtEnd) {
                        TextButton(
                            onClick = {
                                player.cancelSleepTimer()
                                showSleepDialog = false
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                        ) { Text("Cancel timer") }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    onClick = { showSleepDialog = false },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) { Text("Close") }
            },
        )
    }
}

private fun readPlayerTiming(player: Player?): Pair<Long, Long> {
    val pos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
    val dur = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
    return pos to dur
}

internal fun queueSlotKeys(mediaIds: List<String>): List<String> {
    val seen = HashMap<String, Int>(mediaIds.size)
    return mediaIds.map { id ->
        val count = seen[id] ?: 0
        seen[id] = count + 1
        "$id#$count"
    }
}

@Composable
private fun ShuffleButton(
    active: Boolean,
    activeTint: Color,
    inactiveTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.semantics { stateDescription = if (active) "On" else "Off" },
    ) {
        Icon(
            Icons.Filled.Shuffle,
            "Shuffle",
            Modifier.size(iconSize),
            tint = if (active) activeTint else inactiveTint,
        )
    }
}

@Composable
private fun RepeatButton(
    repeatMode: Int,
    activeTint: Color,
    inactiveTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = 22.dp,
) {
    val modeLabel = when (repeatMode) {
        Player.REPEAT_MODE_ONE -> "Repeat one"
        Player.REPEAT_MODE_ALL -> "Repeat all"
        else -> "Off"
    }
    IconButton(
        onClick = onClick,
        modifier = modifier.semantics { stateDescription = modeLabel },
    ) {
        Icon(
            if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
            "Repeat",
            Modifier.size(iconSize),
            tint = if (repeatMode != Player.REPEAT_MODE_OFF) activeTint else inactiveTint,
        )
    }
}

@Composable
private fun SleepButton(
    sleepLeft: Long?,
    sleepAtEnd: Boolean,
    activeTint: Color,
    inactiveTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = sleepLeft != null || sleepAtEnd
    val sleepStatus = when {
        sleepAtEnd -> "End of track"
        sleepLeft != null -> "${formatDuration(sleepLeft)} remaining"
        else -> "Off"
    }
    IconButton(
        onClick = onClick,
        modifier = modifier.semantics { stateDescription = sleepStatus },
    ) {
        Icon(
            Icons.Filled.Bedtime,
            "Sleep timer",
            Modifier.size(22.dp),
            tint = if (active) activeTint else inactiveTint,
        )
    }
}

internal fun spotifySourceHeader(albumName: String?): String =
    if (!albumName.isNullOrBlank()) "PLAYING FROM ALBUM" else "PLAYING FROM LIBRARY"

internal fun spotifyCoverSize(maxWidth: Dp): Dp =
    minOf(350.dp, (maxWidth - 48.dp).coerceAtLeast(0.dp))

internal fun nextAccentOnTrackChange(
    previousAccent: Color?,
    hasArtSource: Boolean,
    resolvedAccent: Color?,
): Color? = when {
    !hasArtSource -> null
    resolvedAccent != null -> resolvedAccent
    else -> previousAccent
}

/**
 * Album cover for a queue/media id; placeholder box while unresolved or
 * missing. extraSmall is the "content thumbnail" radius — skins keep real
 * artwork square-ish (PILL's full-round small is for chips/buttons).
 */
@Composable
internal fun TrackArt(
    container: AppContainer,
    mediaId: String?,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.extraSmall,
    fallbackArtworkData: ByteArray? = null,
) {
    var model by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(mediaId, fallbackArtworkData?.size) {
        if (mediaId == null) {
            model = null
            return@LaunchedEffect
        }
        val url = withContext(Dispatchers.IO) {
            container.database.trackDao().byServerId(mediaId)?.let { container.artResolver.urlFor(it) }
        }
        model = url ?: fallbackArtworkData
    }
    Box(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** Now Playing art: square cover, spinning vinyl in TURNTABLE, or rounded card in SPOTIFY/APPLE. */
@Composable
private fun NpCover(
    container: AppContainer,
    mediaId: String?,
    layout: com.cadence.music.ui.theme.SkinLayout,
    playing: Boolean,
    spotifySize: Dp = 310.dp,
    fallbackArtworkData: ByteArray? = null,
) {
    when (layout) {
        com.cadence.music.ui.theme.SkinLayout.TURNTABLE -> VinylDisc(
            container = container,
            mediaId = mediaId,
            playing = playing,
            fallbackArtworkData = fallbackArtworkData,
        )
        com.cadence.music.ui.theme.SkinLayout.SPOTIFY -> TrackArt(
            container = container,
            mediaId = mediaId,
            modifier = Modifier.size(spotifySize),
            shape = RoundedCornerShape(8.dp),
            fallbackArtworkData = fallbackArtworkData,
        )
        com.cadence.music.ui.theme.SkinLayout.APPLE -> {
            val targetScale = if (playing) 1.0f else 0.84f
            val scale by animateFloatAsState(
                targetValue = targetScale,
                animationSpec = spring(
                    dampingRatio = 0.75f,
                    stiffness = 250f,
                ),
                label = "appleArtScale",
            )
            val shadowElevation = if (playing) 18.dp else 4.dp
            val elevation by animateDpAsState(
                targetValue = shadowElevation,
                animationSpec = tween(durationMillis = 350),
                label = "appleArtElevation",
            )
            Box(
                modifier = Modifier.size(310.dp),
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.material3.Surface(
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = elevation,
                    modifier = Modifier
                        .size(310.dp)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        },
                ) {
                    TrackArt(
                        container = container,
                        mediaId = mediaId,
                        modifier = Modifier.fillMaxSize(),
                        shape = RoundedCornerShape(14.dp),
                        fallbackArtworkData = fallbackArtworkData,
                    )
                }
            }
        }
        com.cadence.music.ui.theme.SkinLayout.STANDARD -> TrackArt(
            container = container,
            mediaId = mediaId,
            modifier = Modifier.size(280.dp),
            shape = MaterialTheme.shapes.large,
            fallbackArtworkData = fallbackArtworkData,
        )
    }
}

/**
 * TURNTABLE skin art: the cover rendered as a spinning record — circular art
 * under etched groove rings, an accent hub label with a spindle hole, and a
 * fixed light sheen so the grooves read as reflective while the disc turns.
 * ~45°/s (one turn per 8s): calm enough to track the label, fast enough to
 * read as "playing". Pauses freeze wherever the disc stopped, like lifting
 * a real needle.
 */
@Composable
private fun VinylDisc(
    container: AppContainer,
    mediaId: String?,
    playing: Boolean,
    modifier: Modifier = Modifier,
    fallbackArtworkData: ByteArray? = null,
) {
    var spin by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (currentCoroutineContext().isActive) {
            withFrameNanos { now ->
                spin = (spin + (now - last) / 1_000_000_000f * 45f) % 360f
                last = now
            }
        }
    }
    Box(modifier.size(300.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(300.dp)
                .clip(CircleShape)
                .graphicsLayer { rotationZ = spin },
            contentAlignment = Alignment.Center,
        ) {
            TrackArt(
                container = container,
                mediaId = mediaId,
                modifier = Modifier.matchParentSize(),
                shape = CircleShape,
                fallbackArtworkData = fallbackArtworkData,
            )
            Canvas(Modifier.matchParentSize()) {
                val r = size.minDimension / 2f
                for (g in floatArrayOf(0.975f, 0.94f, 0.90f, 0.86f, 0.81f, 0.76f, 0.70f, 0.64f)) {
                    drawCircle(Color.Black.copy(alpha = 0.09f), radius = r * g, style = Stroke(width = 1.5.dp.toPx()))
                }
            }
            // Hub label — a small accent disc with the spindle hole at center.
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.background),
                )
            }
        }
        // Sheen sits outside the rotating layer: light stays put, record turns.
        Box(
            Modifier
                .size(300.dp)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.10f),
                            Color.Transparent,
                            Color.White.copy(alpha = 0.06f),
                        ),
                    )
                ),
        )
    }
}

@Composable
private fun ClickableArtistLabel(
    text: String,
    enabled: Boolean,
    style: TextStyle,
    centered: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = "View artist",
                onClick = onClick,
            ),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        Text(
            text,
            style = style,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (centered) TextAlign.Center else TextAlign.Unspecified,
        )
    }
}
