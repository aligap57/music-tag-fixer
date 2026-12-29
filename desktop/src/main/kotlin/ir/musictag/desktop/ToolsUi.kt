package ir.musictag.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun ToolsScreen(model: AppModel) {
    val c = MaterialTheme.colorScheme
    var exact by remember { mutableStateOf(false) }
    var trash by remember { mutableStateOf<SongItem?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (model.canGoBack) BackButton({ model.goBack() }, label = null)
            Text(S.tools, style = MaterialTheme.typography.headlineSmall)
        }
        Text(S.toolsSub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        if (model.toolsBusy) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (d, t) = model.toolsProgress
                LinearProgressIndicator(progress = { if (t == 0) 0f else d.toFloat() / t }, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(10.dp))
                Text("$d / $t", style = MaterialTheme.typography.labelMedium)
                TextButton(onClick = { model.stopTools() }) { Text(S.stop) }
            }
        }
        Spacer(Modifier.height(12.dp))
        SettingsCard(S.renameTags) {
            Text(S.renameTagsSub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                val selected = model.selectedSongs()
                val visible = model.visibleSongs()
                Button(enabled = !model.renameTagsBlocked && visible.isNotEmpty(),
                    onClick = { model.askRenameFromTags(visible) }) {
                    Text(S.renameTags + " (" + visible.size + ")")
                }
                if (selected.isNotEmpty()) OutlinedButton(enabled = !model.renameTagsBlocked,
                    onClick = { model.askRenameFromTags(selected) }) {
                    Text(S.renameTagsSelected + " (" + selected.size + ")")
                }
            }
        }
        SettingsCard(S.duplicates) {
            Text(S.duplicatesSub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(exact, { exact = it }); Text(S.exactCopies, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Button(enabled = !model.toolsBusy && model.songs.isNotEmpty(), onClick = { model.findDuplicates(exact) }) { Text(S.findDuplicates) }
            }
            model.dupes?.let { groups ->
                if (groups.isEmpty()) Text(S.noDuplicates, style = MaterialTheme.typography.bodyMedium, color = LocalStatusColors.current.success)
                groups.forEach { g ->
                    Card(colors = CardDefaults.cardColors(containerColor = c.surfaceContainerHigh), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.padding(10.dp)) {
                            g.forEach { s -> ToolRow(model, s, extra = if (s.id in model.exactIds) S.exactCopy else null, onTrash = { trash = s }) }
                        }
                    }
                }
            }
        }
        SettingsCard(S.missingCoverLyrics) {
            Text(S.missingCoverLyricsSub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Row { Spacer(Modifier.weight(1f)); Button(enabled = !model.toolsBusy && model.songs.isNotEmpty(), onClick = { model.scanCoversAndLyrics() }) { Text(S.scan) } }
            model.noCover?.let { list ->
                SectionTitle(S.noCoverCount.format(list.size))
                if (list.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !model.running, onClick = { model.fix(list) }) { Text(S.fixThese) }
                    OutlinedButton(onClick = { model.clearSelection(); model.selectAll(list); model.navigateTo(Section.LIBRARY) }) { Text(S.selectInLibrary) }
                }
                list.take(200).forEach { ToolRow(model, it) }
            }
            model.noLyrics?.let { list ->
                SectionTitle(S.noLyricsCount.format(list.size))
                if (list.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { model.clearSelection(); model.selectAll(list); model.navigateTo(Section.LIBRARY) }) { Text(S.selectInLibrary) }
                }
                list.take(200).forEach { ToolRow(model, it) }
            }
        }
    }
    trash?.let { s ->
        ConfirmDialog(S.moveToTrash, S.moveToTrashText.format(s.displayName), S.moveToTrash, { trash = null }) { model.moveToTrash(s) }
    }
}

@Composable
private fun ToolRow(model: AppModel, s: SongItem, extra: String? = null, onTrash: (() -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        SongCover(s, 36.dp, RoundedCornerShape(7.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(s.title + (if (s.artist.isNotBlank()) " — " + s.artist else ""), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(s.file.absolutePath, formatTime(s.durationMs), "%.1f MB".format(s.sizeBytes / 1048576.0), extra).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = { model.player.playSongs(listOf(s)) }) { Text(S.play) }
        TextButton(onClick = { model.focused = s; model.detailTab = 0; model.navigateTo(Section.LIBRARY) }) { Text(S.open) }
        if (onTrash != null) TextButton(onClick = onTrash) { Text(S.moveToTrash, color = LocalStatusColors.current.danger) }
    }
}
