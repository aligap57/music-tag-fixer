@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package ir.musictag.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import ir.musictag.core.M3uWriter

/** "Add to playlist": existing .m3u/.m3u8 playlists, or a new one. */
@Composable
fun AddToPlaylistDialog(vm: MainViewModel, ids: List<Long>, onDismiss: () -> Unit) {
    LaunchedEffect(Unit) { vm.loadPlayerLists() }
    var newOpen by remember { mutableStateOf(false) }
    if (newOpen) { NewPlaylistDialog(vm, ids) { newOpen = false; onDismiss() }; return }
    val lists = vm.playerLists.value.filter { !it.unreadable }
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onDismiss,
        icon = { Icon(AppIcons.PlaylistAdd, null) },
        title = { Text(stringResource(R.string.playlist_choose)) },
        text = {
            Column {
                Text(stringResource(R.string.tools_count, ids.size), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = { newOpen = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null, Modifier.size(IconSize.Small)); Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.playlist_new), maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.height(8.dp))
                if (vm.playerListsLoading.value && lists.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (lists.isEmpty()) Text(stringResource(R.string.playlist_none_editable), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(lists, key = { it.key }) { p ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !vm.playlistBusy.value) { vm.addToPlaylist(p, ids); onDismiss() }
                            .padding(vertical = 12.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(AppIcons.QueueMusic, null, Modifier.size(IconSize.Medium), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text(stringResource(R.string.tools_count, p.foundIds.size), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

/** Name a new .m3u8; saved in the playlist folder, or wherever the user picks in the system "Save as" screen. */
@Composable
fun NewPlaylistDialog(vm: MainViewModel, ids: List<Long>, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PlaylistWriter.MIME)) { uri ->
        if (uri != null) vm.createPlaylist(name, ids, uri)
        onDismiss()
    }
    val needsPicker = remember { vm.newPlaylistNeedsPicker() }
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlist_new)) },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it.take(100) }, singleLine = true,
                    label = { Text(stringResource(R.string.playlist_name)) }, modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape))
                if (needsPicker) Text(stringResource(R.string.playlist_new_where), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                if (needsPicker) picker.launch(M3uWriter.fileNameFor(name)) else { vm.createPlaylist(name, ids); onDismiss() }
            }) { Text(stringResource(R.string.playlist_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
fun RenamePlaylistDialog(vm: MainViewModel, view: PlaylistView, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(view.name) }
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlist_rename)) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it.take(100) }, singleLine = true,
            label = { Text(stringResource(R.string.playlist_name)) }, modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape)) },
        confirmButton = { TextButton(enabled = name.isNotBlank() && name != view.name, onClick = { vm.renamePlaylist(view, name); onDismiss() }) {
            Text(stringResource(R.string.playlist_rename)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
fun DeletePlaylistDialog(vm: MainViewModel, view: PlaylistView, onDismiss: () -> Unit) {
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.playlist_delete_title)) },
        text = { Text(stringResource(R.string.playlist_delete_text, view.fileName ?: view.name)) },
        confirmButton = { TextButton(onClick = { vm.deletePlaylist(view); onDismiss() }) {
            Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.cancel)) } })
}

/** Reorder (drag ≡) and remove songs; written only when the user taps Save. */
@Composable
fun PlaylistEditor(vm: MainViewModel, view: PlaylistView, onClose: () -> Unit) {
    val songs = vm.songs.value
    val byId = remember(songs) { songs.associateBy { it.id } }
    var rows by remember(view.key) { mutableStateOf(PlaylistWriter.rowsOf(view, byId)) }
    var dirty by remember(view.key) { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    BackHandler { if (dirty) confirmDiscard = true else onClose() }
    if (confirmDiscard) AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = { confirmDiscard = false },
        title = { Text(stringResource(R.string.playlist_discard_title)) },
        confirmButton = { TextButton(onClick = { confirmDiscard = false; onClose() }) { Text(stringResource(R.string.playlist_discard)) } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.cancel)) } })
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { if (dirty) confirmDiscard = true else onClose() }) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) } },
                title = { Text(view.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold) },
                actions = {
                    Button(onClick = { vm.savePlaylist(view, rows); onClose() }, enabled = dirty && !vm.playlistBusy.value,
                        modifier = Modifier.padding(end = 8.dp)) { Text(stringResource(R.string.playlist_save), maxLines = 1, softWrap = false) }
                },
                colors = appBarColors(), windowInsets = WindowInsets.statusBars,
            )
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), state = listState) {
            item(key = "hint") {
                Text(stringResource(R.string.playlist_edit_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            itemsIndexed(rows, key = { _, r -> r.key }) { _, row ->
                val dragging = row.key == dragKey
                Row(
                    Modifier.fillMaxWidth().zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f; shadowElevation = if (dragging) 8f else 0f }
                        .background(if (dragging) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                        .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(48.dp).pointerInput(row.key) {
                        detectDragGestures(
                            onDragStart = { dragKey = row.key; dragOffset = 0f; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                            onDragEnd = { dragKey = null; dragOffset = 0f },
                            onDragCancel = { dragKey = null; dragOffset = 0f },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount.y
                                val info = listState.layoutInfo.visibleItemsInfo
                                val cur = info.firstOrNull { it.key == dragKey } ?: return@detectDragGestures
                                val center = cur.offset + cur.size / 2f + dragOffset
                                val target = info.firstOrNull { it.key != dragKey && it.key != "hint" && center >= it.offset && center <= it.offset + it.size }
                                    ?: return@detectDragGestures
                                val from = rows.indexOfFirst { it.key == dragKey }
                                val to = rows.indexOfFirst { it.key == target.key }
                                if (from >= 0 && to >= 0) {
                                    rows = M3uWriter.move(rows, from, to)
                                    dragOffset += (cur.offset - target.offset)
                                    dirty = true
                                }
                            },
                        )
                    }, contentAlignment = Alignment.Center) {
                        Icon(AppIcons.DragHandle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    when (row) {
                        is PlaylistWriter.Row.Track -> {
                            SongCoverArt(row.song, Modifier.size(44.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.song.title?.takeIf { it.isNotBlank() } ?: row.song.displayName.substringBeforeLast('.'),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(row.song.artist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: row.song.displayName, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        is PlaylistWriter.Row.Missing -> {
                            Box(Modifier.size(44.dp), Alignment.Center) { Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.title ?: row.raw.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(stringResource(R.string.entry_not_found), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    IconButton(onClick = { rows = rows.filter { it.key != row.key }; dirty = true }) {
                        Icon(Icons.Default.Close, stringResource(R.string.playlist_remove_song))
                    }
                }
            }
        }
    }
}
