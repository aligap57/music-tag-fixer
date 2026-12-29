@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package ir.musictag.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Library tools: duplicates, songs without a cover, songs without lyrics. Files are only deleted after confirmation. */
@Composable
fun LibraryToolsScreen(vm: MainViewModel) {
    val browse = vm.browse
    BackHandler { vm.stopTools(); vm.libraryToolsOpen.value = false }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var exact by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Song?>(null) }
    val busy = vm.toolsBusy.value
    val (done, total) = vm.toolsProgress.value
    LaunchedEffect(Unit) { if (vm.toolsDupes.value == null && !busy) vm.findDuplicates(false) }
    confirmDelete?.let { s ->
        AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.tools_delete_title)) },
            text = { Text(stringResource(R.string.tools_delete_text, s.path ?: s.displayName)) },
            confirmButton = { TextButton(onClick = { vm.deleteSongFile(s); confirmDelete = null }) {
                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } })
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { vm.stopTools(); vm.libraryToolsOpen.value = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.playlist_back)) } },
                    title = { Text(stringResource(R.string.library_tools), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    actions = {
                        TextButton(onClick = { vm.askRenameFromTags(vm.songs.value) },
                            enabled = vm.songs.value.isNotEmpty() && !busy && !vm.renameTagsRunning.value) {
                            Text(stringResource(R.string.rename_tags), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    colors = appBarColors(), windowInsets = WindowInsets.statusBars,
                )
            },
            contentWindowInsets = WindowInsets(0),
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                    for ((i, res) in listOf(R.string.tools_duplicates, R.string.tools_no_cover, R.string.tools_no_lyrics).withIndex()) {
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(res), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) })
                    }
                }
                if (busy) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        if (total > 0) {
                            Text(stringResource(R.string.tools_scanning, done, total), style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                        TextButton(onClick = { vm.stopTools() }) { Text(stringResource(R.string.cancel)) }
                    }
                }
                when (tab) {
                    0 -> {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.tools_exact), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Switch(checked = exact, onCheckedChange = { exact = it })
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.tools_hint_dups), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            FilledTonalButton(onClick = { vm.findDuplicates(exact) }, enabled = !busy) { Text(stringResource(R.string.tools_scan), maxLines = 1, softWrap = false) }
                        }
                        val groups = vm.toolsDupes.value.orEmpty()
                        Text(stringResource(R.string.tools_groups, groups.size, groups.sumOf { it.size }), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        if (groups.isEmpty() && !busy && vm.toolsDupes.value != null) EmptyTools()
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(groups, key = { g -> g.joinToString(",") { it.id.toString() } }) { g ->
                                Surface(modifier = Modifier.darkMetallicBorder(MaterialTheme.shapes.large), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                                    Column(Modifier.padding(vertical = 6.dp)) {
                                        for (s in g) ToolSongRow(vm, s, exactBadge = s.id in vm.toolsExactIds.value, showDetails = true,
                                            onDelete = { confirmDelete = s })
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val list = (if (tab == 1) vm.toolsNoCover.value else vm.toolsNoLyrics.value)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (list == null) "" else stringResource(R.string.tools_count, list.size), style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = { vm.scanCoversAndLyrics() }, enabled = !busy) { Text(stringResource(R.string.tools_scan), maxLines = 1, softWrap = false) }
                        }
                        if (!list.isNullOrEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { browse.select(list.map { it.id }) }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.select_all), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            Button(onClick = { vm.fix(list) }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.fix_all, list.size), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (list != null && list.isEmpty() && !busy) EmptyTools()
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 6.dp)) {
                            items(list.orEmpty(), key = { it.id }) { s -> ToolSongRow(vm, s) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyTools() {
    Text(stringResource(R.string.tools_empty), color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(24.dp))
}

@Composable
private fun ToolSongRow(vm: MainViewModel, s: Song, exactBadge: Boolean = false, showDetails: Boolean = false, onDelete: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().clickable { vm.browse.openDetail(s.id) }.padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SongCoverArt(s, Modifier.size(44.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.title?.takeIf { it.isNotBlank() } ?: s.displayName.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(s.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }, formatPlaybackTime(s.durationMs),
                if (showDetails) "\u200E%.1f MB".format(java.util.Locale.ROOT, s.sizeBytes / 1_048_576.0) else null).joinToString(" · "),
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (showDetails) Text(s.path ?: s.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (exactBadge) Text(stringResource(R.string.tools_exact_badge), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
        }
        FilledTonalButton(onClick = { vm.fix(listOf(s)) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(stringResource(R.string.fix_one), maxLines = 1, softWrap = false)
        }
        if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, stringResource(R.string.tools_delete_file), tint = MaterialTheme.colorScheme.error) }
    }
}
