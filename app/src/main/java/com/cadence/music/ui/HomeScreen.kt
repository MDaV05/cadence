package com.cadence.music.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.cadence.music.AppContainer
import com.cadence.music.data.db.TrackEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Start tab: a greeting, quick tiles, and art-first shelves of your library. */
@Composable
fun HomeScreen(
    container: AppContainer,
    reselectTrigger: Long = 0L,
    onArtistClick: (String) -> Unit = {},
    onAlbumClick: (String) -> Unit = {},
    onOpenLibrary: () -> Unit = {},
    onOpenPlaylists: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
) {
    val player = container.player
    val scope = rememberCoroutineScope()
    val recent by container.library.observeRecentlyPlayed()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val most by container.library.observeMostPlayed()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val added by container.library.observeRecentlyAdded()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val totalCount by container.library.observeTrackCount()
        .collectAsStateWithLifecycle(initialValue = null)
    val total = totalCount ?: 0
    val nowTick = rememberCurrentHourTick()
    val isWide = windowWidthDp() >= 600.dp
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    LaunchedEffect(reselectTrigger) {
        if (reselectTrigger > 0L) {
            if (listState.firstVisibleItemIndex > 20) {
                listState.scrollToItem(20)
            }
            listState.animateScrollToItem(0)
        }
    }

    // Download rows collected once at the list level, never per item — the
    // same live rows LibraryScreen feeds TrackRow, so badges tap through.
    val downloadRows by container.library.observeDownloads()
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val downloadRowsByKey = remember(downloadRows) {
        downloadRows.associate {
            "${it.download.sourceId}:${it.download.trackServerId}" to it
        }
    }

    Scaffold { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item {
                    GreetingBanner(
                        total = total,
                        nowMillis = nowTick,
                        onShuffleAll = {
                            scope.launch {
                                val all = withContext(Dispatchers.IO) { container.library.tracks().first() }
                                container.player.shuffleAll(all.map { it.toTrack() })
                            }
                        },
                        modifier = Modifier.padding(16.dp),
                    )
                }

                if (isWide) {
                    item {
                        Row(
                            Modifier.padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuickTile("Library", Icons.Outlined.LibraryMusic, Modifier.weight(1f), onOpenLibrary)
                            QuickTile("Playlists", Icons.AutoMirrored.Filled.QueueMusic, Modifier.weight(1f), onOpenPlaylists)
                            QuickTile("Search", Icons.Filled.Search, Modifier.weight(1f), onOpenSearch)
                            QuickTile("Downloads", Icons.Outlined.Download, Modifier.weight(1f), onOpenDownloads)
                        }
                    }
                } else {
                    item {
                        Row(
                            Modifier.padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuickTile("Library", Icons.Outlined.LibraryMusic, Modifier.weight(1f), onOpenLibrary)
                            QuickTile("Playlists", Icons.AutoMirrored.Filled.QueueMusic, Modifier.weight(1f), onOpenPlaylists)
                        }
                    }
                    item {
                        Row(
                            Modifier.padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            QuickTile("Search", Icons.Filled.Search, Modifier.weight(1f), onOpenSearch)
                            QuickTile("Downloads", Icons.Outlined.Download, Modifier.weight(1f), onOpenDownloads)
                        }
                    }
                }

                if (recent.isNotEmpty()) {
                    item { SectionHeader("Recently played") }
                    item {
                        TrackShelf(
                            container = container,
                            tracks = recent,
                            cardWidth = if (isWide) 140.dp else 116.dp,
                        ) { track ->
                            player.playNow(listOf(track.toTrack()))
                        }
                    }
                }
                if (most.isNotEmpty()) {
                    item { SectionHeader("Most played") }
                    items(most, key = { "most:${it.id}" }) { track ->
                        TrackRow(
                            container,
                            track,
                            onArtistClick,
                            onAlbumClick,
                            downloadRow = downloadRowsByKey["${track.sourceId}:${track.serverId}"],
                        ) {
                            player.playNow(listOf(track.toTrack()))
                        }
                    }
                }
                if (added.isNotEmpty()) {
                    item { SectionHeader("Recently added") }
                    item {
                        TrackShelf(
                            container = container,
                            tracks = added,
                            cardWidth = if (isWide) 140.dp else 116.dp,
                        ) { track ->
                            player.playNow(listOf(track.toTrack()))
                        }
                    }
                }

                if (recent.isEmpty() && most.isEmpty() && added.isEmpty() && total > 0) {
                    item {
                        Text(
                            "Play something and your history will show up here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(32.dp),
                        )
                    }
                }
                if (totalCount == 0) {
                    item {
                        Text(
                            "Your library is empty — connect a server in Settings or grant audio access in Library.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(32.dp),
                        )
                    }
                }
                item { Spacer(Modifier.height(48.dp)) }
            }
        }
    }
}

