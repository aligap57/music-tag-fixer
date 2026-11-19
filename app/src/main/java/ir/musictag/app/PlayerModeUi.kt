@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package ir.musictag.app

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ir.musictag.core.Playlists

/** One row of the Player screen's playlist list. */
data class PlayerPlaylistCard(
    val key: String,
    val name: String,
    /** First songs with distinct covers (up to 4) for the collage. */
    val covers: List<Song>,
    val count: Int,
    val totalMs: Long,
    val missing: Int,
    val unreadable: Boolean,
)

fun playerCards(lists: List<PlaylistView>, byId: Map<Long, Song>): List<PlayerPlaylistCard> = lists.map { p ->
    val ids = Playlists.playOrder(p.matches).filter { it in byId }
    PlayerPlaylistCard(p.key, p.name, ids.take(4).mapNotNull { byId[it] }, ids.size,
        Playlists.totalDurationMs(ids) { byId[it]?.durationMs }, p.missing, p.unreadable)
}

private val muted @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant

/**
 * Player mode: the .m3u / .m3u8 playlists on the phone, like a music player's Playlists screen. Tap a playlist to see
 * its songs; tap a song to play the playlist from there, long-press it to open the song info sheet. The mini player at the
 * bottom opens Now Playing (with lyrics).
 */
@Composable
fun PlayerHome(vm: MainViewModel) {
    val browse = vm.browse
    val ctx = LocalContext.current
    val songs = vm.songs.value
    LaunchedEffect(songs, vm.playlistFolder.value) { vm.loadPlayerLists() }
    val byId = remember(songs) { songs.associateBy { it.id } }
    val lists = vm.playerLists.value
    val cards = remember(lists, byId) { playerCards(lists, byId) }
    val open = browse.playerPlaylistKey.value?.let { k -> lists.firstOrNull { it.key == k } }
    val openSongs = remember(open, byId) { open?.let { Playlists.playOrder(it.matches).mapNotNull { id -> byId[id] } }.orEmpty() }
    val openCard = open?.let { o -> cards.firstOrNull { it.key == o.key } }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.setPlaylistFolder(uri) }
    val overlayOpen = browse.detailId.value != null || browse.tagsId.value != null || browse.lyricsId.value != null ||
        vm.lrcPreview.value != null || vm.translationPreview.value != null
    // System back: an open playlist -> the list of playlists -> the main song list (never a dead end, never exit from here).
    BackHandler(enabled = !Playback.nowPlayingOpen.value && !overlayOpen && !browse.settingsOpen.value) {
        if (open != null) browse.openPlayerPlaylist(null) else browse.setPlayerMode(false)
    }

    Box(Modifier.fillMaxSize()) {
        PlayerFrame(
            title = open?.name ?: stringResource(R.string.player_title),
            onBack = { if (open != null) browse.openPlayerPlaylist(null) else browse.setPlayerMode(false) },
            onRefresh = { vm.reload(); vm.loadPlayerLists(force = true) },
            onTags = { browse.setPlayerMode(false) },
            onSettings = { browse.setSettingsOpen(true) },
            bottom = { MiniPlayerBar() },
        ) {
            if (open == null) PlaylistCardsContent(
                cards, loading = vm.playerListsLoading.value || (vm.loading.value && songs.isEmpty()),
                folderName = vm.playlistFolder.value?.let { folderLabel(it) },
                onOpen = { browse.openPlayerPlaylist(it) }, onPickFolder = { folderPicker.launch(null) },
            )
            else PlaylistSongsContent(
                songs = openSongs, totalMs = openCard?.totalMs ?: 0L, missing = open.missing,
                currentId = Playback.current.value?.id, playing = Playback.playing.value,
                onPlay = { i -> Playback.playPauseOrStart(ctx, openSongs, i) },
                onLongPress = { browse.openDetail(it.id) },
                onPlayAll = { if (openSongs.isNotEmpty()) { Playback.shuffle.value = false; Playback.play(ctx, openSongs, 0) } },
                onShuffle = { if (openSongs.isNotEmpty()) { Playback.shuffle.value = true; Playback.play(ctx, openSongs, openSongs.indices.random()) } },
            )
        }
        if (browse.settingsOpen.value) SettingsDialog(vm) { browse.setSettingsOpen(false) }
        SongOverlays(vm, playQueue = openSongs)
        if (Playback.nowPlayingOpen.value) NowPlayingScreen()
    }
}

/** "content://.../tree/primary%3AMusic%2FPlaylists" -> "Music/Playlists". */
private fun folderLabel(uri: String): String {
    val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(uri)) }.getOrNull()
        ?: return uri
    return id.substringAfter(':').ifEmpty { id }
}

