package com.cadence.music.ui

import android.content.Context
import android.net.Uri
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import com.cadence.music.data.LibraryRepository
import com.cadence.music.data.db.TrackEntity
import com.cadence.music.data.downloads.estimateQueueBytes
import com.cadence.music.data.downloads.isUnmetered
import com.cadence.music.data.prefs.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cadence.music.AppContainer
import com.cadence.music.CadenceApp
import com.cadence.music.UpdateDownloadState
import com.cadence.music.data.update.UpdateStatus
import com.cadence.music.playback.buildExternalMediaItem

@Composable
fun AppNav(
    initialSettingsTab: Int = 0,
    onDeepLinkConsumed: () -> Unit = {},
    openDownloads: Boolean = false,
    onDownloadsLinkConsumed: () -> Unit = {},
    externalAudioUri: Uri? = null,
    externalAudioMimeType: String? = null,
    externalAudioNonce: Long = 0L,
    onExternalAudioConsumed: () -> Unit = {},
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val current = backStack?.destination?.route

    val appContext = LocalContext.current.applicationContext
    val container = (appContext as CadenceApp).container

    if (com.cadence.music.BuildConfig.ENABLE_UPDATER) {
        UpdatePopup(container)
    }

    var libraryReselectTrigger by remember { mutableLongStateOf(0L) }
    var homeReselectTrigger by remember { mutableLongStateOf(0L) }
    var settingsReselectTrigger by remember { mutableLongStateOf(0L) }

    val onTabSelect: (String) -> Unit = { route ->
        if (current == route) {
            when (route) {
                "library" -> libraryReselectTrigger = System.currentTimeMillis()
                "home" -> homeReselectTrigger = System.currentTimeMillis()
                "settings" -> settingsReselectTrigger = System.currentTimeMillis()
            }
        } else {
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    // Sticky: MainActivity clears its flag via onDeepLinkConsumed, which would flip
    // SettingsScreen's keyed remember(initialTab) back to 0 mid-visit. Holding the
    // applied tab here keeps the in-flight visit stable; it is dropped on leaving
    // Settings so later manual visits open the default tab.
    var deepLinkTab by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(initialSettingsTab) {
        if (initialSettingsTab != 0) {
            deepLinkTab = initialSettingsTab
            onTabSelect("settings")
            onDeepLinkConsumed()
        }
    }
    androidx.compose.runtime.LaunchedEffect(current) {
        if (current != null && current != "settings") deepLinkTab = 0
    }

    // Notification tap: the progress/completion notices deep-link to the queue
    // via MainActivity's open_downloads extra (mirrors the settings tab above).
    androidx.compose.runtime.LaunchedEffect(openDownloads) {
        if (openDownloads) {
            navController.navigate("downloads") {
                launchSingleTop = true
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                restoreState = true
            }
            onDownloadsLinkConsumed()
        }
    }

    // "Open with" external audio launch: resolve metadata on IO, enqueue into
    // PlayerConnection (buffered until MediaController connects on cold start),
    // and jump straight to Now Playing.
    LaunchedEffect(externalAudioNonce) {
        val uri = externalAudioUri ?: return@LaunchedEffect
        val mime = externalAudioMimeType
        val item = withContext(Dispatchers.IO) {
            buildExternalMediaItem(appContext, uri, mime)
        }
        container.player.playExternalItem(item)
        // Only drop the request once it was actually handed to the player.
        onExternalAudioConsumed()
        navController.navigate("nowplaying") {
            launchSingleTop = true
        }
    }

    // One-shot hint: the Home "Playlists" quick tile wants Library to open on its
    // Playlists tab. Set right before navigating, consumed by LibraryScreen's
    // initialTab, cleared once Library is left — mirroring deepLinkTab above.
    var libraryStartTab by remember { mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(current) {
        if (current != null && current != "library") libraryStartTab = 0
    }

    // One feedback surface for every download entry point (spec D4): screens
    // report through its snackbars and its action jumps to the queue.
    val snackbarHostState = remember { SnackbarHostState() }
    val downloadFeedback = remember(snackbarHostState) {
        DownloadFeedbackHost(snackbarHostState) {
            navController.navigate("downloads") {
                launchSingleTop = true
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                restoreState = true
            }
        }
    }

    val windowWidthDp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val useRail = windowWidthDp >= 840.dp
    val hasNavBar = current in listOf("home", "library", "stats", "search", "settings")
    val showBottomNav = hasNavBar && !useRail
    val showSideRail = hasNavBar && useRail
    val skinLayout = com.cadence.music.ui.theme.LocalSkin.current.layout
    val tabs = remember {
        listOf(
            NavDest("home", "Home", Icons.Outlined.Home, Icons.Filled.Home),
            NavDest("library", "Library", Icons.Outlined.LibraryMusic, Icons.Filled.LibraryMusic),
            NavDest("stats", "Stats", Icons.Outlined.Insights, Icons.Filled.Insights),
            NavDest("search", "Search", Icons.Outlined.Search, Icons.Filled.Search),
            NavDest("settings", "Settings", Icons.Outlined.Settings, Icons.Filled.Settings),
        )
    }

    Row(Modifier.fillMaxSize()) {
        if (showSideRail) {
            AppNavigationRail(
                current = current,
                tabs = tabs,
                layout = skinLayout,
                onSelect = onTabSelect,
            )
        }
        Scaffold(
            modifier = Modifier.weight(1f),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                Column(
                    modifier = if (!showBottomNav) Modifier.navigationBarsPadding() else Modifier,
                ) {
                    val np by container.player.state.collectAsStateWithLifecycle()
                    // Global download status; sits directly above the mini player
                    // whenever that is showing, and survives "nothing is playing".
                    DownloadChip(
                        container = container,
                        onOpenDownloads = {
                            navController.navigate("downloads") {
                                launchSingleTop = true
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                restoreState = true
                            }
                        },
                    )
                    // Hidden on now-playing — the full screen already shows the track.
                    if (np.title.isNotEmpty() && current != "nowplaying") {
                        if (useRail) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.widthIn(max = 840.dp)) {
                                    MiniPlayer(
                                        container = container,
                                        np = np,
                                        layout = skinLayout,
                                        onOpenNowPlaying = { navController.navigate("nowplaying") { launchSingleTop = true } },
                                    )
                                }
                            }
                        } else {
                            MiniPlayer(
                                container = container,
                                np = np,
                                layout = skinLayout,
                                onOpenNowPlaying = { navController.navigate("nowplaying") { launchSingleTop = true } },
                            )
                        }
                    }
                    if (showBottomNav) {
                        AppBottomNav(
                            current = current,
                            tabs = tabs,
                            layout = skinLayout,
                            onSelect = onTabSelect,
                        )
                    }
                }
            },
        ) { padding ->
            CompositionLocalProvider(LocalDownloadFeedback provides downloadFeedback) {
                NavHost(
                navController = navController,
                startDestination = "home",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    // The outer Scaffold already applied the bottom-bar inset; without
                    // this, inner Scaffolds re-apply it and every tab list ends in
                    // dead space above the nav bar (audit F11).
                    .consumeWindowInsets(padding),
            ) {
                composable("home") { HomeScreen(container, reselectTrigger = homeReselectTrigger, onArtistClick = { name ->
                    navController.navigate("artist/${Uri.encode(name)}")
                }, onAlbumClick = { name ->
                    navController.navigate("album/${Uri.encode(name)}")
                }, onOpenLibrary = {
                    onTabSelect("library")
                }, onOpenPlaylists = {
                    libraryStartTab = 3
                    onTabSelect("library")
                }, onOpenSearch = {
                    onTabSelect("search")
                }, onOpenDownloads = {
                    navController.navigate("downloads") { launchSingleTop = true; popUpTo(navController.graph.findStartDestination().id) { saveState = true }; restoreState = true }
                }) }
                composable("library") { LibraryScreen(container, initialTab = libraryStartTab, reselectTrigger = libraryReselectTrigger, onArtistClick = { name ->
                    navController.navigate("artist/${Uri.encode(name)}")
                }, onAlbumClick = { name ->
                    navController.navigate("album/${Uri.encode(name)}")
                }, onOpenPlaylist = { id ->
                    navController.navigate("playlist/$id")
                }, onOpenLiked = {
                    navController.navigate("liked")
                }, onOpenSmart = { id ->
                    navController.navigate("smart/$id")
                }) }
                composable("liked") { LikedSongsScreen(container, onArtistClick = { name ->
                    navController.navigate("artist/${Uri.encode(name)}")
                }) }
                composable("smart/{id}") { entry ->
                    SmartPlaylistScreen(container, entry.arguments?.getString("id") ?: "", onBack = { navController.popBackStack() }, onArtistClick = { name ->
                        navController.navigate("artist/${Uri.encode(name)}")
                    })
                }
                composable("stats") { StatsScreen(container, onArtistClick = { name ->
                    navController.navigate("artist/${Uri.encode(name)}")
                }) }
                composable("playlist/{id}") { entry ->
                    val id = entry.arguments?.getString("id")?.toLongOrNull() ?: return@composable
                    PlaylistDetailScreen(container, id, onBack = { navController.popBackStack() })
                }
                composable("search") { SearchScreen(container, onArtistClick = { name ->
                    navController.navigate("artist/${Uri.encode(name)}")
                }, onAlbumClick = { name ->
                    navController.navigate("album/${Uri.encode(name)}")
                }) }
                composable("settings") { SettingsScreen(container, initialTab = deepLinkTab, reselectTrigger = settingsReselectTrigger, onOpenEqualizer = {
                    navController.navigate("equalizer")
                }, onOpenDownloads = {
                    navController.navigate("downloads")
                }) }
                composable("equalizer") {
                    EqualizerScreen(container, onBack = { navController.popBackStack() })
                }
                composable("downloads") {
                    DownloadsScreen(
                        container,
                        onBack = { navController.popBackStack() },
                        onAlbumClick = { name ->
                            navController.navigate("album/${Uri.encode(name)}")
                        },
                        onBrowseLibrary = {
                            navController.navigate("library") {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        // Same settings-tab deep link the notification path uses:
                        // pin the tab before navigating (Server = 1, Storage = 2).
                        onOpenSettingsTab = { tab ->
                            deepLinkTab = tab
                            onTabSelect("settings")
                        },
                    )
                }
                composable("nowplaying") {
                    NowPlayingScreen(
                        container,
                        onBack = { navController.popBackStack() },
                        onArtistClick = { name ->
                            navController.navigate("artist/${Uri.encode(name)}")
                        },
                        // Album route keys on albumNorm, not the display name.
                        onAlbumClick = { norm ->
                            navController.navigate("album/${Uri.encode(norm)}")
                        },
                    )
                }
                composable("artist/{name}") { entry ->
                    // NavController already decoded the arg; a second decode turns
                    // "+" into a space and crashes on a trailing "%".
                    val name = entry.arguments?.getString("name") ?: return@composable
                    ArtistScreen(
                        container,
                        name,
                        onAlbumClick = { album ->
                            navController.navigate("album/${Uri.encode(album)}")
                        },
                        // launchSingleTop: the sheet's "go to" entries can target
                        // the artist already on screen; don't stack a duplicate.
                        onArtistClick = { artist ->
                            navController.navigate("artist/${Uri.encode(artist)}") { launchSingleTop = true }
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
                composable("album/{name}") { entry ->
                    val name = entry.arguments?.getString("name") ?: return@composable
                    AlbumScreen(
                        container,
                        name,
                        onArtistClick = { artist ->
                            navController.navigate("artist/${Uri.encode(artist)}") { launchSingleTop = true }
                        },
                        onAlbumClick = { album ->
                            navController.navigate("album/${Uri.encode(album)}") { launchSingleTop = true }
                        },
                        onBack = { navController.popBackStack() },
                    )
                }
            }
        }
        }
    }

    MeteredDataAskDialog()
}

@Composable
private fun MiniPlayer(
    container: AppContainer,
    np: com.cadence.music.playback.NowPlaying,
    layout: com.cadence.music.ui.theme.SkinLayout,
    onOpenNowPlaying: () -> Unit,
) {
    val queue by container.player.queueItems.collectAsStateWithLifecycle()
    val queueIdx by container.player.queueIndexFlow.collectAsStateWithLifecycle()
    val mediaId = np.mediaId.ifEmpty { null } ?: queue.getOrNull(queueIdx)?.mediaId

    when (layout) {
        com.cadence.music.ui.theme.SkinLayout.SPOTIFY -> {
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .clickable(
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = "Open now playing",
                        onClick = onOpenNowPlaying,
                    ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrackArt(
                        container,
                        mediaId,
                        Modifier.size(38.dp),
                        RoundedCornerShape(4.dp),
                        fallbackArtworkData = queue.getOrNull(queueIdx)?.mediaMetadata?.artworkData,
                    )
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(start = 10.dp, end = 6.dp)
                    ) {
                        Text(
                            np.title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            np.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Crossfade(targetState = np.isPlaying, label = "miniPlaySpotify") { playing ->
                        IconButton(
                            onClick = { container.player.togglePlayPause() },
                            modifier = Modifier.semantics {
                                stateDescription = if (playing) "Playing" else "Paused"
                            },
                        ) {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (playing) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(28.dp),
                            )
                        }
                    }
                }
            }
        }
        com.cadence.music.ui.theme.SkinLayout.APPLE -> {
            var position by remember { mutableLongStateOf(0L) }
            var duration by remember { mutableLongStateOf(0L) }
            LaunchedEffect(mediaId, np.isPlaying) {
                while (currentCoroutineContext().isActive) {
                    position = container.player.controller?.currentPosition ?: 0L
                    duration = container.player.controller?.duration
                        ?.takeIf { it != androidx.media3.common.C.TIME_UNSET && it > 0L } ?: 0L
                    if (!np.isPlaying) break
                    delay(500)
                }
            }
            val progress = if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f

            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .clickable(
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = "Open now playing",
                        onClick = onOpenNowPlaying,
                    ),
            ) {
                Column {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrackArt(
                            container,
                            mediaId,
                            Modifier.size(42.dp),
                            RoundedCornerShape(8.dp),
                            fallbackArtworkData = queue.getOrNull(queueIdx)?.mediaMetadata?.artworkData,
                        )
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(start = 10.dp, end = 6.dp)
                        ) {
                            Text(
                                np.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                np.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Crossfade(targetState = np.isPlaying, label = "miniPlayApple") { playing ->
                            IconButton(
                                onClick = { container.player.togglePlayPause() },
                                modifier = Modifier.semantics {
                                    stateDescription = if (playing) "Playing" else "Paused"
                                },
                            ) {
                                Icon(
                                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    if (playing) "Pause" else "Play",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                        }
                        IconButton(onClick = { container.player.next() }) {
                            Icon(
                                Icons.Filled.SkipNext,
                                "Next",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
            }
        }
        else -> {
            androidx.compose.material3.Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .clickable(
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = "Open now playing",
                        onClick = onOpenNowPlaying,
                    ),
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrackArt(
                        container,
                        mediaId,
                        Modifier
                            .padding(vertical = 8.dp)
                            .size(40.dp),
                        fallbackArtworkData = queue.getOrNull(queueIdx)?.mediaMetadata?.artworkData,
                    )
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(
                            np.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            np.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Crossfade(targetState = np.isPlaying, label = "miniPlay") { playing ->
                        IconButton(
                            onClick = { container.player.togglePlayPause() },
                            modifier = Modifier.semantics {
                                stateDescription = if (playing) "Playing" else "Paused"
                            },
                        ) {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                if (playing) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class NavDest(
    val route: String,
    val label: String,
    val outlined: androidx.compose.ui.graphics.vector.ImageVector,
    val filled: androidx.compose.ui.graphics.vector.ImageVector,
)

private fun NavDest.labelFor(layout: com.cadence.music.ui.theme.SkinLayout): String =
    if (layout == com.cadence.music.ui.theme.SkinLayout.APPLE && route == "home") "Listen Now" else label

@Composable
private fun AppBottomNav(
    current: String?,
    tabs: List<NavDest>,
    layout: com.cadence.music.ui.theme.SkinLayout,
    onSelect: (String) -> Unit,
) {
    if (layout == com.cadence.music.ui.theme.SkinLayout.TURNTABLE) {
        FloatingPillNav(current, tabs, onSelect = onSelect)
        return
    }
    val indicatorColor = if (layout == com.cadence.music.ui.theme.SkinLayout.STANDARD) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
    } else {
        Color.Transparent
    }
    val containerColor = if (layout == com.cadence.music.ui.theme.SkinLayout.APPLE) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.background
    }
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        indicatorColor = indicatorColor,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column {
        if (layout == com.cadence.music.ui.theme.SkinLayout.APPLE) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
        NavigationBar(
            containerColor = containerColor,
            tonalElevation = 0.dp,
        ) {
            tabs.forEach { tab ->
                val selected = current == tab.route
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(tab.route) },
                    icon = { Icon(if (selected) tab.filled else tab.outlined, null) },
                    label = {
                        Text(
                            tab.labelFor(layout),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = itemColors,
                )
            }
        }
    }
}

@Composable
private fun AppNavigationRail(
    current: String?,
    tabs: List<NavDest>,
    layout: com.cadence.music.ui.theme.SkinLayout,
    onSelect: (String) -> Unit,
) {
    val indicatorColor = when (layout) {
        com.cadence.music.ui.theme.SkinLayout.SPOTIFY,
        com.cadence.music.ui.theme.SkinLayout.APPLE -> Color.Transparent
        com.cadence.music.ui.theme.SkinLayout.TURNTABLE -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        com.cadence.music.ui.theme.SkinLayout.STANDARD -> MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
    }
    val containerColor = when (layout) {
        com.cadence.music.ui.theme.SkinLayout.APPLE -> MaterialTheme.colorScheme.surface
        com.cadence.music.ui.theme.SkinLayout.TURNTABLE -> MaterialTheme.colorScheme.surfaceContainerHigh
        com.cadence.music.ui.theme.SkinLayout.SPOTIFY,
        com.cadence.music.ui.theme.SkinLayout.STANDARD -> MaterialTheme.colorScheme.background
    }
    val itemColors = NavigationRailItemDefaults.colors(
        selectedIconColor = MaterialTheme.colorScheme.primary,
        selectedTextColor = MaterialTheme.colorScheme.primary,
        indicatorColor = indicatorColor,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.fillMaxHeight()) {
        NavigationRail(containerColor = containerColor) {
            Spacer(Modifier.height(8.dp))
            tabs.forEach { tab ->
                val selected = current == tab.route
                NavigationRailItem(
                    selected = selected,
                    onClick = { onSelect(tab.route) },
                    icon = { Icon(if (selected) tab.filled else tab.outlined, null) },
                    label = {
                        Text(
                            tab.labelFor(layout),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    colors = itemColors,
                )
            }
        }
        VerticalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(
                alpha = if (layout == com.cadence.music.ui.theme.SkinLayout.APPLE) 1f else 0.45f,
            ),
        )
    }
}

/**
 * TURNTABLE skin navigation: an icons-only pill floating above the bottom
 * edge instead of the standard Material bar. Same routes, same state-restore
 * behavior — only the composition differs.
 */
@Composable
private fun FloatingPillNav(
    current: String?,
    tabs: List<NavDest>,
    onSelect: (String) -> Unit,
) {
    androidx.compose.material3.Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 8.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tabs.forEach { tab ->
                val selected = current == tab.route
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else Color.Transparent,
                        )
                        .clickable(
                            role = androidx.compose.ui.semantics.Role.Button,
                            onClickLabel = tab.label,
                        ) { onSelect(tab.route) }
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (selected) tab.filled else tab.outlined,
                        tab.label,
                        Modifier.size(22.dp),
                        tint = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Launch update popup: when the startup check finds a newer release, offer the
 * changelog plus download/install. Closing via Later, outside tap, or Install
 * marks the tag seen; tapping Download keeps the popup open to surface progress,
 * errors, or the ready-to-install action.
 */
@Composable
private fun UpdatePopup(container: AppContainer) {
    val context = LocalContext.current
    val status by container.updateStatus.collectAsStateWithLifecycle()
    val downloadState by container.updateDownloadState.collectAsStateWithLifecycle()
    var dismissed by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf<String?>(null) }
    val avail = status as? UpdateStatus.Available ?: return
    if (dismissed || avail.tag == container.prefs.seenUpdateTag) return
    val install = remember(avail.tag, downloadState) { container.installIntent(avail.tag) }
    val isDownloading = downloadState is UpdateDownloadState.Downloading
    val downloadError = (downloadState as? UpdateDownloadState.Failed)
        ?.takeIf { it.tag == avail.tag }
        ?.message
        ?: startError

    fun close() {
        dismissed = true
        container.prefs.seenUpdateTag = avail.tag
    }

    AlertDialog(
        onDismissRequest = { close() },
        title = { Text("Cadence ${avail.tag} available") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    avail.changelog?.replace("**", "")?.takeIf { it.isNotBlank() }
                        ?: "No changelog in this release."
                )
                if (isDownloading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            "Downloading update…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (downloadError != null) {
                    Text(
                        downloadError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            if (install != null) {
                TextButton(
                    enabled = !isDownloading,
                    onClick = {
                        runCatching { context.startActivity(install) }
                            .onSuccess { close() }
                            .onFailure { e ->
                                startError = e.message?.takeIf { it.isNotBlank() } ?: "Couldn't open installer"
                            }
                    },
                ) { Text("Install") }
            } else {
                TextButton(
                    enabled = !isDownloading,
                    onClick = {
                        startError = null
                        runCatching { container.downloadUpdate(avail.tag, avail.assetUrl) }
                            .onFailure { e ->
                                startError = e.message?.takeIf { it.isNotBlank() } ?: "Couldn't start download"
                            }
                    },
                ) {
                    Text(
                        when {
                            isDownloading -> "Downloading…"
                            downloadError != null -> "Retry"
                            else -> "Download"
                        }
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { close() }) { Text("Later") }
        },
    )
}

/** Snackbar surface plus queue navigation that every download entry point reports through (spec D4). */
class DownloadFeedbackHost(
    val snackbar: SnackbarHostState,
    val navigateToQueue: () -> Unit,
)

/** Provided by AppNav's scaffold; screens read this instead of toasting download state. */
val LocalDownloadFeedback = staticCompositionLocalOf<DownloadFeedbackHost> {
    DownloadFeedbackHost(SnackbarHostState()) {}
}

/** A bulk enqueue waiting on the "Download over mobile data?" ask (spec D2). */
private class PendingMeteredAsk(
    val trackCount: Int,
    val estimateBytes: Long,
    val prefs: Prefs,
    val library: LibraryRepository,
    val go: () -> Unit,
) {
    var remembered by mutableStateOf(false)
}

private var pendingMeteredAsk by mutableStateOf<PendingMeteredAsk?>(null)

/**
 * THE entry point every download button calls (spec D4): enqueues off the main
 * thread and reports through a snackbar with a "View queue" action. On a
 * metered link a bulk enqueue asks first (spec D2); single tracks never do.
 */
fun enqueueWithFeedback(
    tracks: List<TrackEntity>,
    scope: CoroutineScope,
    library: LibraryRepository,
    prefs: Prefs,
    context: Context,
    snackbar: SnackbarHostState?,
    navigateToQueue: () -> Unit,
    priority: Int = 0,
) {
    val fresh = tracks.filter { it.path == null }
    if (fresh.isEmpty()) {
        scope.launch { snackbar?.showSnackbar("Everything here is already offline") }
        return
    }
    val estimate = estimateQueueBytes(fresh, prefs.downloadFormat, prefs.downloadBitrate)
    fun go() {
        // The repository's app-scope enqueue, not the caller's, so it survives
        // dialog disposal the way the old enqueueDownloadsAsync calls did.
        library.enqueueDownloadsAsync(fresh, priority)
        scope.launch {
            val message = buildString {
                append("Queued ${fresh.size} track${if (fresh.size == 1) "" else "s"}")
                if (estimate > 0) append(" · ~${formatBytes(estimate)}")
                when {
                    prefs.downloadsPaused -> append(" — downloads are paused")
                    (prefs.downloadWifiOnly || prefs.waitWifiOnce) && !isUnmetered(context) ->
                        append(" — waiting for Wi-Fi")
                }
            }
            if (snackbar != null) {
                val result = snackbar.showSnackbar(message, actionLabel = "View queue")
                if (result == SnackbarResult.ActionPerformed) navigateToQueue()
            }
        }
    }
    when {
        prefs.downloadWifiOnly || isUnmetered(context) -> go()
        // Single tracks never prompt (spec D2) — small data.
        fresh.size == 1 -> go()
        else -> pendingMeteredAsk = PendingMeteredAsk(fresh.size, estimate, prefs, library) { go() }
    }
}

/** The bulk-enqueue mobile-data ask, hosted once by AppNav (spec D2). */
@Composable
private fun MeteredDataAskDialog() {
    val ask = pendingMeteredAsk ?: return
    AlertDialog(
        onDismissRequest = { pendingMeteredAsk = null },
        title = { Text("Download over mobile data?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("~${formatBytes(ask.estimateBytes)} · ${ask.trackCount} tracks")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = ask.remembered, onCheckedChange = { ask.remembered = it })
                    Text("Remember my choice", modifier = Modifier.padding(start = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                pendingMeteredAsk = null
                // "Remember" makes mobile-data downloads the standing choice;
                // without it nothing persists and the next bulk ask shows again.
                // Either way a lingering one-shot wait is superseded by the
                // user's latest intent: download now.
                if (ask.remembered) ask.prefs.downloadWifiOnly = false
                ask.prefs.waitWifiOnce = false
                ask.library.applyDownloadNetworkPolicy()
                ask.go()
            }) { Text("Download now") }
        },
        dismissButton = {
            TextButton(onClick = {
                pendingMeteredAsk = null
                // Rows can only wait behind an UNMETERED constraint. "Remember"
                // persists waiting into Wi-Fi-only (spec D2); without it, just
                // this batch waits on a one-shot flag that the worker clears
                // when the queue drains or pauses — no settings change.
                if (ask.remembered) ask.prefs.downloadWifiOnly = true
                else ask.prefs.waitWifiOnce = true
                ask.library.applyDownloadNetworkPolicy()
                ask.go()
            }) { Text("Wait for Wi-Fi") }
        },
    )
}
