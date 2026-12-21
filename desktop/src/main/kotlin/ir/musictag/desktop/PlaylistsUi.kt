package ir.musictag.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.musictag.core.M3uWriter

@Composable
fun PlaylistsScreen(model: AppModel) {
    val pm = model.playlists
    val selectedPath = model.selectedPlaylistPath
    var creating by remember { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(300.dp).fillMaxHeight().background(c.surfaceContainerLowest).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (model.canGoBack) BackButton({ model.goBack() }, label = null)
                Text(S.playlists, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                if (pm.loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            Text(S.playlistFolderIs.format(pm.folder()?.absolutePath ?: "—"), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                Button(onClick = { creating = true }) { Text(S.newPlaylist) }
                OutlinedButton(onClick = { pickFolder(S.choosePlaylistFolder)?.let { pm.setFolder(it) } }) { Text(S.folder) }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(pm.lists, key = { it.file.path }) { pl ->
                    val sel = pl.file.path == selectedPath
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (sel) c.secondaryContainer else Color.Transparent)
                            .clickable { model.selectedPlaylistPath = pl.file.path }.padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(pl.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val n = pl.songIds.count { it != null }
                        Text(S.playlistCounts.format(n, pl.missing) + " · " + pl.file.extension, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    }
                }
            }
            TextButton(onClick = { pm.reload() }) { Text(S.rescan) }
        }
        VerticalDivider()
        val view = pm.lists.firstOrNull { it.file.path == selectedPath }
        if (view == null) {
            EmptyState(if (pm.lists.isEmpty()) S.noPlaylists else S.pickPlaylist, S.playlistsHint)
        } else {
            PlaylistEditor(model, view) { model.selectedPlaylistPath = null }
        }
    }
    if (creating) TextInputDialog(S.newPlaylist, "", S.create, { creating = false }) { name ->
        pm.create(name, model.selectedSongs())
        model.playlists.folder()?.let { model.selectedPlaylistPath = java.io.File(it, M3uWriter.fileNameFor(name)).canonicalPath }
    }
}

@Composable
private fun PlaylistEditor(model: AppModel, view: PlaylistView, onGone: () -> Unit) {
    val pm = model.playlists
    val c = MaterialTheme.colorScheme
    var rows by remember(view) { mutableStateOf(pm.rowsOf(view)) }
    val original = remember(view) { pm.rowsOf(view) }
    val dirty = rows != original
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var dragIndex by remember { mutableStateOf(-1) }
    var dragOffset by remember { mutableStateOf(0f) }
    val rowHeightPx = 60f
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(view.name, style = MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val total = rows.sumOf { it.song?.durationMs ?: 0L }
                Text(S.playlistSummary.format(rows.size, formatTime(total)) + (if (!view.editable) " · " + S.savesAsM3u8 else ""),
                    style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            Button(onClick = { model.player.playSongs(rows.mapNotNull { it.song }.distinctBy { it.id }); model.navigateTo(Section.PLAYER, tab = 0) }, enabled = rows.any { it.song != null }) { Text(S.playAll) }
            Spacer(Modifier.width(6.dp))
            OutlinedButton(onClick = {
                if (!model.player.shuffle) model.player.toggleShuffle()
                model.player.playSongs(rows.mapNotNull { it.song }.distinctBy { it.id }); model.navigateTo(Section.PLAYER, tab = 0)
            }, enabled = rows.any { it.song != null }) { Text(S.shuffle) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 10.dp)) {
            Button(enabled = dirty, onClick = { pm.save(view, rows) }) { Text(S.save) }
            OutlinedButton(enabled = dirty, onClick = { rows = original }) { Text(S.revert) }
            OutlinedButton(enabled = model.selected.isNotEmpty(), onClick = {
                val have = rows.mapNotNull { it.song?.id }.toSet()
                val add = model.selectedSongs().filter { it.id !in have }
                var k = (rows.maxOfOrNull { it.key } ?: 0L) + 1
                rows = rows + add.map { s -> PlRow(k++, s, s.file.absolutePath, null, null) }
            }) { Text(S.addSelectedSongs.format(model.selectedSongs().size)) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { renaming = true }) { Text(S.rename) }
            TextButton(onClick = { deleting = true }) { Text(S.delete, color = LocalStatusColors.current.danger) }
        }
        Text(S.dragHint, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(rows, key = { _, r -> r.key }) { i, r ->
                val s = r.song
                val dragging = i == dragIndex
                Row(
                    Modifier.fillMaxWidth().height(56.dp).padding(vertical = 2.dp)
                        .graphicsLayer { translationY = if (dragging) dragOffset else 0f; shadowElevation = if (dragging) 8f else 0f }
                        .clip(RoundedCornerShape(10.dp)).background(if (dragging) c.surfaceContainerHighest else c.surfaceContainerLow)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Menu, S.dragToReorder, tint = c.onSurfaceVariant, modifier = Modifier.size(22.dp).pointerInput(r.key) {
                        detectDragGestures(
                            onDragStart = { dragIndex = rows.indexOfFirst { it.key == r.key }; dragOffset = 0f },
                            onDragEnd = { dragIndex = -1; dragOffset = 0f },
                            onDragCancel = { dragIndex = -1; dragOffset = 0f },
                        ) { change, amount ->
                            change.consume()
                            dragOffset += amount.y
                            val from = dragIndex
                            if (from < 0) return@detectDragGestures
                            if (dragOffset > rowHeightPx && from < rows.lastIndex) { rows = M3uWriter.move(rows, from, from + 1); dragIndex = from + 1; dragOffset -= rowHeightPx }
                            else if (dragOffset < -rowHeightPx && from > 0) { rows = M3uWriter.move(rows, from, from - 1); dragIndex = from - 1; dragOffset += rowHeightPx }
                        }
                    })
                    Spacer(Modifier.width(8.dp))
                    if (s != null) SongCover(s, 38.dp, RoundedCornerShape(7.dp)) else Box(Modifier.size(38.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s?.title ?: (r.title ?: r.path.substringAfterLast('/')), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (s == null) c.onSurfaceVariant else c.onSurface)
                        Text(if (s == null) S.notInLibrary else s.artist, style = MaterialTheme.typography.bodySmall,
                            color = if (s == null) LocalStatusColors.current.warning else c.onSurfaceVariant, maxLines = 1)
                    }
                    if (s != null) TextButton(onClick = { model.player.playSongs(rows.mapNotNull { it.song }.distinctBy { it.id }, s) }) { Text(S.play) }
                    IconButton(onClick = { rows = M3uWriter.move(rows, i, i - 1) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, S.moveUp) }
                    IconButton(onClick = { rows = M3uWriter.move(rows, i, i + 1) }, enabled = i < rows.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, S.moveDown) }
                    IconButton(onClick = { rows = rows.filterIndexed { j, _ -> j != i } }) { Icon(Icons.Filled.Close, S.remove) }
                }
            }
        }
    }
    if (renaming) TextInputDialog(S.rename, view.name, S.save, { renaming = false }) { pm.rename(view, it); onGone() }
    if (deleting) ConfirmDialog(S.deletePlaylist, S.deletePlaylistText.format(view.file.name), S.delete, { deleting = false }) { pm.delete(view); onGone() }
}
