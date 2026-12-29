@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)

package ir.musictag.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.musictag.core.Tagger
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(model: AppModel) {
    if (model.folders.isEmpty() && model.songs.isEmpty()) {
        EmptyState(S.welcomeTitle, S.dropHint + "\n" + S.formats) {
            Button(onClick = { pickFolder(S.pickFolder)?.let { model.addFolder(it) } }) { Text(S.pickFolder) }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        LibraryHeader(model)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            SongList(model, Modifier.weight(1f).fillMaxHeight())
            val f = model.focused
            if (f != null && model.songs.any { it.id == f.id }) {
                VerticalDivider()
                SongDetail(model, f, Modifier.width(430.dp).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun LibraryHeader(model: AppModel) {
    val c = MaterialTheme.colorScheme
    val selected = model.selectedSongs()
    val focus = remember { FocusRequester() }
    LaunchedEffect(model.focusSearch) { if (model.focusSearch > 0) runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 18.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(S.library, style = MaterialTheme.typography.headlineSmall)
                val sub = if (model.loading) S.loadingSongs.format(model.loadProgress.first, model.loadProgress.second)
                else S.songsInFolders.format(model.songs.size, model.folders.size)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
            OutlinedTextField(
                model.query, { model.query = it },
                placeholder = { Text(S.search, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (model.query.isNotEmpty()) IconButton(onClick = { model.query = "" }) { Icon(Icons.Filled.Close, S.clear) } },
                singleLine = true, shape = RoundedCornerShape(50),
                modifier = Modifier.width(300.dp).focusRequester(focus).trackTextFocus(),
            )
            Spacer(Modifier.width(12.dp))
            if (model.running) {
                OutlinedButton(onClick = { model.stop() }) { Text(S.stop) }
            } else {
                Button(
                    onClick = { if (selected.isNotEmpty()) model.fix(selected) else model.fix(model.fixAllTargets()) },
                    enabled = selected.isNotEmpty() || model.fixAllTargets().isNotEmpty(),
                ) { Text(if (selected.isNotEmpty()) S.fixSelected.format(selected.size) else S.fixAll.format(model.fixAllTargets().size)) }
            }
            LibraryMenu(model, selected)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val reviews = model.songs.count { it.status == SongStatus.Review }
            val filters = buildList {
                add(LibraryFilter.ALL to S.filterAll); add(LibraryFilter.MISSING to S.filterMissing)
                add(LibraryFilter.FIXED to S.filterFixed); add(LibraryFilter.PLAYLISTS to S.filterPlaylists)
                if (reviews > 0 || model.filter == LibraryFilter.REVIEW) add(LibraryFilter.REVIEW to S.filterReview.format(reviews))
            }
            filters.forEach { (f, label) ->
                FilterChip(selected = model.filter == f, onClick = { model.filter = f }, label = { Text(label) })
            }
            Spacer(Modifier.weight(1f))
            if (selected.isNotEmpty()) {
                Text(S.selectedCount.format(selected.size), style = MaterialTheme.typography.labelLarge, color = c.primary)
                TextButton(onClick = { model.askRenameFromTags(selected) }, enabled = !model.renameTagsBlocked) { Text(S.renameTags) }
                TextButton(onClick = { model.clearSelection() }) { Text(S.clearSelection) }
            }
        }
    }
}

@Composable
private fun LibraryMenu(model: AppModel, selected: List<SongItem>) {
    var open by remember { mutableStateOf(false) }
    var newPl by remember { mutableStateOf(false) }
    var addTo by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, S.more) }
        DropdownMenu(open, { open = false }) {
            val targets = selected.ifEmpty { model.visibleSongs() }
            DropdownMenuItem(text = { Text(S.addFolder) }, onClick = { open = false; pickFolder(S.pickFolder)?.let { model.addFolder(it) } })
            DropdownMenuItem(text = { Text(S.addFiles) }, onClick = {
                open = false
                pickFiles(S.addFiles, ir.musictag.core.Tagger.supportedExtensions).takeIf { it.isNotEmpty() }?.let { model.addPaths(it) }
            })
            DropdownMenuItem(text = { Text(S.rescan) }, onClick = { open = false; model.reload() })
            HorizontalDivider()
            DropdownMenuItem(text = { Text(S.playSelection) }, enabled = targets.isNotEmpty(), onClick = { open = false; model.player.playSongs(targets); model.navigateTo(Section.PLAYER, tab = 0) })
            DropdownMenuItem(text = { Text(S.addToQueue) }, enabled = targets.isNotEmpty(), onClick = { open = false; model.player.enqueue(targets) })
            DropdownMenuItem(text = { Text(S.addToPlaylist) }, enabled = selected.isNotEmpty(), onClick = { open = false; addTo = true })
            DropdownMenuItem(text = { Text(S.newPlaylistFromSelection) }, enabled = selected.isNotEmpty(), onClick = { open = false; newPl = true })
            HorizontalDivider()
            DropdownMenuItem(text = { Text(S.fullScanSelected) }, enabled = selected.isNotEmpty() && !model.running, onClick = { open = false; model.fix(selected, fullScan = true) })
            val allVisible = model.visibleSongs()
            if (selected.isNotEmpty()) DropdownMenuItem(text = { Text(S.renameTags + " (" + selected.size + ")") },
                enabled = !model.renameTagsBlocked, onClick = { open = false; model.askRenameFromTags(selected) })
            DropdownMenuItem(text = { Text((if (selected.isNotEmpty()) S.renameTagsVisible else S.renameTags) + " (" + allVisible.size + ")") },
                enabled = allVisible.isNotEmpty() && !model.renameTagsBlocked, onClick = { open = false; model.askRenameFromTags(allVisible) })
            DropdownMenuItem(text = { Text(S.cleanAdsIn.format(targets.size)) }, enabled = targets.isNotEmpty(), onClick = { open = false; model.cleanAds(targets) })
            HorizontalDivider()
            DropdownMenuItem(text = { Text(S.selectAllVisible) }, onClick = { open = false; model.selectAll(model.visibleSongs()) })
            DropdownMenuItem(text = { Text(S.clearSelection) }, onClick = { open = false; model.clearSelection() })
        }
    }
    if (newPl) TextInputDialog(S.newPlaylist, "", S.create, { newPl = false }) { model.playlists.create(it, selected) }
    if (addTo) AddToPlaylistDialog(model, selected) { addTo = false }
}

@Composable
fun AddToPlaylistDialog(model: AppModel, songs: List<SongItem>, onDismiss: () -> Unit) {
    var create by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.addToPlaylist) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                model.playlists.lists.forEach { pl ->
                    Text(pl.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable { model.playlists.addTo(pl, songs); onDismiss() }.padding(10.dp))
                }
                if (model.playlists.lists.isEmpty()) Text(S.noPlaylists, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { create = true }) { Text(S.newPlaylist) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.cancel) } },
    )
    if (create) TextInputDialog(S.newPlaylist, "", S.create, { create = false; onDismiss() }) { model.playlists.create(it, songs) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongList(model: AppModel, modifier: Modifier) {
    val list = model.visibleSongs()
    if (list.isEmpty()) {
        Box(modifier) { EmptyState(if (model.loading) S.loading else S.noSongs, if (model.loading) null else S.formats) }
        return
    }
    val state = rememberLazyListState()
    Box(modifier) {
        LazyColumn(state = state, contentPadding = PaddingValues(start = 12.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
            items(list, key = { it.id }) { item -> SongRow(model, item) }
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(model: AppModel, item: SongItem) {
    val c = MaterialTheme.colorScheme
    val focused = model.focused?.id == item.id
    val playing = model.player.current?.id == item.id
    val checked = model.selected[item.id] == true
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
            .background(if (focused) c.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .combinedClickable(
                onClick = { model.focused = item },
                onDoubleClick = { model.player.playSongs(model.visibleSongs(), item) },
            )
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, { model.toggleSelect(item) })
        SongCover(item, 44.dp, RoundedCornerShape(8.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                    color = if (playing) c.primary else c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (item.fixed && item.status == SongStatus.Idle) { Spacer(Modifier.width(6.dp)); FixedBadge() }
            }
            val sub = listOf(item.artist, item.current.album.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { item.displayName }
            Text(sub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        StatusIndicator(item)
        Spacer(Modifier.width(10.dp))
        Text(formatTime(item.durationMs), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
        IconButton(onClick = { model.player.playSongs(model.visibleSongs(), item) }) {
            Icon(Icons.Filled.PlayArrow, S.play, tint = c.onSurfaceVariant)
        }
    }
}

@Composable
fun StatusIndicator(item: SongItem) {
    val st = LocalStatusColors.current
    val c = MaterialTheme.colorScheme
    when {
        item.status.working || item.status == SongStatus.Queued -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.status.working) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(item.message.ifBlank { S.queued }, style = MaterialTheme.typography.labelMedium, color = c.primary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
            }
        }
        item.status == SongStatus.Done -> StatusChip(S.done, st.success)
        item.status == SongStatus.Review -> StatusChip(S.review, st.warning)
        item.status == SongStatus.NotFound -> StatusChip(S.notFound, st.warning)
        item.status == SongStatus.CheckIt -> StatusChip(S.checkItShort, st.warning)
        item.status == SongStatus.Error -> StatusChip(S.error, st.danger)
        item.status == SongStatus.Stopped -> StatusChip(S.stopped, c.onSurfaceVariant)
        item.rejected -> StatusChip(S.rejected, c.onSurfaceVariant)
        else -> {}
    }
}

@Composable
private fun SongDetail(model: AppModel, item: SongItem, modifier: Modifier) {
    val c = MaterialTheme.colorScheme
    Column(modifier.background(c.surfaceContainerLowest)) {
        val tabs = listOf(S.tabInfo, S.tabTags, S.tabLyrics)
        TabRow(selectedTabIndex = model.detailTab, containerColor = Color.Transparent) {
            tabs.forEachIndexed { i, t -> Tab(selected = model.detailTab == i, onClick = { model.detailTab = i }, text = { Text(t) }) }
        }
        when (model.detailTab) {
            0 -> InfoTab(model, item)
            1 -> TagsTab(model, item)
            else -> LyricsTab(model, item)
        }
    }
}

@Composable
private fun InfoTab(model: AppModel, item: SongItem) {
    val c = MaterialTheme.colorScheme
    val st = LocalStatusColors.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            SongCover(item, 132.dp, RoundedCornerShape(16.dp), px = 400)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (item.artist.isNotBlank()) Text(item.artist, style = MaterialTheme.typography.titleSmall, color = c.primary)
                item.current.album?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant) }
                Text(listOfNotNull(item.current.year, item.current.genre, item.ext.uppercase(), formatTime(item.durationMs)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                StatusIndicator(item)
                item.marker?.let { m ->
                    Text(S.fixedOn.format(m.date, m.source ?: "—"), style = MaterialTheme.typography.bodySmall, color = st.success)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(item.file.absolutePath, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        if (item.status == SongStatus.Error || item.status == SongStatus.CheckIt || item.status == SongStatus.NotFound) {
            if (item.message.isNotBlank()) Text(item.message, style = MaterialTheme.typography.bodySmall,
                color = if (item.status == SongStatus.Error) st.danger else st.warning, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(14.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { model.player.playSongs(model.visibleSongs(), item) }) { Text(S.play) }
            FilledTonalButton(onClick = { model.fix(listOf(item)) }, enabled = !model.running) { Text(if (item.fixed) S.fixAgain else S.fix) }
            OutlinedButton(onClick = { model.fix(listOf(item), fullScan = true) }, enabled = !model.running) { Text(S.fullScan) }
            OutlinedButton(onClick = { model.cleanAds(listOf(item)) }) { Text(S.cleanAds) }
            OutlinedButton(onClick = { model.player.enqueue(listOf(item)) }) { Text(S.addToQueue) }
            OutlinedButton(onClick = { revealInFinder(item.file) }) { Text(S.showInFinder) }
            if (item.rejected) OutlinedButton(onClick = { model.clearRejected(item) }) { Text(S.clearRejected) }
        }
        val cands = (listOfNotNull(item.proposed) + item.candidates).distinctBy { listOf(it.title, it.artist, it.album, it.source) }
        if (item.status == SongStatus.Review && cands.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            SectionTitle(S.reviewTitle)
            item.reviewReason?.let { Text(S.reviewWhy.format(it), style = MaterialTheme.typography.bodySmall, color = st.warning) }
            Text(S.current + ": " + listOfNotNull(item.current.artist, item.current.title).joinToString(" – ").ifBlank { item.displayName },
                style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
            cands.forEach { cand ->
                Card(colors = CardDefaults.cardColors(containerColor = c.surfaceContainerHigh), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        BytesCover(cand.coverData, 48.dp, RoundedCornerShape(8.dp), cand.title, px = 120)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cand.title ?: "—", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(cand.artist, cand.album, cand.year).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                            Text(S.source + ": " + (cand.source ?: "—"), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            val idx = item.candidates.indexOf(cand)
                            if (idx >= 0) model.acceptCandidate(item, idx) else { item.candidates = listOf(cand) + item.candidates; model.acceptCandidate(item, 0) }
                        }) { Text(S.accept) }
                    }
                }
            }
            OutlinedButton(onClick = { model.reject(item) }, modifier = Modifier.padding(top = 6.dp)) { Text(S.rejectKeep) }
        } else if (item.proposed != null && item.status != SongStatus.Done) {
            Spacer(Modifier.height(12.dp))
            Text(S.proposed + ": " + listOfNotNull(item.proposed?.artist, item.proposed?.title).joinToString(" – "), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TagsTab(model: AppModel, item: SongItem) {
    var fields by remember(item.id, item.version) { mutableStateOf<Tagger.TextFields?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(item.id, item.version) { fields = model.loadTags(item) }
    val f = fields ?: run { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    var title by remember(f) { mutableStateOf(f.title.orEmpty()) }
    var artist by remember(f) { mutableStateOf(f.artist.orEmpty()) }
    var album by remember(f) { mutableStateOf(f.album.orEmpty()) }
    var albumArtist by remember(f) { mutableStateOf(f.albumArtist.orEmpty()) }
    var year by remember(f) { mutableStateOf(f.year.orEmpty()) }
    var genre by remember(f) { mutableStateOf(f.genre.orEmpty()) }
    var track by remember(f) { mutableStateOf(f.track.orEmpty()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongCover(item, 96.dp, RoundedCornerShape(14.dp), px = 300)
            Spacer(Modifier.width(14.dp))
            Column {
                OutlinedButton(onClick = { pickFiles(S.chooseCover, setOf("jpg", "jpeg", "png", "webp"), multiple = false).firstOrNull()?.let { model.setCover(item, it) } }) { Text(S.changeCover) }
                if (item.hasCover) TextButton(onClick = { model.setCover(item, null) }) { Text(S.removeCover) }
            }
        }
        Spacer(Modifier.height(12.dp))
        @Composable fun field(label: String, v: String, set: (String) -> Unit) =
            OutlinedTextField(v, set, label = { Text(label) }, singleLine = true, textStyle = LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).trackTextFocus())
        field(S.fieldTitle, title) { title = it }
        field(S.fieldArtist, artist) { artist = it }
        field(S.fieldAlbum, album) { album = it }
        field(S.fieldAlbumArtist, albumArtist) { albumArtist = it }
        Row { Box(Modifier.weight(1f)) { field(S.fieldYear, year) { year = it } }; Spacer(Modifier.width(8.dp)); Box(Modifier.weight(1f)) { field(S.fieldTrack, track) { track = it } } }
        field(S.fieldGenre, genre) { genre = it }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = {
                busy = true
                model.saveTags(item, Tagger.TextFields(title, artist, album, albumArtist, year, genre, track)) { busy = false }
            }) { Text(S.save) }
            OutlinedButton(onClick = {
                val stripper = ir.musictag.core.AdStripper(model.adRules)
                title = stripper.clean(title) ?: title; artist = stripper.clean(artist) ?: artist; album = stripper.clean(album) ?: album
                albumArtist = stripper.clean(albumArtist) ?: albumArtist; genre = stripper.clean(genre) ?: genre
            }) { Text(S.removeAdsFromFields) }
        }
        Text(S.tagsHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
fun LyricsTab(model: AppModel, item: SongItem) {
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    var state by remember(item.id, item.version) { mutableStateOf<Tagger.LyricsState?>(null) }
    var text by remember(item.id, item.version) { mutableStateOf("") }
    var original by remember(item.id, item.version) { mutableStateOf("") }
    LaunchedEffect(item.id, item.version) {
        val st = model.lyricsState(item)
        state = st
        text = st.editorText.replace("\r\n", "\n"); original = text
    }
    val st = state
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        if (st == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
        val kind = when {
            st.hasSylt -> S.lyricsKindSylt
            st.fieldIsLrc -> S.lyricsKindLrcField
            !st.fieldText.isNullOrBlank() -> S.lyricsKindPlain
            else -> S.lyricsKindNone
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(kind, style = MaterialTheme.typography.labelLarge, color = c.primary, modifier = Modifier.weight(1f))
            if (text != original) Text(S.unsaved, style = MaterialTheme.typography.labelMedium, color = LocalStatusColors.current.warning)
            if (model.lyricsBusy) { Spacer(Modifier.width(8.dp)); CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val busy = model.lyricsBusy
            AssistChip(enabled = !busy, onClick = { scope.launch { model.fetchSynced(item)?.let { text = it } } }, label = { Text(S.fetchSynced) })
            AssistChip(enabled = !busy, onClick = { scope.launch { model.toLrc(item, text)?.let { text = it } } }, label = { Text(S.toLrc) })
            AssistChip(enabled = !busy && text.isNotBlank(), onClick = { text = model.toPlain(text) }, label = { Text(S.toPlain) })
            AssistChip(enabled = !busy && text.isNotBlank(), onClick = { scope.launch { model.translate(text)?.let { text = it } } }, label = { Text(S.translateFa) })
            AssistChip(enabled = !busy && text.isNotBlank(), onClick = { model.removeTranslation(text)?.let { text = it } }, label = { Text(S.removeTranslation) })
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            text, { text = it }, modifier = Modifier.weight(1f).fillMaxWidth().trackTextFocus(),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.onSurface, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
            placeholder = { Text(S.lyricsPlaceholder) },
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(enabled = !model.lyricsBusy && text != original, onClick = {
                model.writeLyrics(item, text, if (text.isBlank()) S.lyricsRemoved else S.lyricsSaved)
            }) { Text(S.save) }
            OutlinedButton(enabled = text != original, onClick = { text = original }) { Text(S.revert) }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !model.lyricsBusy && st.hasAny, onClick = { model.writeLyrics(item, "", S.lyricsRemoved) }) { Text(S.removeLyrics) }
        }
        Text(if (item.ext == "mp3") S.lyricsRulesMp3 else S.lyricsRulesOther, style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
}