@Composable
private fun rememberCurrentHourTick(): Long {
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleResumeEffect(Unit) {
        tick = System.currentTimeMillis()
        onPauseOrDispose { }
    }
    LaunchedEffect(tick) {
        val nextHour = Calendar.getInstance().apply {
            timeInMillis = tick
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, 1)
        }
        val waitMs = (nextHour.timeInMillis - tick).coerceAtLeast(1_000L)
        delay(waitMs)
        tick = System.currentTimeMillis()
    }
    return tick
}

private fun greeting(nowMillis: Long): String {
    val hour = Calendar.getInstance().apply { timeInMillis = nowMillis }.get(Calendar.HOUR_OF_DAY)
    return when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
}

@Composable
private fun GreetingBanner(
    total: Int,
    nowMillis: Long,
    onShuffleAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val skinLayout = com.cadence.music.ui.theme.LocalSkin.current.layout
    if (skinLayout == com.cadence.music.ui.theme.SkinLayout.APPLE) {
        val locale = Locale.getDefault()
        val dateText = remember(nowMillis, locale) {
            val pattern = DateFormat.getBestDateTimePattern(locale, "EEEEMMMMd")
            SimpleDateFormat(pattern, locale).format(Date(nowMillis)).uppercase(locale)
        }
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp)
        ) {
            Text(
                dateText,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                ),
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        "Listen Now",
                        style = MaterialTheme.typography.headlineLarge.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp,
                        ),
                    )
                    Text(
                        "$total tracks in your library",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalButton(
                    onClick = onShuffleAll,
                    shape = RoundedCornerShape(percent = 50),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Filled.Shuffle, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
                }
            }
        }
    } else {
        Box(
            modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.extraLarge)
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        )
                    )
                )
                .padding(20.dp),
        ) {
            Column {
                Text(
                    greeting(nowMillis),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "$total tracks in your library",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onShuffleAll,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                ) {
                    Icon(Icons.Filled.Shuffle, null, Modifier.padding(end = 6.dp).size(18.dp))
                    Text("Shuffle all")
                }
            }
        }
    }
}

@Composable
private fun QuickTile(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val isApple = com.cadence.music.ui.theme.LocalSkin.current.layout == com.cadence.music.ui.theme.SkinLayout.APPLE
    val shape = if (isApple) RoundedCornerShape(12.dp) else MaterialTheme.shapes.large
    val bg = if (isApple) MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
             else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    Box(
        modifier
            .clip(shape)
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Horizontal row of square art cards with title and artist labels below. */
@Composable
private fun TrackShelf(
    container: AppContainer,
    tracks: List<TrackEntity>,
    cardWidth: Dp = 116.dp,
    onPlay: (TrackEntity) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(tracks, key = { it.id }) { track ->
            ShelfCard(container, track, cardWidth) { onPlay(track) }
        }
    }
}

@Composable
private fun ShelfCard(
    container: AppContainer,
    track: TrackEntity,
    cardWidth: Dp,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val art by produceState<Any?>(null, track.id, track.albumKey, track.albumMediaId) {
        value = resolveTrackArtModel(context, container, track)
    }
    Column(
        Modifier
            .width(cardWidth)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = art,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceVariant),
        )
        Text(
            track.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            track.artistName,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