/** Top bar + content + bottom (mini player), shared by the app and the preview test. */
@Composable
fun PlayerFrame(
    title: String,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onTags: () -> Unit,
    onSettings: () -> Unit,
    bottom: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.player_back)) }
                },
                actions = {
                    IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                    IconButton(onClick = onTags) { Icon(Icons.Default.Edit, stringResource(R.string.player_to_tags)) }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, stringResource(R.string.settings)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer),
            )
        },
        bottomBar = { Column(Modifier.fillMaxWidth().navigationBarsPadding()) { bottom() } },
    ) { pad -> Box(Modifier.padding(pad).fillMaxSize()) { content() } }
}

@Composable
fun PlaylistCardsContent(
    cards: List<PlayerPlaylistCard>,
    loading: Boolean,
    folderName: String?,
    onOpen: (String) -> Unit,
    onPickFolder: () -> Unit,
    coverOf: (Song) -> Bitmap? = { null },
) {
    when {
        loading && cards.isEmpty() -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(); Spacer(Modifier.height(8.dp)); Text(stringResource(R.string.playlists_loading))
        }
        cards.isEmpty() -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.player_empty), textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            FilledTonalButton(onClick = onPickFolder) { Text(stringResource(R.string.player_pick_folder)) }
            folderName?.let { Text(stringResource(R.string.player_folder, it), style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.padding(top = 6.dp)) }
        }
        else -> LazyColumn(Modifier.fillMaxSize()) {
            items(cards, key = { it.key }) { c ->
                Row(Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(c.key) }).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PlaylistCollage(c.covers, 64.dp, coverOf)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (c.unreadable) stringResource(R.string.playlist_unreadable)
                            else stringResource(R.string.player_playlist_info, c.count, formatPlaybackTime(c.totalMs)) +
                                (if (c.missing > 0) " · " + stringResource(R.string.player_missing, c.missing) else ""),
                            style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            item(key = "folder") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    TextButton(onClick = onPickFolder) { Text(stringResource(R.string.player_pick_folder)) }
                    folderName?.let { Text(stringResource(R.string.player_folder, it), style = MaterialTheme.typography.labelSmall, color = muted) }
                }
            }
        }
    }
}

/** 2x2 cover collage (one cover fills the square when the playlist has fewer than 4 songs). */
@Composable
fun PlaylistCollage(covers: List<Song>, size: Dp, coverOf: (Song) -> Bitmap? = { null }) {
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
        when {
            covers.isEmpty() -> Icon(Icons.AutoMirrored.Filled.List, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            covers.size < 4 -> SongCoverArt(covers[0], Modifier.fillMaxSize(), override = coverOf(covers[0]))
            else -> Column(Modifier.fillMaxSize()) {
                for (r in 0..1) Row(Modifier.weight(1f).fillMaxWidth()) {
                    for (c in 0..1) {
                        val s = covers[r * 2 + c]
                        SongCoverArt(s, Modifier.weight(1f).fillMaxHeight(), override = coverOf(s))
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistSongsContent(
    songs: List<Song>,
    totalMs: Long,
    missing: Int,
    currentId: Long?,
    playing: Boolean,
    onPlay: (Int) -> Unit,
    onLongPress: (Song) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    coverOf: (Song) -> Bitmap? = { null },
) {
    val haptic = LocalHapticFeedback.current
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "head") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(stringResource(R.string.player_playlist_info, songs.size, formatPlaybackTime(totalMs)) +
                    (if (missing > 0) " · " + stringResource(R.string.player_missing, missing) else ""),
                    style = MaterialTheme.typography.bodySmall, color = muted)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onPlayAll, enabled = songs.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.player_play_all))
                    }
                    FilledTonalButton(onClick = onShuffle, enabled = songs.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Icon(PlayerIcons.Shuffle, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.player_shuffle_all))
                    }
                }
                Text(stringResource(R.string.player_hint), style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.padding(top = 6.dp))
            }
            HorizontalDivider()
        }
        if (songs.isEmpty()) item(key = "none") {
            Row(Modifier.fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Warning, null, tint = muted); Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.player_playlist_empty), color = muted)
            }
        }
        itemsIndexed(songs, key = { _, s -> s.id }) { i, s ->
            val current = s.id == currentId
            val accent = MaterialTheme.colorScheme.primary
            Row(Modifier.fillMaxWidth()
                .combinedClickable(onClick = { onPlay(i) }, onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLongPress(s) })
                .background(if (current) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.Transparent)
                .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp), Alignment.Center) {
                    SongCoverArt(s, Modifier.fillMaxSize(), override = coverOf(s))
                    if (current) Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.45f)), Alignment.Center) {
                        Icon(if (playing) PlayerIcons.Pause else Icons.Default.PlayArrow, null, tint = androidx.compose.ui.graphics.Color.White)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.title?.takeIf { it.isNotBlank() } ?: s.displayName.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = if (current) FontWeight.Bold else FontWeight.Normal, color = if (current) accent else MaterialTheme.colorScheme.onSurface)
                    Text(s.artist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: s.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = muted)
                }
                Spacer(Modifier.width(8.dp))
                Text(formatPlaybackTime(s.durationMs), style = MaterialTheme.typography.labelMedium, color = muted)
            }
        }
    }
}
