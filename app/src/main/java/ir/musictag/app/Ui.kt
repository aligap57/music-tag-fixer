@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package ir.musictag.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import android.app.Activity
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import android.os.Build
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

private val successColor @Composable get() = if (isDarkColors()) Color(0xFF81C784) else Color(0xFF2E7D32)
private val warnColor @Composable get() = if (isDarkColors()) Color(0xFFFFB74D) else Color(0xFFE65100)
private val errorColor @Composable get() = MaterialTheme.colorScheme.error
private val mixColor @Composable get() = if (isDarkColors()) Color(0xFFCE93D8) else Color(0xFF7B1FA2)
private val probableColor @Composable get() = if (isDarkColors()) Color(0xFF64B5F6) else Color(0xFF1565C0)
private val rejectedColor @Composable get() = if (isDarkColors()) Color(0xFFB0BEC5) else Color(0xFF546E7A)
private val checkItColor @Composable get() = if (isDarkColors()) Color(0xFFFFD54F) else Color(0xFFF9A825)
private val mutedColor @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
@Composable private fun isDarkColors() = MaterialTheme.colorScheme.background.luminance() < 0.5f

@Composable
fun PermissionScreen(onRequest: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.Star, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(72.dp))
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.permission_text), textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRequest) { Text(stringResource(R.string.permission_button)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel) {
    // All of this lives in the ViewModel + SavedStateHandle (BrowseState): plain remember{} was lost on rotation.
    val browse = vm.browse
    BackHandler(enabled = browse.filter.value == BrowseState.FILTER_PLAYLISTS || browse.playlistKey.value != null) {
        if (browse.playlistKey.value != null) browse.openPlaylist(null)
        else browse.setFilter(BrowseState.FILTER_ALL)
    }
    val ctx = LocalContext.current
    val query = browse.query.value
    val filter = browse.filter.value
    val songs = vm.songs.value
    val fixedIds = FixedMarks.marks.keys.toSet()
    val probableIds = LegacyMarks.probable.keys.toSet()
    val reviewIds = ReviewStore.entries.keys.toSet()
    val mixIds = MixMarks.marks.keys.toSet()
    val rejectedIds = RejectedMarks.marks.keys.toSet()
    val checkItIds = CheckItMarks.marks.keys.toSet()
    val lrcNotFoundItems = LyricsConvertManager.notFound.toList()
    val lrcNotFoundIds = lrcNotFoundItems.map { it.id }.toSet()
    val inPlaylists = filter == BrowseState.FILTER_PLAYLISTS
    val openPlaylist = if (inPlaylists) browse.playlistKey.value?.let { k -> vm.playlists.value.firstOrNull { it.key == k } } else null
    LaunchedEffect(inPlaylists, songs) { if (inPlaylists) vm.loadPlaylists() }
    val visible = remember(songs, query, filter, fixedIds, probableIds, reviewIds, mixIds, rejectedIds, checkItIds, lrcNotFoundIds, openPlaylist) {
        val list = if (filter == BrowseState.FILTER_QUEUE) emptyList()   // the Queue tab has its own list
        else if (inPlaylists) {
            // The playlist's songs in playlist order (search applies); the list of playlists has no songs.
            val byId = songs.associateBy { it.id }
            openPlaylist?.foundIds?.mapNotNull { byId[it] }?.let { browse.visible(it, isRejected = { it in rejectedIds }, isCheckIt = { it in checkItIds }) }.orEmpty()
        } else browse.visible(songs, isProbable = { it in probableIds }, isFixed = { it in fixedIds }, isReview = { it in reviewIds }, isMix = { it in mixIds }, isRejected = { it in rejectedIds }, isCheckIt = { it in checkItIds })
        if (filter == BrowseState.FILTER_LRC_NOT_FOUND) list.filter { it.id in lrcNotFoundIds } else list
    }
    val queuedIds = vm.queue.map { it.id }.toSet()
    val inQueueTab = filter == BrowseState.FILTER_QUEUE
    // Waiting = rest of the running batch + the queue (state lists: recomposes as they change).
    val runList = vm.runSongs.toList()
    val runIdx = vm.runIndex.value
    val currentSong = if (vm.running.value) runList.getOrNull(runIdx) else null
    val waitingSongs = (if (vm.running.value) runList.drop(runIdx + 1) else emptyList()) + vm.queue.toList()
    val waitingCount = waitingSongs.size
    val inCheckIt = filter == BrowseState.FILTER_CHECK_IT
    val fixAllTargets = browse.bulkTargets(visible, { it.id }, { it in fixedIds }, forSelectAll = false, isRejected = { it in rejectedIds }, isCheckIt = { it in checkItIds })
    val selectedSongs = songs.filter { browse.isSelected(it.id) }
    val listState = rememberLazyListState(browse.scrollIndex, browse.scrollOffset)
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (i, o) -> browse.saveScroll(i, o) }
    }
    val running = vm.running.value
    val convertRunning = LyricsConvertManager.running.value
    val translateRunning = LyricsTranslateManager.running.value
    val lyricsRunning = convertRunning || translateRunning
    var lyricsMenu by remember { mutableStateOf(false) }
    var showLrcNotFound by remember { mutableStateOf(false) }
    var topMenu by remember { mutableStateOf(false) }
    val selectTargets = browse.bulkTargets(visible, { it.id }, { it in fixedIds }, forSelectAll = true, isRejected = { it in rejectedIds }, isCheckIt = { it in checkItIds })
    val allSelected = selectTargets.isNotEmpty() && selectTargets.all { browse.isSelected(it.id) }
    val showLyricActions = !inQueueTab && visible.isNotEmpty() && !lyricsRunning && !running
    val translateTargets = if (selectedSongs.isNotEmpty()) selectedSongs else visible

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    IconButton(onClick = { vm.reload() }, enabled = !running && !lyricsRunning) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                    Box {
                        IconButton(onClick = { topMenu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more_options)) }
                        DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }) {
                            val cleanTargets = if (selectedSongs.isNotEmpty()) selectedSongs else visible
                            DropdownMenuItem(text = { Text(stringResource(R.string.library_tools)) },
                                leadingIcon = { Icon(AppIcons.Tools, null, Modifier.size(IconSize.Medium)) },
                                onClick = { topMenu = false; vm.libraryToolsOpen.value = true })
                            val renameTagTargets = (if (inQueueTab) waitingSongs else visible).distinctBy { it.id }
                            DropdownMenuItem(text = { Text(stringResource(R.string.rename_tags_n, renameTagTargets.size)) },
                                leadingIcon = { Icon(Icons.Default.Edit, null, Modifier.size(IconSize.Medium)) },
                                enabled = renameTagTargets.isNotEmpty() && !running && !lyricsRunning && !vm.adCleanRunning.value && !vm.renameTagsRunning.value,
                                onClick = { topMenu = false; vm.askRenameFromTags(renameTagTargets) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.clean_ads_n, cleanTargets.size)) },
                                leadingIcon = { Icon(AppIcons.Magic, null, Modifier.size(IconSize.Medium)) },
                                enabled = cleanTargets.isNotEmpty() && !running && !lyricsRunning && !vm.adCleanRunning.value,
                                onClick = { topMenu = false; vm.cleanAds(cleanTargets) })
                            if (showLyricActions) {
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text(stringResource(R.string.lyric_lrc_short, visible.size)) },
                                    onClick = { topMenu = false; vm.convertLyricsBulk(visible, LyricsConvertManager.Mode.TO_LRC) })
                                DropdownMenuItem(text = { Text(stringResource(R.string.lyric_plain_short, visible.size)) },
                                    onClick = { topMenu = false; vm.convertLyricsBulk(visible, LyricsConvertManager.Mode.TO_PLAIN) })
                                DropdownMenuItem(text = { Text(stringResource(if (selectedSongs.isNotEmpty()) R.string.lyric_translate_short else R.string.lyric_translate_all_short, translateTargets.size)) },
                                    onClick = { topMenu = false; vm.translateLyricsBulk(translateTargets, LyricsTranslateManager.Mode.TRANSLATE) })
                                DropdownMenuItem(text = { Text(stringResource(R.string.lyric_remove_short, visible.size)) },
                                    onClick = { topMenu = false; vm.translateLyricsBulk(visible, LyricsTranslateManager.Mode.REMOVE) })
                            }
                        }
                    }
                },
                colors = appBarColors(), windowInsets = WindowInsets.statusBars,
            )
        },
        bottomBar = {
            Column {
            Surface(modifier = Modifier.darkMetallicBorder(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)), tonalElevation = 0.dp, shadowElevation = 0.dp, color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    if (vm.traceRunning.value) {
                        val (d, t) = vm.traceProgress.value
                        Text(stringResource(R.string.trace_scanning, d, t), style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { if (t == 0) 0f else d / t.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { vm.stopTrace() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.stop_scan)) }
                    } else if (running) {
                        val (done, total) = vm.progress.value
                        val paused = vm.paused.value
                        val q = vm.queue.size
                        Text(stringResource(if (paused) R.string.progress_paused else R.string.progress_fixing, done, total) +
                            (if (q > 0) " " + stringResource(R.string.queued_suffix, q) else ""), style = MaterialTheme.typography.bodyMedium,
                            color = if (paused) warnColor else Color.Unspecified)
                        vm.currentName.value?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = mutedColor) }
                        BatchManager.detail.value?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.primary) }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        // Browsing and selecting continue during a batch: selected songs go to its queue.
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { vm.addToQueue(selectedSongs, anyway = inCheckIt) }, enabled = selectedSongs.isNotEmpty(), modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.add_to_queue, selectedSongs.size), maxLines = 1)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { if (paused) vm.resume() else vm.pause() }, modifier = Modifier.weight(1f)) {
                                Text(stringResource(if (paused) R.string.resume else R.string.pause_batch))
                            }
                            OutlinedButton(onClick = { vm.stop() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.stop)) }
                        }
                    } else if (translateRunning) {
                        val (done, total) = LyricsTranslateManager.progress.value
                        val trMode = LyricsTranslateManager.mode.value
                        val progressRes = when (trMode) {
                            LyricsTranslateManager.Mode.REMOVE -> R.string.progress_remove_tr
                            LyricsTranslateManager.Mode.RELAYOUT -> R.string.progress_relayout
                            else -> R.string.progress_translate
                        }
                        Text(stringResource(progressRes, done, total),
                            style = MaterialTheme.typography.bodyMedium)
                        LyricsTranslateManager.currentName.value?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = mutedColor) }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { vm.stopLyricsTranslate() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
                    } else if (convertRunning) {
                        val (done, total) = LyricsConvertManager.progress.value
                        val convRes = when (LyricsConvertManager.mode.value) {
                            LyricsConvertManager.Mode.TO_LRC -> R.string.progress_lyrics_lrc
                            LyricsConvertManager.Mode.TO_PLAIN -> R.string.progress_lyrics_plain
                            LyricsConvertManager.Mode.CLEAN_STAMPS -> R.string.progress_stamps_clean
                        }
                        Text(stringResource(convRes, done, total),
                            style = MaterialTheme.typography.bodyMedium)
                        LyricsConvertManager.currentName.value?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = mutedColor) }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { vm.stopLyricsConvert() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
                    } else {
                        val hasReport = vm.message.value != null || LyricsTranslateManager.lastSummary.value != null ||
                            LyricsConvertManager.lastSummary.value != null || vm.summary.value != null
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                        vm.message.value?.let { m -> Text(stringResource(m.res, *m.args.toTypedArray()), color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp)) }
                        if (vm.message.value == null) LyricsTranslateManager.lastSummary.value?.let { sm ->
                            val headRes = when {
                                sm.stopped -> R.string.notif_stopped_title
                                sm.mode == LyricsTranslateManager.Mode.REMOVE -> R.string.notif_remove_tr_done_title
                                sm.mode == LyricsTranslateManager.Mode.RELAYOUT -> R.string.notif_relayout_done_title
                                else -> R.string.notif_translate_done_title
                            }
                            Text(stringResource(headRes) + " — " + Notifications.translateSummaryText(LocalContext.current.resources, sm),
                                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp))
                        }
                        if (vm.message.value == null && LyricsTranslateManager.lastSummary.value == null) LyricsConvertManager.lastSummary.value?.let { sm ->
                            val head = stringResource(if (sm.stopped) R.string.notif_stopped_title else R.string.notif_lyrics_done_title)
                            Text(head + " — " + Notifications.lyricsSummaryText(LocalContext.current.resources, sm),
                                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp))
                            if (sm.notFound > 0) TextButton(onClick = { showLrcNotFound = true; browse.setFilter(BrowseState.FILTER_LRC_NOT_FOUND) }) {
                                Text(stringResource(R.string.lyrics_show_not_found, sm.notFound))
                            }
                        }
                        if (vm.message.value == null && LyricsConvertManager.lastSummary.value == null && LyricsTranslateManager.lastSummary.value == null) vm.summary.value?.let { sm ->
                            val head = stringResource(if (sm.stopped) R.string.notif_stopped_title else R.string.notif_done_title)
                            Text(head + " — " + stringResource(R.string.notif_done_text, sm.fixed, sm.notFound, sm.failed) +
                                    (if (sm.needsReview > 0) " · " + stringResource(R.string.summary_needs_review, sm.needsReview) else "") +
                                    (if (sm.probablyMix > 0) " · " + stringResource(R.string.summary_probably_mix, sm.probablyMix) else "") +
                                    (if (sm.checkIt > 0) " · " + stringResource(R.string.summary_check_it, sm.checkIt) else ""),
                                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 4.dp))
                        }
                            }
                            if (hasReport) IconButton(onClick = { vm.dismissReports() }) {
                                Icon(Icons.Default.Close, stringResource(R.string.close))
                            }
                        }
                        val fixAllLabel: @Composable RowScope.() -> Unit = {
                            Text(
                                stringResource(if (openPlaylist != null) R.string.fix_all_playlist else R.string.fix_all, fixAllTargets.size),
                                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (selectedSongs.isEmpty()) FontWeight.Bold else null,
                            )
                        }
                        // 320 dp / large fonts: "Fix all" gets its own line so neither label is cut.
                        val stackFixAll = selectedSongs.isNotEmpty() &&
                            LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 340f
                        if (stackFixAll) FilledTonalButton(
                            onClick = { vm.fix(fixAllTargets, anyway = inCheckIt) },
                            enabled = fixAllTargets.isNotEmpty(),
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).heightIn(min = 44.dp),
                            content = fixAllLabel,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (selectedSongs.isNotEmpty()) Button(
                                onClick = { vm.fix(selectedSongs, anyway = inCheckIt) },
                                enabled = selectedSongs.isNotEmpty(),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Text(
                                    if (inCheckIt) stringResource(R.string.fix_anyway) + " (${selectedSongs.size})"
                                    else stringResource(R.string.fix_selected_n, selectedSongs.size),
                                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold,
                                )
                            }
                            // Nothing selected: "Fix all" is the primary action; otherwise "Fix (n)" is and "Fix all" steps back.
                            if (selectedSongs.isEmpty()) Button(
                                onClick = { vm.fix(fixAllTargets, anyway = inCheckIt) },
                                enabled = fixAllTargets.isNotEmpty(),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                content = fixAllLabel,
                            ) else if (!stackFixAll) FilledTonalButton(
                                onClick = { vm.fix(fixAllTargets, anyway = inCheckIt) },
                                enabled = fixAllTargets.isNotEmpty(),
                                shape = RoundedCornerShape(16.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                content = fixAllLabel,
                            )
                            Box {
                                IconButton(onClick = { lyricsMenu = true }, enabled = selectedSongs.isNotEmpty()) {
                                    Icon(Icons.Default.MoreVert, stringResource(R.string.more_actions))
                                }
                                DropdownMenu(expanded = lyricsMenu, onDismissRequest = { lyricsMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.convert_selected_lrc, selectedSongs.size)) },
                                        onClick = { lyricsMenu = false; vm.convertLyricsBulk(selectedSongs, LyricsConvertManager.Mode.TO_LRC) },
                                        enabled = selectedSongs.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.convert_selected_plain, selectedSongs.size)) },
                                        onClick = { lyricsMenu = false; vm.convertLyricsBulk(selectedSongs, LyricsConvertManager.Mode.TO_PLAIN) },
                                        enabled = selectedSongs.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.translate_selected, selectedSongs.size)) },
                                        onClick = { lyricsMenu = false; vm.translateLyricsBulk(selectedSongs, LyricsTranslateManager.Mode.TRANSLATE) },
                                        enabled = selectedSongs.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.remove_selected, selectedSongs.size)) },
                                        onClick = { lyricsMenu = false; vm.translateLyricsBulk(selectedSongs, LyricsTranslateManager.Mode.REMOVE) },
                                        enabled = selectedSongs.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.relayout_selected, selectedSongs.size)) },
                                        onClick = { lyricsMenu = false; vm.translateLyricsBulk(selectedSongs, LyricsTranslateManager.Mode.RELAYOUT) },
                                        enabled = selectedSongs.isNotEmpty(),
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.rename_tags_n, selectedSongs.size)) },
                                        leadingIcon = { Icon(Icons.Default.Edit, null, Modifier.size(IconSize.Medium)) },
                                        onClick = { lyricsMenu = false; vm.askRenameFromTags(selectedSongs, selected = true) },
                                        enabled = selectedSongs.isNotEmpty() && !running && !lyricsRunning && !vm.adCleanRunning.value && !vm.renameTagsRunning.value,
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.add_to_playlist_n, selectedSongs.size)) },
                                        leadingIcon = { Icon(AppIcons.PlaylistAdd, null, Modifier.size(IconSize.Medium)) },
                                        onClick = { lyricsMenu = false; vm.addToPlaylistIds.value = selectedSongs.map { it.id } },
                                        enabled = selectedSongs.isNotEmpty(),
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.clean_ads_n, selectedSongs.size)) },
                                        leadingIcon = { Icon(AppIcons.Magic, null, Modifier.size(IconSize.Medium)) },
                                        onClick = { lyricsMenu = false; vm.cleanAds(selectedSongs) },
                                        enabled = selectedSongs.isNotEmpty() && !vm.adCleanRunning.value,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        },
        contentWindowInsets = WindowInsets(0),
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(value = query, onValueChange = { browse.setQuery(it) }, singleLine = true,
                placeholder = { Text(stringResource(R.string.search_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { browse.setQuery("") }) { Icon(Icons.Default.Close, stringResource(R.string.close)) } }) else null,
                shape = RoundedCornerShape(28.dp),
                colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh, unfocusedBorderColor = Color.Transparent),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).darkMetallicBorder(RoundedCornerShape(28.dp)))
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = filter == BrowseState.FILTER_ALL, onClick = { browse.setFilter(BrowseState.FILTER_ALL) }, label = { Text(stringResource(R.string.filter_all)) })
                FilterChip(selected = filter == BrowseState.FILTER_MISSING, onClick = { browse.setFilter(BrowseState.FILTER_MISSING) }, label = { Text(stringResource(R.string.filter_missing)) })
                FilterChip(selected = filter == BrowseState.FILTER_FIXED, onClick = { browse.setFilter(BrowseState.FILTER_FIXED) }, label = { Text(stringResource(R.string.filter_fixed)) })
                FilterChip(selected = inPlaylists, onClick = { browse.setFilter(BrowseState.FILTER_PLAYLISTS) },
                    label = { Text(stringResource(R.string.filter_playlists)) })
                FilterChip(selected = inQueueTab, onClick = { browse.setFilter(BrowseState.FILTER_QUEUE) },
                    label = { Text(stringResource(R.string.filter_queue)) },
                    trailingIcon = if (waitingCount > 0) ({ Badge { Text("$waitingCount") } }) else null)
                if (probableIds.isNotEmpty() || filter == BrowseState.FILTER_PROBABLE)
                    FilterChip(selected = filter == BrowseState.FILTER_PROBABLE, onClick = { browse.setFilter(BrowseState.FILTER_PROBABLE) },
                        label = { Text(stringResource(R.string.filter_probable)) },
                        leadingIcon = { Icon(Icons.Default.Info, null, tint = probableColor, modifier = Modifier.size(16.dp)) })
                if (reviewIds.isNotEmpty() || filter == BrowseState.FILTER_REVIEW)
                    FilterChip(selected = filter == BrowseState.FILTER_REVIEW, onClick = { browse.setFilter(BrowseState.FILTER_REVIEW) },
                        label = { Text(stringResource(R.string.filter_review)) },
                        leadingIcon = { Icon(Icons.Default.Warning, null, tint = warnColor, modifier = Modifier.size(16.dp)) },
                        trailingIcon = if (reviewIds.isNotEmpty()) ({ Badge { Text("${reviewIds.size}") } }) else null)
                if (mixIds.isNotEmpty() || filter == BrowseState.FILTER_MIX)
                    FilterChip(selected = filter == BrowseState.FILTER_MIX, onClick = { browse.setFilter(BrowseState.FILTER_MIX) },
                        label = { Text(stringResource(R.string.filter_probably_mix)) },
                        leadingIcon = { Icon(Icons.Default.Info, null, tint = mixColor, modifier = Modifier.size(16.dp)) },
                        trailingIcon = if (mixIds.isNotEmpty()) ({ Badge { Text("${mixIds.size}") } }) else null)
                if (checkItIds.isNotEmpty() || filter == BrowseState.FILTER_CHECK_IT)
                    FilterChip(selected = filter == BrowseState.FILTER_CHECK_IT, onClick = { browse.setFilter(BrowseState.FILTER_CHECK_IT) },
                        label = { Text(stringResource(R.string.filter_check_it)) },
                        leadingIcon = { Icon(Icons.Default.Search, null, tint = checkItColor, modifier = Modifier.size(16.dp)) },
                        trailingIcon = if (checkItIds.isNotEmpty()) ({ Badge { Text("${checkItIds.size}") } }) else null)
                if (rejectedIds.isNotEmpty() || filter == BrowseState.FILTER_REJECTED)
                    FilterChip(selected = filter == BrowseState.FILTER_REJECTED, onClick = { browse.setFilter(BrowseState.FILTER_REJECTED) },
                        label = { Text(stringResource(R.string.filter_rejected)) },
                        leadingIcon = { Icon(Icons.Default.Close, null, tint = rejectedColor, modifier = Modifier.size(16.dp)) },
                        trailingIcon = if (rejectedIds.isNotEmpty()) ({ Badge { Text("${rejectedIds.size}") } }) else null)
                if (lrcNotFoundIds.isNotEmpty() || filter == BrowseState.FILTER_LRC_NOT_FOUND)
                    FilterChip(selected = filter == BrowseState.FILTER_LRC_NOT_FOUND, onClick = { browse.setFilter(BrowseState.FILTER_LRC_NOT_FOUND) },
                        label = { Text(stringResource(R.string.filter_lrc_not_found)) },
                        trailingIcon = if (lrcNotFoundIds.isNotEmpty()) ({ Badge { Text("${lrcNotFoundIds.size}") } }) else null)
                }
                val chipPad = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = selectTargets.isNotEmpty(), onClick = {
                        if (allSelected) browse.deselect(selectTargets.map { it.id }) else browse.select(selectTargets.map { it.id })
                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                        Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all), maxLines = 1, softWrap = false)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.tools_count, visible.size), style = MaterialTheme.typography.labelMedium, color = mutedColor,
                        modifier = Modifier.padding(horizontal = 12.dp), maxLines = 1)
                }
            }
            if (filter == BrowseState.FILTER_PROBABLE && probableIds.isNotEmpty())
                FilledTonalButton(onClick = { browse.setTraceOpen(true) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.trace_results_open, probableIds.size))
                }
            if (filter == BrowseState.FILTER_MIX && visible.isNotEmpty())
                FilledTonalButton(onClick = { vm.fullScanAll(visible.filter { it.id !in rejectedIds }) }, modifier = Modifier.padding(horizontal = 12.dp),
                    enabled = visible.any { it.id !in rejectedIds }) {
                    Text(stringResource(R.string.full_scan_all, visible.count { it.id !in rejectedIds }))
                }
            if (filter == BrowseState.FILTER_CHECK_IT && visible.isNotEmpty()) {
                var confirmClear by remember { mutableStateOf(false) }
                Text(stringResource(R.string.check_it_hint), style = MaterialTheme.typography.labelSmall, color = mutedColor,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { vm.fix(visible, anyway = true) }, enabled = visible.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.fix_anyway_n, visible.size))
                    }
                    FilledTonalButton(onClick = { vm.fullScanAll(visible) }, enabled = visible.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.full_scan_all, visible.size))
                    }
                }
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(R.string.remove_check_it_marks, visible.size))
                }
                if (confirmClear) AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = { confirmClear = false },
                    title = { Text(stringResource(R.string.remove_check_it_marks_title)) },
                    text = { Text(stringResource(R.string.remove_check_it_marks_text, visible.size)) },
                    confirmButton = { TextButton(onClick = { vm.clearCheckItMarks(visible); confirmClear = false }) {
                        Text(stringResource(R.string.remove_check_it_mark)) } },
                    dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } })
            }
            if (filter == BrowseState.FILTER_REJECTED && visible.isNotEmpty()) {
                var confirmClear by remember { mutableStateOf(false) }
                FilledTonalButton(onClick = { confirmClear = true }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.remove_rejected_marks, visible.size))
                }
                if (confirmClear) AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = { confirmClear = false },
                    title = { Text(stringResource(R.string.remove_rejected_marks_title)) },
                    text = { Text(stringResource(R.string.remove_rejected_marks_text, visible.size)) },
                    confirmButton = { TextButton(onClick = { vm.clearRejectedMarks(visible); confirmClear = false }) {
                        Text(stringResource(R.string.remove_rejected_mark)) } },
                    dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } })
            }
            if (filter == BrowseState.FILTER_REVIEW && visible.isNotEmpty()) {
                val busy = vm.reviewBusy.value
                var confirmBulk by remember { mutableStateOf<Boolean?>(null) } // true = accept all, false = reject all
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { confirmBulk = true }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.review_accept_all, visible.size))
                    }
                    OutlinedButton(onClick = { confirmBulk = false }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.review_reject_all, visible.size))
                    }
                }
                confirmBulk?.let { accept ->
                    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = { confirmBulk = null },
                        title = { Text(stringResource(if (accept) R.string.review_accept_all_title else R.string.review_reject_all_title)) },
                        text = { Text(stringResource(if (accept) R.string.review_accept_all_text else R.string.review_reject_all_text, visible.size)) },
                        confirmButton = { TextButton(onClick = {
                            if (accept) vm.acceptReviews(visible.map { it to 0 }) else vm.rejectReviews(visible)
                            confirmBulk = null
                        }) { Text(stringResource(if (accept) R.string.review_accept else R.string.review_reject)) } },
                        dismissButton = { TextButton(onClick = { confirmBulk = null }) { Text(stringResource(R.string.cancel)) } })
                }
            }
            if (openPlaylist != null) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { browse.openPlaylist(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.playlist_back)) }
                Column(Modifier.weight(1f)) {
                    Text(openPlaylist.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.playlist_counts, openPlaylist.foundIds.size, openPlaylist.missing),
                        style = MaterialTheme.typography.labelSmall, color = mutedColor)
                }
            }
            when {
                inQueueTab -> QueueView(vm, currentSong, waitingSongs, onOpen = { browse.openDetail(it) })
                inPlaylists && openPlaylist == null -> PlaylistList(vm, browse)
                openPlaylist != null -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    val byId = songs.associateBy { it.id }
                    val shown = visible.mapTo(HashSet()) { it.id }
                    val seen = HashSet<Long>()
                    openPlaylist.matches.forEachIndexed { idx, m ->
                        val id = m.songId
                        if (id != null) {
                            val song = byId[id]
                            if (song != null && id in shown && seen.add(id)) item(key = "s$id") {
                                SongRow(song, browse.isSelected(id), vm.status[id], FixedMarks.marks[id], id in probableIds,
                                    inQueue = id in queuedIds, review = id in reviewIds, mix = id in mixIds, rejected = id in rejectedIds, checkIt = id in checkItIds, onFullScan = { vm.fullScan(song) },
                                    onFixAnyway = { vm.fix(listOf(song), anyway = true) },
                                    onPlay = {
                                        val i = visible.indexOfFirst { it.id == id }.coerceAtLeast(0)
                                        Playback.playPauseOrStart(ctx, visible, i)
                                    },
                                    isCurrent = Playback.current.value?.id == id, isPlaying = Playback.playing.value,
                                    enabled = vm.status[id] !is SongStatus.Working,
                                    onToggle = { browse.toggle(id) },
                                    onOpen = { browse.openDetail(id) }, onLongPress = { browse.openTags(id) })
                                HorizontalDivider(Modifier.padding(start = 72.dp))
                            }
                        } else if (query.isBlank()) item(key = "m$idx") {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, null, tint = mutedColor, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(m.entry.title ?: m.entry.fileName ?: m.entry.raw, maxLines = 1, overflow = TextOverflow.Ellipsis, color = mutedColor)
                                    Text(m.entry.raw, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = mutedColor)
                                }
                                Text(stringResource(if (m.entry.isStream) R.string.entry_stream else R.string.entry_not_found),
                                    style = MaterialTheme.typography.labelSmall, color = warnColor)
                            }
                            HorizontalDivider(Modifier.padding(start = 72.dp))
                        }
                    }
                }
                vm.loading.value && songs.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                visible.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                    Text(stringResource(R.string.no_songs), textAlign = TextAlign.Center)
                }
                else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(visible, key = { it.id }) { song ->
                        SongRow(song, browse.isSelected(song.id), vm.status[song.id], FixedMarks.marks[song.id], song.id in probableIds,
                            inQueue = song.id in queuedIds, review = song.id in reviewIds, mix = song.id in mixIds, rejected = song.id in rejectedIds, checkIt = song.id in checkItIds, onFullScan = { vm.fullScan(song) },
                            onFixAnyway = { vm.fix(listOf(song), anyway = true) },
                            onPlay = {
                                val i = visible.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                                Playback.playPauseOrStart(ctx, visible, i)
                            },
                            isCurrent = Playback.current.value?.id == song.id, isPlaying = Playback.playing.value,
                            enabled = vm.status[song.id] !is SongStatus.Working,
                            onToggle = { browse.toggle(song.id) },
                            onOpen = { browse.openDetail(song.id) }, onLongPress = { browse.openTags(song.id) })
                        HorizontalDivider(Modifier.padding(start = 72.dp))
                    }
                }
            }
        }
    }

    if (vm.repairDialogOpen.value) RepairDialog(vm)
    else if (vm.showRepairPrompt.value && songs.isNotEmpty() && !browse.settingsOpen.value) RepairPromptDialog(
        onRepair = { vm.openRepair() }, onLater = { vm.dismissRepairPrompt() })
    vm.suspect.value?.let { st ->
        SuspectDialog(st, onStop = { vm.stopSuspectScan() },
            onShow = { vm.closeSuspect(); browse.setFilter(BrowseState.FILTER_REVIEW) }, onClose = { vm.closeSuspect() })
    }
    if (browse.traceOpen.value) TraceResultsDialog(vm, songs.filter { it.id in probableIds }) { browse.setTraceOpen(false) }
    SongOverlays(vm, playQueue = visible)
    if (showLrcNotFound) {
        AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), 
            onDismissRequest = { showLrcNotFound = false },
            title = { Text(stringResource(R.string.lyrics_not_found_title)) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.lyrics_not_found_hint), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    Spacer(Modifier.height(8.dp))
                    for (item in lrcNotFoundItems) {
                        Text(item.title?.let { t0 -> listOfNotNull(item.artist, t0).joinToString(" — ") } ?: item.displayName,
                            fontWeight = FontWeight.SemiBold)
                        Text(
                            (if (item.needTags) stringResource(R.string.lyrics_need_tags) else stringResource(R.string.lyrics_lrc_not_found)) +
                                "  ·  " + item.displayName,
                            style = MaterialTheme.typography.bodySmall, color = mutedColor,
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLrcNotFound = false }) { Text(stringResource(R.string.close)) } },
        )
    }
    if (vm.libraryToolsOpen.value) LibraryToolsScreen(vm)
    }
}


@Composable
fun SongCoverArt(
    song: Song,
    modifier: Modifier = Modifier,
    override: android.graphics.Bitmap? = null,
    contentDescription: String? = null,
) {
    val ctx = LocalContext.current
    val revision by CoverThumbs.changes.collectAsState()
    var image by remember(song.id, song.dateModified, song.sizeBytes, song.path, song.uri, revision, override) {
        mutableStateOf(override ?: (CoverThumbs.peek(song) as? CoverThumbs.Slot.Image)?.bitmap)
    }
    LaunchedEffect(song.id, song.dateModified, song.sizeBytes, song.path, song.uri, revision, override) {
        if (override != null) {
            image = override
            CoverThumbs.putImage(song, override)
            return@LaunchedEffect
        }
        when (val slot = CoverThumbs.peek(song)) {
            is CoverThumbs.Slot.Image -> { image = slot.bitmap; return@LaunchedEffect }
            CoverThumbs.Slot.None -> { image = null; return@LaunchedEffect }
            null -> {}
        }
        val loaded = kotlinx.coroutines.withContext(CoverThumbs.io) { CoverThumbs.load(ctx, song) }
        image = (loaded as? CoverThumbs.Slot.Image)?.bitmap
    }
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = override ?: image
        if (bmp != null) Image(bmp.asImageBitmap(), contentDescription, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(AppIcons.Library, contentDescription, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), modifier = Modifier.size(IconSize.Medium))
    }
}

@Composable
private fun SongRow(song: Song, checked: Boolean, status: SongStatus?, mark: ir.musictag.core.FixMarker?, probable: Boolean, inQueue: Boolean = false,
                    review: Boolean = false, mix: Boolean = false, rejected: Boolean = false, checkIt: Boolean = false,
                    onFullScan: () -> Unit = {}, onFixAnyway: () -> Unit = {},
                    onPlay: (() -> Unit)? = null, isCurrent: Boolean = false, isPlaying: Boolean = false,
                    enabled: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, onLongPress: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onLongPress).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() }, enabled = enabled)
        val thumb = (status as? SongStatus.Done)?.thumb
        SongCoverArt(song, Modifier.size(48.dp), override = thumb)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val done = status as? SongStatus.Done
            val title = done?.info?.title ?: song.title ?: song.displayName
            val artist = done?.info?.artist ?: song.artist?.takeIf { it != "<unknown>" } ?: stringResource(R.string.unknown_artist)
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            Text(artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            Text(song.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                color = mutedColor)
        }
        if (review && status !is SongStatus.Working && status !is SongStatus.Queued && !inQueue) Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.widthIn(max = 120.dp)) {
            Icon(Icons.Default.Warning, null, tint = warnColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(2.dp))
            Text(stringResource(R.string.needs_review), style = MaterialTheme.typography.labelSmall, color = warnColor,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else if (rejected && status !is SongStatus.Working && status !is SongStatus.Queued && !inQueue) Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.widthIn(max = 140.dp)) {
            Icon(Icons.Default.Close, null, tint = rejectedColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(2.dp))
            Text(stringResource(R.string.rejected_by_you), style = MaterialTheme.typography.labelSmall, color = rejectedColor,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else if (checkIt && status !is SongStatus.Working && status !is SongStatus.Queued && !inQueue) Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.widthIn(max = 150.dp)) {
            Icon(Icons.Default.Search, null, tint = checkItColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(2.dp))
            Text(stringResource(R.string.check_it), style = MaterialTheme.typography.labelSmall, color = checkItColor,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            TextButton(onClick = onFixAnyway, enabled = enabled, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(stringResource(R.string.fix_anyway_short), style = MaterialTheme.typography.labelSmall)
            }
        } else if (mix && status !is SongStatus.Working && status !is SongStatus.Queued && !inQueue) Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.widthIn(max = 150.dp)) {
            Text(stringResource(R.string.probably_mix), style = MaterialTheme.typography.labelSmall, color = mixColor,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            // Quick action: full scan (tracklist / chapters) for this file.
            TextButton(onClick = onFullScan, enabled = enabled, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(stringResource(R.string.full_scan_short), style = MaterialTheme.typography.labelSmall)
            }
        } else if (status == null && mark != null) Box(Modifier.padding(horizontal = 4.dp).size(28.dp), contentAlignment = Alignment.Center) {
            // 1.50: icon only, so the title keeps the row width (the text is still the accessibility label).
            Icon(Icons.Default.CheckCircle, stringResource(R.string.already_fixed), tint = successColor, modifier = Modifier.size(22.dp))
        } else if (status == null && probable) Row(verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.widthIn(max = 120.dp)) {
            Icon(Icons.Default.Info, null, tint = probableColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(2.dp))
            Text(stringResource(R.string.probably_fixed), style = MaterialTheme.typography.labelSmall, color = probableColor,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else if (inQueue) Text(stringResource(R.string.status_in_queue), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        else StatusBadge(status)
        if (onPlay != null) {
            IconButton(onClick = onPlay, modifier = Modifier.size(40.dp)) {
                Icon(
                    if (isCurrent && isPlaying) PlayerIcons.Pause else Icons.Default.PlayArrow,
                    stringResource(if (isCurrent && isPlaying) R.string.player_pause else R.string.player_play),
                    tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Queue tab: the song in progress, then every waiting song in processing order, with Remove / Clear all. */
@Composable
private fun QueueView(vm: MainViewModel, current: Song?, waiting: List<Song>, onOpen: (Long) -> Unit) {
    if (current == null && waiting.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            Text(stringResource(if (vm.running.value) R.string.queue_empty else R.string.queue_nothing_running), textAlign = TextAlign.Center)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.queue_title, waiting.size), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                TextButton(onClick = { vm.clearQueue() }, enabled = waiting.isNotEmpty()) { Text(stringResource(R.string.queue_clear)) }
            }
            Text(stringResource(R.string.queue_hint), style = MaterialTheme.typography.labelSmall, color = mutedColor,
                modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (current != null) item(key = "cur${current.id}") {
            QueueRow(current, null, vm.status[current.id], stringResource(if (vm.paused.value) R.string.pause_batch else R.string.queue_current), null) { onOpen(current.id) }
        }
        itemsIndexed(waiting, key = { _, s -> "w${s.id}" }) { i, s ->
            QueueRow(s, i + 1, vm.status[s.id], stringResource(R.string.status_in_queue), { vm.removeFromQueue(s.id) }) { onOpen(s.id) }
        }
    }
}

@Composable
private fun QueueRow(song: Song, position: Int?, status: SongStatus?, label: String, onRemove: (() -> Unit)?, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(32.dp), Alignment.Center) {
            if (position == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Text("$position", color = mutedColor, style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title?.takeIf { !song.missingInfo } ?: song.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (position == null) FontWeight.Bold else FontWeight.Normal)
            val step = (status as? SongStatus.Working)?.let { stringResource(it.stepRes) }
            Text(step ?: label, style = MaterialTheme.typography.labelSmall,
                color = if (position == null) MaterialTheme.colorScheme.primary else mutedColor)
        }
        if (onRemove != null) TextButton(onClick = onRemove) { Text(stringResource(R.string.queue_remove)) }
    }
    HorizontalDivider(Modifier.padding(start = 56.dp))
}

/** Playlist files found on the device; tap one to see its songs. */
@Composable
private fun PlaylistList(vm: MainViewModel, browse: BrowseState) {
    val list = vm.playlists.value
    when {
        vm.playlistsLoading.value && list.isEmpty() -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(); Spacer(Modifier.height(8.dp)); Text(stringResource(R.string.playlists_loading))
        }
        list.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
            Text(stringResource(R.string.playlists_empty), textAlign = TextAlign.Center)
        }
        else -> LazyColumn(Modifier.fillMaxSize()) {
            item { Text(stringResource(R.string.playlist_readonly), style = MaterialTheme.typography.labelSmall, color = mutedColor,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            items(list, key = { it.key }) { p ->
                Row(Modifier.fillMaxWidth().clickable { browse.openPlaylist(p.key) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.List, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (p.unreadable) stringResource(R.string.playlist_unreadable) else stringResource(R.string.playlist_counts, p.foundIds.size, p.missing),
                            style = MaterialTheme.typography.bodySmall, color = if (p.unreadable) warnColor else mutedColor)
                        p.path?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
                HorizontalDivider(Modifier.padding(start = 56.dp))
            }
        }
    }
}


@Composable
private fun traitLabel(t: ir.musictag.core.LegacyTrace.Trait): String = stringResource(when (t) {
    ir.musictag.core.LegacyTrace.Trait.ID3V23_NO_V1 -> R.string.trait_id3
    ir.musictag.core.LegacyTrace.Trait.COVER_FRONT -> R.string.trait_cover
    ir.musictag.core.LegacyTrace.Trait.COVER_SIZE -> R.string.trait_cover_size
    ir.musictag.core.LegacyTrace.Trait.USLT -> R.string.trait_uslt
    ir.musictag.core.LegacyTrace.Trait.SYLT -> R.string.trait_sylt
    ir.musictag.core.LegacyTrace.Trait.LYRICS -> R.string.trait_lyrics
    ir.musictag.core.LegacyTrace.Trait.FIELDS_ALL -> R.string.trait_fields
    ir.musictag.core.LegacyTrace.Trait.FIELDS_BASIC -> R.string.trait_fields_basic
    ir.musictag.core.LegacyTrace.Trait.FULLSCAN -> R.string.trait_fullscan
    ir.musictag.core.LegacyTrace.Trait.AFTER_INSTALL -> R.string.trait_after_install
    ir.musictag.core.LegacyTrace.Trait.STORE_PURCHASE -> R.string.trait_store
})

/** Trace scan results: per-song Confirm / Dismiss and Confirm all (writes the legacy-detected marker only). */
@Composable
private fun TraceResultsDialog(vm: MainViewModel, list: List<Song>, onDismiss: () -> Unit) {
    val busy = vm.legacyBusy.value
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.94f).safeDrawingPadding().fillMaxHeight(0.88f).darkMetallicBorder(RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.trace_results_title, list.size), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(if (list.isEmpty()) R.string.trace_results_empty else R.string.trace_results_hint),
                    style = MaterialTheme.typography.bodySmall, color = mutedColor)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                LazyColumn(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    items(list, key = { it.id }) { song ->
                        val r = LegacyMarks.probable[song.id]
                        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            Text(song.title ?: song.displayName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.displayName, style = MaterialTheme.typography.labelSmall, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (r != null) Text(stringResource(R.string.trace_score, r.score, r.threshold, r.traits.map { traitLabel(it) }.joinToString(", ")),
                                style = MaterialTheme.typography.bodySmall, color = probableColor)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { vm.confirmLegacy(listOf(song)) }, enabled = !busy) { Text(stringResource(R.string.confirm)) }
                                TextButton(onClick = { vm.dismissLegacy(song) }, enabled = !busy) { Text(stringResource(R.string.dismiss)) }
                            }
                        }
                        HorizontalDivider()
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.confirmLegacy(list) }, enabled = !busy && list.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.confirm_all, list.size))
                    }
                    OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: SongStatus?) {
    when (status) {
        null -> {}
        SongStatus.Queued -> Text(stringResource(R.string.status_queued), style = MaterialTheme.typography.labelSmall, color = mutedColor)
        is SongStatus.Working -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        is SongStatus.Done -> Icon(Icons.Default.CheckCircle, stringResource(R.string.status_done), tint = successColor)
        is SongStatus.NotFound -> Text(stringResource(R.string.status_not_found), style = MaterialTheme.typography.labelSmall, color = warnColor)
        is SongStatus.Failed -> Icon(Icons.Default.Warning, stringResource(R.string.status_error), tint = errorColor)
        is SongStatus.ProbablyMix -> Text(stringResource(R.string.probably_mix), style = MaterialTheme.typography.labelSmall, color = mixColor)
        is SongStatus.NeedsReview -> Text(stringResource(R.string.needs_review), style = MaterialTheme.typography.labelSmall, color = warnColor)
        SongStatus.CheckIt -> Text(stringResource(R.string.check_it), style = MaterialTheme.typography.labelSmall, color = checkItColor)
    }
}

/** Needs review: the file's current tags next to the proposal (or one of up to 3 alternatives); Accept writes, Reject keeps. */
@Composable
private fun ReviewDialog(vm: MainViewModel, song: Song, entry: ReviewStore.Entry, onEditTags: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var choice by rememberSaveable(song.id) { mutableIntStateOf(0) }
    val idx = choice.coerceIn(0, maxOf(0, entry.candidates.size - 1))
    val proposed = entry.candidates.getOrNull(idx)
    var curThumb by remember(song.id) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var propThumb by remember(song.id, idx) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(song.id) {
        curThumb = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ReviewStore.thumb(ctx, song.id, null) }
    }
    LaunchedEffect(song.id, idx) {
        propThumb = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ReviewStore.thumb(ctx, song.id, idx) }
    }
    val fileTitle = ir.musictag.core.FileNameParser.titleFromFileName(song.displayName, song.artist ?: proposed?.artist)
    val offerFileTitle = ir.musictag.core.MatchCheck.meaningful(fileTitle) &&
        ir.musictag.core.Text.norm(fileTitle) != ir.musictag.core.Text.norm(proposed?.title.orEmpty())
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ReviewContent(song.displayName, entry, idx, { choice = it }, curThumb, propThumb, vm.reviewBusy.value,
            fileTitle.takeIf { offerFileTitle },
            onReject = { vm.rejectReviews(listOf(song)); onDismiss() },
            onAccept = { vm.acceptReviews(listOf(song to idx)); onDismiss() },
            onAcceptFileTitle = { vm.acceptReviews(listOf(song to idx), titleOverride = fileTitle); onDismiss() },
            onEditTags = onEditTags,
            onCancel = onDismiss)
    }
}

/** The review screen itself (also rendered for the release preview). */
@Composable
fun ReviewContent(
    fileName: String, entry: ReviewStore.Entry, idx: Int, onChoice: (Int) -> Unit,
    curThumb: android.graphics.Bitmap?, propThumb: android.graphics.Bitmap?, busy: Boolean, fileTitle: String?,
    onReject: () -> Unit, onAccept: () -> Unit, onAcceptFileTitle: () -> Unit, onEditTags: () -> Unit, onCancel: () -> Unit,
) {
    val proposed = entry.candidates.getOrNull(idx)
    Surface(Modifier.fillMaxWidth(0.96f).safeDrawingPadding().fillMaxHeight(0.9f).darkMetallicBorder(RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, null, tint = warnColor)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.needs_review), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Text(fileName, style = MaterialTheme.typography.bodySmall, color = mutedColor)
                Spacer(Modifier.height(8.dp))
                ReviewReasonCard(entry.reason)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.width(72.dp))
                    Text(stringResource(R.string.review_current), Modifier.weight(1f), fontWeight = FontWeight.Bold, color = mutedColor)
                    Text(stringResource(R.string.review_proposed), Modifier.weight(1f), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(stringResource(R.string.review_cover), Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium, color = mutedColor)
                    for (b in listOf(curThumb, propThumb)) Box(Modifier.weight(1f)) {
                        Box(Modifier.size(84.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
                            if (b != null) Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Text("—", color = mutedColor)
                        }
                    }
                }
                val cur = entry.current
                for ((label, a, b) in listOf(
                    Triple(R.string.label_title, cur.title, proposed?.title),
                    Triple(R.string.label_artist, cur.artist, proposed?.artist),
                    Triple(R.string.label_album, cur.album, proposed?.album),
                    Triple(R.string.label_year, cur.year, proposed?.year),
                    Triple(R.string.label_genre, cur.genre, proposed?.genre),
                )) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(stringResource(label), Modifier.width(72.dp), style = MaterialTheme.typography.labelMedium, color = mutedColor)
                        Text(a ?: "—", Modifier.weight(1f).padding(end = 6.dp), style = MaterialTheme.typography.bodyMedium)
                        Text(b ?: "—", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (b != null && b != a) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
                if (entry.candidates.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.review_no_candidate), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                }
                if (entry.candidates.size > 1) {
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.review_alternatives), fontWeight = FontWeight.Bold)
                    entry.candidates.forEachIndexed { i, c ->
                        RadioRow("${c.artist ?: "?"} — ${c.title ?: "?"}  (${sourceName(c.source)})", i == idx) { onChoice(i) }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onReject, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.review_reject))
                }
                Button(onClick = onAccept, enabled = !busy && proposed != null, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.review_accept))
                }
            }
            if (entry.candidates.isEmpty()) {
                OutlinedButton(onClick = onEditTags, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(stringResource(R.string.edit_tags))
                }
            }
            if (fileTitle != null && proposed != null) {
                OutlinedButton(onClick = onAcceptFileTitle, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(stringResource(R.string.review_accept_filename_title, fileTitle))
                }
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.cancel)) }
        }
    }
}

/** Why a song is under "Needs review", one line per [ir.musictag.core.ReviewReason] flag (older entries: raw text). */
@Composable
fun ReviewReasonCard(reason: String) {
    val flags = ir.musictag.core.ReviewReason.decode(reason)
    val lines: List<String> = if (flags == null) listOf(stringResource(R.string.review_explain), stringResource(R.string.review_reason, reason))
    else flags.map { f ->
        when (f.kind) {
            ir.musictag.core.ReviewReason.Kind.MIX -> stringResource(R.string.reason_mix, f.detail)
            ir.musictag.core.ReviewReason.Kind.MISMATCH ->
                if (f.detail.isBlank()) stringResource(R.string.reason_mismatch_plain) else stringResource(R.string.reason_mismatch, f.detail)
            ir.musictag.core.ReviewReason.Kind.DURATION, ir.musictag.core.ReviewReason.Kind.LONG_FILE -> {
                val (a, b) = f.detail.split('/').map { it.toIntOrNull() }.let { (it.getOrNull(0)) to (it.getOrNull(1)) }
                if (f.kind == ir.musictag.core.ReviewReason.Kind.LONG_FILE) stringResource(R.string.reason_long_file)
                else stringResource(R.string.reason_duration, a?.let { ir.musictag.core.FullScan.formatTime(it.toDouble(), false) } ?: "?",
                    b?.let { ir.musictag.core.FullScan.formatTime(it.toDouble(), false) } ?: "?")
            }
            ir.musictag.core.ReviewReason.Kind.RETRIED -> stringResource(R.string.reason_retried, f.detail.toIntOrNull() ?: 0)
            ir.musictag.core.ReviewReason.Kind.NO_CONFIRM -> stringResource(R.string.reason_no_confirm)
            ir.musictag.core.ReviewReason.Kind.AUDIT -> stringResource(R.string.reason_audit)
        }
    }
    Surface(color = warnColor.copy(alpha = 0.12f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().darkMetallicBorder(RoundedCornerShape(10.dp))) {
        Column(Modifier.padding(10.dp)) {
            if (flags != null) Text(stringResource(R.string.reason_title), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
            for (l in lines) Row(Modifier.padding(top = 4.dp)) {
                Text("•", Modifier.padding(end = 6.dp), color = warnColor)
                Text(l, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Progress and result of "Check suspicious songs". */
@Composable
fun SuspectDialog(state: MainViewModel.SuspectState, onStop: () -> Unit, onShow: () -> Unit, onClose: () -> Unit) {
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = { if (state.finished) onClose() },
        title = { Text(stringResource(R.string.suspect_title)) },
        text = {
            Column {
                if (!state.finished) {
                    Text(if (state.total == 0) stringResource(R.string.suspect_reading)
                        else stringResource(R.string.suspect_progress, minOf(state.done + 1, state.total), state.total))
                    Spacer(Modifier.height(8.dp))
                    if (state.total > 0) LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                } else Text(if (state.found > 0) stringResource(R.string.suspect_done, state.checked, state.found)
                    else stringResource(R.string.suspect_none, state.checked))
            }
        },
        confirmButton = {
            if (!state.finished) TextButton(onClick = onStop) { Text(stringResource(R.string.stop)) }
            else if (state.found > 0) TextButton(onClick = onShow) { Text(stringResource(R.string.suspect_show)) }
            else TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
        },
        dismissButton = if (state.finished && state.found > 0) ({ TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } }) else null)
}

@Composable
private fun sourceName(src: String?) = when (src) {
    "shazam" -> stringResource(R.string.source_shazam)
    "Manual", "manual" -> stringResource(R.string.source_manual)
    "filename" -> stringResource(R.string.title_from_filename)
    "acoustid" -> "AcoustID"
    "audd" -> "AudD"
    "acrcloud" -> "ACRCloud"
    "text" -> stringResource(R.string.src_text_search)
    "deezer-text" -> stringResource(R.string.src_text_deezer)
    "itunes-text" -> stringResource(R.string.src_text_itunes)
    else -> src ?: "?"
}

@Composable
private fun skipReasonText(reason: String?) = when (reason) {
    "no_sample" -> stringResource(R.string.skip_no_sample)
    "no_key" -> stringResource(R.string.skip_no_key)
    "incomplete_key" -> stringResource(R.string.skip_incomplete_key)
    "long_file" -> stringResource(R.string.skip_long_file)
    else -> reason ?: ""
}

@Composable
fun ServiceAttemptsList(attempts: List<ir.musictag.core.ServiceAttempt>, modifier: Modifier = Modifier) {
    if (attempts.isEmpty()) return
    Column(modifier.padding(top = 8.dp)) {
        Text(stringResource(R.string.services_tried_title), fontWeight = FontWeight.Bold,
            style = MaterialTheme.typography.bodyMedium)
        for (a in attempts) {
            val name = sourceName(a.id)
            val line = when (a.outcome) {
                ir.musictag.core.AttemptOutcome.MATCH -> "$name: " + stringResource(R.string.attempt_match)
                ir.musictag.core.AttemptOutcome.NO_MATCH -> "$name: " + stringResource(R.string.attempt_no_match)
                ir.musictag.core.AttemptOutcome.SKIPPED -> "$name: " + stringResource(R.string.attempt_skipped, skipReasonText(a.reason))
                ir.musictag.core.AttemptOutcome.ERROR -> "$name: " + stringResource(R.string.attempt_error, a.detail ?: "")
            }
            // A Latin service name at the start would make the line LTR in a Persian UI: mark it RTL.
            val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
            Text(if (rtl) "\u200F$line" else line, style = MaterialTheme.typography.bodySmall, color = mutedColor,
                modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun NotFoundSummary(status: SongStatus.NotFound) {
    val othersRan = status.attempts.any { it.id != "shazam" && it.outcome != ir.musictag.core.AttemptOutcome.SKIPPED }
    val text = when {
        status.samples > 0 && othersRan -> stringResource(R.string.detail_not_found_tried, status.samples, status.quietSkipped)
        status.samples > 0 -> stringResource(R.string.detail_not_found_samples, status.samples, status.quietSkipped)
        else -> stringResource(R.string.detail_not_found)
    }
    Text(text, color = warnColor)
}

@Composable
internal fun SettingsContent(vm: MainViewModel, onDismiss: () -> Unit) {
            var adRulesOpen by remember { mutableStateOf(false) }
            if (adRulesOpen) AdRulesDialog(vm) { adRulesOpen = false }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsCard {
                Text(stringResource(R.string.setting_repair), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.setting_repair_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                OutlinedButton(onClick = { onDismiss(); vm.openRepair() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(stringResource(R.string.repair_button))
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.setting_suspect), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.setting_suspect_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                OutlinedButton(onClick = { onDismiss(); vm.startSuspectScan() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(stringResource(R.string.suspect_button))
                }
                }
                SettingsCard {
                Text(stringResource(R.string.setting_language), fontWeight = FontWeight.Bold)
                val lang = remember { mutableStateOf(currentAppLanguage()) }
                for ((tag, label) in listOf("" to stringResource(R.string.option_system_language), "fa" to "فارسی", "en" to "English")) {
                    RadioRow(label, lang.value == tag) { lang.value = tag; setAppLanguage(tag) }
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.setting_theme), fontWeight = FontWeight.Bold)
                for ((mode, res) in listOf(ThemeMode.AUTO to R.string.theme_auto, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark, ThemeMode.AMOLED to R.string.theme_amoled)) {
                    RadioRow(stringResource(res), vm.theme.value == mode) { vm.setTheme(mode) }
                }
                Text(stringResource(R.string.theme_auto_hint), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                Spacer(Modifier.height(12.dp))
                // 1.51: app colour (accent of the controls)
                AccentSettingsSection(vm)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_start_player))
                        Text(stringResource(R.string.setting_start_player_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.startInPlayer.value, onCheckedChange = { vm.setStartInPlayer(it) })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_auto_translate))
                        Text(stringResource(R.string.setting_auto_translate_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.autoTranslateLyrics.value, onCheckedChange = { vm.setAutoTranslateLyrics(it) })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_high_refresh))
                        Text(stringResource(R.string.setting_high_refresh_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.highRefresh.value, onCheckedChange = { vm.setHighRefresh(it) })
                }
                }
                SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_lyrics))
                        Text(stringResource(R.string.setting_lyrics_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.writeLyrics.value, onCheckedChange = { vm.setWriteLyrics(it) })
                }
                }
                SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.rename_on_fix))
                        Text(stringResource(R.string.rename_on_fix_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.renameOnFix.value, onCheckedChange = { vm.setRenameOnFix(it) })
                }
                }
                SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_strip_ads))
                        Text(stringResource(R.string.setting_strip_ads_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.stripAds.value, onCheckedChange = { vm.setStripAds(it) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    OutlinedButton(onClick = { adRulesOpen = true }) { Text(stringResource(R.string.ad_rules_edit), maxLines = 1, softWrap = false) }
                    OutlinedButton(onClick = { onDismiss(); vm.browse.setPlayerMode(false); vm.libraryToolsOpen.value = true }) {
                        Text(stringResource(R.string.library_tools), maxLines = 1, softWrap = false)
                    }
                }
                }
                SettingsCard {
                LaunchedEffect(Unit) { vm.refreshStorage() }
                LyricsStorageSection(
                    writeLyrics = vm.writeLyrics.value,
                    lrcInField = vm.lrcInField.value, onLrcInField = { vm.setLrcInField(it) },
                    writeSylt = vm.writeSylt.value, onWriteSylt = { vm.setWriteSylt(it) },
                    cleanScan = vm.cleanScan.value, busy = vm.backgroundJobRunning(),
                    onClean = { vm.startCleanStamps() }, onStopScan = { vm.stopCleanScan() },
                    storage = vm.storage.value, onDeleteBackups = { vm.deleteRepairBackups() },
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.setting_tr_layout), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.setting_tr_layout_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                Spacer(Modifier.height(4.dp))
                val layouts = listOf(
                    ir.musictag.core.TranslationLayout.CONTINUATION to R.string.tr_layout_continuation,
                    ir.musictag.core.TranslationLayout.INLINE to R.string.tr_layout_inline,
                    ir.musictag.core.TranslationLayout.DUPLICATE_STAMP to R.string.tr_layout_duplicate,
                )
                for ((layout, res) in layouts) {
                    RadioRow(stringResource(res), vm.translateLayout.value == layout) { vm.setTranslateLayout(layout) }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_always_notify))
                        Text(stringResource(R.string.setting_always_notify_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.alwaysNotify.value, onCheckedChange = { vm.setAlwaysNotify(it) })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_show_sounds))
                        Text(stringResource(R.string.setting_show_sounds_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.showSounds.value, onCheckedChange = { vm.setShowSounds(it) })
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.setting_full_scan_long))
                        Text(stringResource(R.string.setting_full_scan_long_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    }
                    Switch(checked = vm.fullScanLong.value, onCheckedChange = { vm.setFullScanLong(it) })
                }
                }
                SettingsCard {
                Text(stringResource(R.string.shazam_speed), fontWeight = FontWeight.Bold)
                LaunchedEffect(Unit) { vm.refreshShazamRate() }
                RadioRow(stringResource(R.string.shazam_mode_auto), !vm.shazamManualOn.value) { vm.setShazamPacing(false) }
                RadioRow(stringResource(R.string.shazam_mode_manual), vm.shazamManualOn.value) { vm.setShazamPacing(true) }
                if (vm.shazamManualOn.value) {
                    val mv = vm.shazamManualValues.value
                    // Sliders update the preview while dragging; the limiter gets the values when released.
                    var burst by remember(mv) { mutableFloatStateOf(mv.burst.toFloat()) }
                    var window by remember(mv) { mutableFloatStateOf(mv.windowMs / 1000f) }
                    var gap by remember(mv) { mutableFloatStateOf(mv.minGapMs / 1000f) }
                    fun commit() = vm.setShazamPacing(true, ir.musictag.core.ShazamRateLimiter.Manual(
                        burst.roundToInt(), window.roundToInt() * 1000L, (gap * 10).roundToInt() * 100L))
                    Text(stringResource(R.string.shazam_manual_requests, burst.roundToInt(), ir.musictag.core.ShazamRateLimiter.DEFAULT_BURST), style = MaterialTheme.typography.bodyMedium)
                    Slider(value = burst, onValueChange = { burst = it }, onValueChangeFinished = { commit() }, valueRange = 1f..10f, steps = 8)
                    Text(stringResource(R.string.shazam_manual_window, window.roundToInt(), (ir.musictag.core.ShazamRateLimiter.DEFAULT_WINDOW_MS / 1000).toInt()), style = MaterialTheme.typography.bodyMedium)
                    Slider(value = window, onValueChange = { window = it }, onValueChangeFinished = { commit() }, valueRange = 10f..120f)
                    Text(stringResource(R.string.shazam_manual_gap, "%.1f".format((gap * 10).roundToInt() / 10f), "%.1f".format(ir.musictag.core.ShazamRateLimiter.MIN_GAP_MS / 1000f)), style = MaterialTheme.typography.bodyMedium)
                    Slider(value = gap, onValueChange = { gap = it }, onValueChangeFinished = { commit() }, valueRange = 0f..30f)
                    val per = ir.musictag.core.ShazamRateLimiter.perMinute(burst.roundToInt(), window.roundToInt() * 1000L, (gap * 10).roundToInt() * 100L)
                    Text(stringResource(R.string.shazam_manual_readout, "%.1f".format(per)), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.shazam_manual_default_rate, "%.1f".format(ir.musictag.core.ShazamRateLimiter.Manual().perMinute)),
                        style = MaterialTheme.typography.bodySmall, color = mutedColor)
                    Text(stringResource(R.string.shazam_manual_note), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                }
                // Max samples per song (independent of Automatic / Manual pacing). 0 on the slider = Auto.
                val capStored = vm.shazamMaxSamples.value
                var capSlider by remember(capStored) { mutableFloatStateOf((capStored ?: 0).toFloat()) }
                val autoLabel = stringResource(R.string.shazam_max_samples_auto)
                val capNow = capSlider.roundToInt()
                Text(stringResource(R.string.shazam_max_samples, if (capNow <= 0) autoLabel else capNow.toString(), autoLabel),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                Slider(value = capSlider, onValueChange = { capSlider = it },
                    onValueChangeFinished = { vm.setShazamMaxSamples(capSlider.roundToInt().takeIf { it in 1..7 }) },
                    valueRange = 0f..7f, steps = 6)
                Text(stringResource(R.string.shazam_max_samples_hint), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                // Debug: what really went out (helps tell planned waits from real 429 refusals).
                LaunchedEffect(Unit) { while (true) { vm.refreshShazamStats(); kotlinx.coroutines.delay(2000) } }
                Text(stringResource(R.string.shazam_stats, vm.shazamStats.value.first, vm.shazamStats.value.second),
                    style = MaterialTheme.typography.bodySmall, color = mutedColor, modifier = Modifier.padding(top = 4.dp))
                // Automatic: the learned rate on its own line (Manual already shows the blue readout above).
                if (!vm.shazamManualOn.value)
                    Text(stringResource(R.string.shazam_rate_now, "%.1f".format(vm.shazamRate.value)),
                        style = MaterialTheme.typography.bodySmall, color = mutedColor, modifier = Modifier.padding(top = 4.dp))
                FilledTonalButton(onClick = { vm.resetShazamSpeed() }, modifier = Modifier.padding(top = 6.dp)) {
                    Text(stringResource(R.string.reset_shazam_speed))
                }
                }
                SettingsCard {
                Text(stringResource(R.string.trace_scan), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.trace_scan_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                FilledTonalButton(onClick = { vm.traceScan(); onDismiss() }, enabled = !vm.running.value && !vm.traceRunning.value && vm.songs.value.isNotEmpty(),
                    modifier = Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.trace_scan)) }
                }
                SettingsCard {
                Text(stringResource(R.string.setting_services), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.setting_services_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                val k = vm.keys.value
                KeyField(stringResource(R.string.key_acoustid), k.acoustIdKey) { vm.setKeys(vm.keys.value.copy(acoustIdKey = it)) }
                KeyField(stringResource(R.string.key_audd), k.auddToken) { vm.setKeys(vm.keys.value.copy(auddToken = it)) }
                KeyField(stringResource(R.string.key_acr_host), k.acrHost, secret = false) { vm.setKeys(vm.keys.value.copy(acrHost = it)) }
                KeyField(stringResource(R.string.key_acr_access), k.acrAccessKey) { vm.setKeys(vm.keys.value.copy(acrAccessKey = it)) }
                KeyField(stringResource(R.string.key_acr_secret), k.acrSecret) { vm.setKeys(vm.keys.value.copy(acrSecret = it)) }
                }
                Text("Music Tag Fixer " + FixedMarks.appVersion(LocalContext.current) + " · Vazirmatn font: SIL Open Font License 1.1",
                    style = MaterialTheme.typography.labelSmall, color = mutedColor, modifier = Modifier.padding(vertical = 8.dp))
            }
}

/** Rounded settings group on a raised surface. */
@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().darkMetallicBorder(MaterialTheme.shapes.large)) {
        Column(Modifier.padding(16.dp), content = content)
    }
}

/** Editable list of ad / site-name rules for "Remove site ads from tags". */
@Composable
internal fun AdRulesDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(vm.adRules.value.joinToString("\n")) }
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ad_rules_title)) },
        text = {
            Column {
                Text(stringResource(R.string.ad_rules_hint), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 360.dp).darkMetallicBorder(OutlinedTextFieldDefaults.shape),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content))
                TextButton(onClick = { text = ir.musictag.core.AdStripper.DEFAULT_RULES.joinToString("\n") }) { Text(stringResource(R.string.ad_rules_reset)) }
            }
        },
        confirmButton = { TextButton(onClick = { vm.setAdRules(ir.musictag.core.AdStripper.parseRules(text)); onDismiss() }) { Text(stringResource(R.string.ad_rules_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } })
}


/** Song info sheet plus the editors and previews its buttons open — shared by the main list and the Player screen. */
@Composable
fun SongOverlays(vm: MainViewModel, playQueue: List<Song>) {
    val browse = vm.browse
    val ctx = LocalContext.current
    val songs = vm.songs.value
    val running = vm.running.value
    val detail = browse.detailId.value?.let { id -> songs.firstOrNull { it.id == id } }
    val reviewEntry = detail?.let { ReviewStore.entries[it.id] }
    if (detail != null && reviewEntry != null && vm.status[detail.id] !is SongStatus.Working)
        ReviewDialog(vm, detail, reviewEntry, onEditTags = { browse.openDetail(null); browse.openTags(detail.id) }) { browse.openDetail(null) }
    else detail?.let { s -> SongDetailDialog(s, vm.status[s.id], vm.player, onFix = {
            val anyway = CheckItMarks.has(s.id) || ir.musictag.core.LongFilePolicy.needsCheckIt(s.durationMs)
            vm.fix(listOf(s), anyway = anyway); browse.openDetail(null)
        },
        onFullScan = { vm.fullScan(s); browse.openDetail(null) }, onEditLyrics = { browse.openLyrics(s.id) },
        onEditTags = { browse.openTags(s.id) },
        onPlay = {
            val i = playQueue.indexOfFirst { it.id == s.id }
            val q = if (i >= 0) playQueue else listOf(s)
            Playback.playPauseOrStart(ctx, q, if (i >= 0) i else 0)
        },
        running = running, vm = vm) { browse.openDetail(null) } }
    browse.lyricsId.value?.let { id -> songs.firstOrNull { it.id == id } }?.let { s ->
        LyricsEditorDialog(vm, s) { browse.openLyrics(null) }
    }
    browse.tagsId.value?.let { id -> songs.firstOrNull { it.id == id } }?.let { s ->
        TagEditorDialog(vm, s) { browse.openTags(null) }
    }
    vm.addToPlaylistIds.value?.let { ids -> AddToPlaylistDialog(vm, ids) { vm.addToPlaylistIds.value = null } }
    vm.lrcPreview.value?.let { preview ->
        LrcPreviewDialog(preview.lrc, busy = vm.lyricsBusy.value, onConfirm = {
            vm.writeSyncedLyrics(preview.song, preview.lrc) { }
        }, onDismiss = { if (!vm.lyricsBusy.value) vm.lrcPreview.value = null })
    }
    vm.translationPreview.value?.let { preview ->
        LrcPreviewDialog(preview.text, busy = vm.lyricsBusy.value, titleRes = preview.titleRes, captionRes = preview.captionRes, onConfirm = {
            vm.writeLyricsText(preview.song, preview.text, preview.savedMsg) { }
        }, onDismiss = { if (!vm.lyricsBusy.value) vm.translationPreview.value = null })
    }
}

@Composable
private fun SongDetailDialog(song: Song, status: SongStatus?, player: TracklistPlayer, running: Boolean, onFix: () -> Unit, onFullScan: () -> Unit,
                             onEditLyrics: () -> Unit = {}, onEditTags: () -> Unit = {}, onPlay: () -> Unit = {},
                             vm: MainViewModel? = null, onDismiss: () -> Unit) {
    // The file's current lyrics; reloaded after a save in the lyrics editor.
    val lyricsVersion = (vm?.lyricsVersion?.value ?: 0) + LyricsConvertManager.lyricsVersion.value + LyricsTranslateManager.lyricsVersion.value
    var lyricsState by remember(song.id) { mutableStateOf<ir.musictag.core.Tagger.LyricsState?>(null) }
    LaunchedEffect(song.id, lyricsVersion, status is SongStatus.Done) {
        if (vm != null && status !is SongStatus.Working) lyricsState = vm.loadLyricsState(song)
    }
    val fileLyrics = if (lyricsState?.hasSynced == true) lyricsState?.editorText else lyricsState?.plain
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        run {
            Surface(Modifier.fillMaxWidth(0.94f).safeDrawingPadding().fillMaxHeight(0.88f).darkMetallicBorder(RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
                    val done = status as? SongStatus.Done
                    val info = done?.info
                    SongCoverArt(
                        song,
                        Modifier.size(180.dp).clip(RoundedCornerShape(12.dp)).align(Alignment.CenterHorizontally),
                        override = done?.thumb,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(info?.title ?: song.title ?: song.displayName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(info?.artist ?: song.artist ?: "", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Field(stringResource(R.string.label_album), info?.album ?: song.album)
                    Field(stringResource(R.string.label_year), info?.year)
                    Field(stringResource(R.string.label_genre), info?.genre)
                    Field(stringResource(R.string.label_file), song.displayName)
                    val playingThis = Playback.current.value?.id == song.id && Playback.playing.value
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(onClick = onPlay, modifier = Modifier.fillMaxWidth()) {
                        Icon(if (playingThis) PlayerIcons.Pause else Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(if (playingThis) R.string.player_pause else R.string.player_play))
                    }
                    FixedMarks.marks[song.id]?.let { m ->
                        Text(stringResource(if (m.isLegacy) R.string.fixed_info_legacy else if (m.isFullScan) R.string.fixed_info_fullscan else R.string.fixed_info, m.version, m.date),
                            color = successColor, style = MaterialTheme.typography.bodySmall)
                    }
                    if (FixedMarks.marks[song.id] == null) LegacyMarks.probable[song.id]?.let { r ->
                        Text(stringResource(R.string.probably_fixed), color = probableColor, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.trace_score, r.score, r.threshold, r.traits.map { traitLabel(it) }.joinToString(", ")),
                            color = probableColor, style = MaterialTheme.typography.bodySmall)
                    }
                    if (RejectedMarks.has(song.id)) {
                        Text(stringResource(R.string.rejected_by_you), color = rejectedColor, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = { vm?.clearRejectedMarks(listOf(song)) }, enabled = vm != null) {
                            Text(stringResource(R.string.remove_rejected_mark))
                        }
                    }
                    val showCheckIt = CheckItMarks.has(song.id) || status is SongStatus.CheckIt ||
                        (FixedMarks.marks[song.id] == null && ir.musictag.core.LongFilePolicy.needsCheckIt(song.durationMs))
                    if (showCheckIt) {
                        Text(stringResource(R.string.check_it), color = checkItColor, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.check_it_hint), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                        if (CheckItMarks.has(song.id)) {
                            Spacer(Modifier.height(6.dp))
                            OutlinedButton(onClick = { vm?.clearCheckItMarks(listOf(song)) }, enabled = vm != null) {
                                Text(stringResource(R.string.remove_check_it_mark))
                            }
                        }
                    }
                    info?.source?.let { src ->
                        val name = when (src) {
                            "shazam" -> stringResource(R.string.source_shazam)
                            "acoustid" -> "AcoustID / MusicBrainz"
                            "audd" -> "AudD"
                            "acrcloud" -> "ACRCloud"
                            "deezer-text" -> stringResource(R.string.src_text_deezer)
                            "itunes-text" -> stringResource(R.string.src_text_itunes)
                            else -> src
                        }
                        Text(stringResource(R.string.recognized_by, name), color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    when (status) {
                        is SongStatus.NotFound -> {
                            NotFoundSummary(status)
                            ServiceAttemptsList(status.attempts)
                        }
                        is SongStatus.Failed -> {
                            if (status.network != null) Column {
                                Text(stringResource(R.string.detail_network_error, status.network), color = errorColor, fontWeight = FontWeight.Bold)
                                status.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = mutedColor) }
                            } else Text(stringResource(R.string.detail_error, status.messageRes?.let { stringResource(it) } ?: status.detail.orEmpty()), color = errorColor)
                            ServiceAttemptsList(status.attempts)
                        }
                        is SongStatus.ProbablyMix -> ServiceAttemptsList(status.attempts)
                        is SongStatus.Working -> Text(stringResource(status.stepRes), color = MaterialTheme.colorScheme.primary)
                        else -> {}
                    }
                    done?.tracklist?.let { TracklistView(song, it, done.partialNetwork, player) }
                    vm?.message?.value?.let { m ->
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(m.res, *m.args.toTypedArray()), color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    if (done?.tracklist == null) {
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.lyrics_title), fontWeight = FontWeight.Bold)
                        val edited = vm != null && song.id in vm.lyricsEditedIds
                        val fromFix = if (!edited) info?.let { it.plainLyrics ?: it.syncedLyrics?.let { s -> ir.musictag.core.Lyrics.lrcToPlain(s) } } else null
                        val lyr = fileLyrics?.takeIf { it.isNotBlank() } ?: fromFix
                        if (lyr.isNullOrBlank()) Text(stringResource(if (lyricsState == null && vm != null && fromFix == null) R.string.loading else R.string.lyrics_none), color = mutedColor)
                        else {
                            if (info != null && !edited && !fromFix.isNullOrBlank()) {
                                val shazam = stringResource(R.string.source_shazam)
                                val src = when (info.lyricsSource) { "shazam" -> shazam; "lrclib" -> "LRCLIB"; "shazam+lrclib" -> "$shazam + LRCLIB"; else -> "" }
                                val synced = if (info.syncedLyrics != null || lyricsState?.hasSynced == true) " " + stringResource(R.string.lyrics_synced) else ""
                                Text(stringResource(R.string.lyrics_source, src) + synced, style = MaterialTheme.typography.labelSmall, color = mutedColor)
                            } else if (lyricsState?.hasSynced == true) {
                                Text(stringResource(R.string.lyrics_synced), style = MaterialTheme.typography.labelSmall, color = mutedColor)
                            }
                            Spacer(Modifier.height(4.dp))
                            SelectionContainer {
                                Text(lyr, style = MaterialTheme.typography.bodyMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                                    modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                    // Directly below the lyrics.
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onEditTags, enabled = status !is SongStatus.Working && status !is SongStatus.Queued, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.edit_tags), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = onEditLyrics, enabled = status !is SongStatus.Working && status !is SongStatus.Queued, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.edit_lyrics), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (vm != null) OutlinedButton(onClick = { vm.addToPlaylistIds.value = listOf(song.id) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Icon(AppIcons.PlaylistAdd, null, Modifier.size(IconSize.Small)); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.add_to_playlist), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    if (vm != null && lyricsState != null) {
                        Spacer(Modifier.height(8.dp))
                        LyricsConvertButtons(vm, song, lyricsState!!, enabled = status !is SongStatus.Working && status !is SongStatus.Queued)
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onFix, enabled = status !is SongStatus.Working && status !is SongStatus.Queued) {
                            val anyway = showCheckIt
                            Text(stringResource(if (running) R.string.add_to_queue_one else if (anyway) R.string.fix_anyway else if (info != null && done?.tracklist == null) R.string.fix_again else R.string.fix_one))
                        }
                        OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
                    }
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = onFullScan, enabled = status !is SongStatus.Working && status !is SongStatus.Queued) { Text(stringResource(R.string.full_scan)) }
                    Text(stringResource(R.string.full_scan_desc), style = MaterialTheme.typography.bodySmall, color = mutedColor)
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    Row(Modifier.padding(vertical = 2.dp)) {
        Text("$label: ", color = mutedColor)
        Text(value)
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun KeyField(label: String, value: String, secret: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, label = { Text(label) },
        visualTransformation = if (secret && value.isNotEmpty()) androidx.compose.ui.text.input.PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).darkMetallicBorder(OutlinedTextFieldDefaults.shape),
    )
}

/** Tracklist of a full scan; tapping a time plays the file from there (player lives in the ViewModel). */
@Composable
private fun TracklistView(song: Song, result: ir.musictag.core.FullScan.Result, partialNetwork: String?, player: TracklistPlayer) {
    val context = LocalContext.current
    val playingIndex = if (player.songId.value == song.id) player.playingIndex.value else -1
    Spacer(Modifier.height(12.dp))
    Text(stringResource(R.string.tracklist_title, result.segments.size), fontWeight = FontWeight.Bold)
    if (partialNetwork != null) Text(stringResource(R.string.tracklist_partial, partialNetwork), color = errorColor,
        style = MaterialTheme.typography.bodySmall)
    Text(stringResource(R.string.tracklist_hint), style = MaterialTheme.typography.labelSmall, color = mutedColor)
    val long = result.durationSec >= 3600
    result.segments.forEachIndexed { i, seg ->
        Row(Modifier.fillMaxWidth().clickable { player.playFrom(context, song, i, seg.startSec) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(ir.musictag.core.FullScan.formatTime(seg.startSec, long), color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold, modifier = Modifier.width(72.dp))
            Text(seg.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (playingIndex == i) Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
        }
    }
    if (playingIndex >= 0) TextButton(onClick = { player.pause() }) { Text(stringResource(R.string.pause)) }
}

/** Manual lyrics editor: current plain lyrics, Paste / Clear, Google search, Save (LRC also writes synced lyrics). */
@Composable
private fun LyricsEditorDialog(vm: MainViewModel, song: Song, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var text by rememberSaveable(song.id) { mutableStateOf("") }
    var loaded by rememberSaveable(song.id) { mutableStateOf(false) }
    var fileState by remember(song.id) { mutableStateOf<ir.musictag.core.Tagger.LyricsState?>(null) }
    val lyricsVersion = vm.lyricsVersion.value + LyricsConvertManager.lyricsVersion.value + LyricsTranslateManager.lyricsVersion.value
    LaunchedEffect(song.id, lyricsVersion) {
        fileState = vm.loadLyricsState(song)
        text = vm.loadLyricsForEditor(song)
        loaded = true
    }
    val busy = vm.lyricsBusy.value
    val isLrc = remember(text) { ir.musictag.core.Lyrics.isLrc(text) }
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.96f).safeDrawingPadding().fillMaxHeight(0.9f).darkMetallicBorder(RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.edit_lyrics), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(song.title ?: song.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist?.takeIf { it != "<unknown>" } ?: "", style = MaterialTheme.typography.bodySmall, color = mutedColor, maxLines = 1)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = text, onValueChange = { text = it }, enabled = loaded && !busy,
                    modifier = Modifier.fillMaxWidth().weight(1f).darkMetallicBorder(OutlinedTextFieldDefaults.shape),
                    // Content direction: Persian lines right-to-left, Latin lines left-to-right.
                    textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                    placeholder = { Text(stringResource(if (loaded) R.string.lyrics_editor_hint else R.string.loading)) })
                Text(stringResource(if (isLrc) R.string.lyrics_editor_lrc else R.string.lyrics_editor_plain),
                    style = MaterialTheme.typography.labelSmall, color = mutedColor, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { clipboard.getText()?.text?.let { text = it } }, enabled = loaded && !busy) { Text(stringResource(R.string.paste)) }
                    OutlinedButton(onClick = { text = "" }, enabled = loaded && !busy) { Text(stringResource(R.string.clear)) }
                }
                if (loaded) {
                    Spacer(Modifier.height(8.dp))
                    LyricsConvertButtons(vm, song, fileState ?: ir.musictag.core.Tagger.LyricsState(),
                        editorText = text, enabled = loaded && !busy)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val q = listOfNotNull(song.artist?.takeIf { it != "<unknown>" }, song.title ?: song.displayName.substringBeforeLast('.'), "lyrics").joinToString(" ")
                        val uri = android.net.Uri.parse("https://www.google.com/search?q=" + java.net.URLEncoder.encode(q, "UTF-8"))
                        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                    }) { Text(stringResource(R.string.search_lyrics_google), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                vm.message.value?.let { m ->
                    Text(stringResource(m.res, *m.args.toTypedArray()), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cancel)) }
                    Button(onClick = { vm.saveLyrics(song, text) { ok -> if (ok) onDismiss() } }, enabled = loaded && !busy, modifier = Modifier.weight(1f)) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.save))
                    }
                }
            }
        }
    }
}


@Composable
private fun LyricsConvertButtons(vm: MainViewModel, song: Song, state: ir.musictag.core.Tagger.LyricsState,
                                 editorText: String? = null, enabled: Boolean) {
    val scope = rememberCoroutineScope()
    val isMp3 = song.extension == "mp3"
    val isLrcNow = editorText?.let { ir.musictag.core.Lyrics.isLrc(it) } ?: state.fieldIsLrc
    val showToPlain = state.hasSylt || isLrcNow
    val showToLrcLocal = isLrcNow && !state.hasSylt && isMp3
    val showToLrcFetch = !state.hasSylt && !isLrcNow
    val sourceText = editorText?.takeIf { it.isNotBlank() } ?: state.editorText
    val canTranslate = sourceText.isNotBlank()
    val alreadyTr = canTranslate && ir.musictag.core.LyricsTranslate.hasTranslation(sourceText)
    var fetching by remember { mutableStateOf(false) }
    val canClick = enabled && !fetching && !vm.lyricsBusy.value
    if (!showToPlain && !showToLrcLocal && !showToLrcFetch && !canTranslate) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (showToPlain) {
            OutlinedButton(onClick = { vm.convertLyricsToPlain(song, editorText) { } }, enabled = canClick, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.convert_to_plain), maxLines = 2)
            }
        }
        if (showToLrcLocal) {
            OutlinedButton(onClick = {
                val lrc = editorText?.takeIf { ir.musictag.core.Lyrics.isLrc(it) } ?: state.editorText
                vm.writeSyncedLyrics(song, lrc) { }
            }, enabled = canClick, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.convert_to_lrc), maxLines = 2)
            }
        }
        if (showToLrcFetch) {
            OutlinedButton(onClick = {
                fetching = true
                scope.launch {
                    val (result, needTags) = try { vm.fetchSyncedLyrics(song) } finally { fetching = false }
                    when {
                        needTags -> vm.message.value = UiMessage(R.string.lyrics_need_tags)
                        result is ir.musictag.core.Lyrics.SyncedFetch.Found -> vm.lrcPreview.value = LrcPreview(song, result.lrc)
                        result is ir.musictag.core.Lyrics.SyncedFetch.NetworkError -> vm.message.value = UiMessage(R.string.lyrics_lrc_network)
                        else -> vm.message.value = UiMessage(R.string.lyrics_lrc_not_found)
                    }
                }
            }, enabled = canClick, modifier = Modifier.fillMaxWidth()) {
                if (fetching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.convert_to_lrc), maxLines = 2)
            }
        }
        if (canTranslate && !alreadyTr) {
            OutlinedButton(onClick = { vm.previewTranslation(song, editorText) }, enabled = canClick, modifier = Modifier.fillMaxWidth()) {
                if (vm.lyricsBusy.value) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(stringResource(R.string.translate_lyrics), maxLines = 2)
            }
        }
        if (alreadyTr) {
            OutlinedButton(onClick = { vm.previewRelayout(song, editorText) }, enabled = canClick, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.relayout_translation), maxLines = 2)
            }
            OutlinedButton(onClick = { vm.previewRemoveTranslation(song, editorText) }, enabled = canClick, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.remove_translation), maxLines = 2)
            }
        }
    }
}

@Composable
private fun LrcPreviewDialog(lrc: String, busy: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit,
                             titleRes: Int = R.string.lyrics_lrc_preview_title, captionRes: Int? = null) {
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.96f).safeDrawingPadding().fillMaxHeight(0.9f).darkMetallicBorder(RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Text(stringResource(titleRes), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (captionRes != null) {
                    Text(stringResource(captionRes), style = MaterialTheme.typography.bodySmall, color = mutedColor,
                        modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val scroll = rememberScrollState()
                    SelectionContainer(Modifier.fillMaxSize().verticalScroll(scroll)) {
                        Text(lrc, style = MaterialTheme.typography.bodyMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                            modifier = Modifier.fillMaxWidth())
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cancel)) }
                    Button(onClick = onConfirm, enabled = !busy, modifier = Modifier.weight(1f)) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text(stringResource(R.string.save_to_file), maxLines = 2)
                    }
                }
            }
        }
    }
}

/** Manual tag editor: title / artist / album / album artist / year / genre / track. Cover and lyrics are left alone. */
@Composable
internal fun TagEditorDialog(vm: MainViewModel, song: Song, onDismiss: () -> Unit) {
    var title by rememberSaveable(song.id) { mutableStateOf("") }
    var artist by rememberSaveable(song.id) { mutableStateOf("") }
    var album by rememberSaveable(song.id) { mutableStateOf("") }
    var albumArtist by rememberSaveable(song.id) { mutableStateOf("") }
    var year by rememberSaveable(song.id) { mutableStateOf("") }
    var genre by rememberSaveable(song.id) { mutableStateOf("") }
    var track by rememberSaveable(song.id) { mutableStateOf("") }
    var loaded by rememberSaveable(song.id) { mutableStateOf(false) }
    LaunchedEffect(song.id) {
        if (!loaded) {
            val f = vm.loadTags(song)
            title = f.title.orEmpty()
            artist = f.artist.orEmpty()
            album = f.album.orEmpty()
            albumArtist = f.albumArtist.orEmpty()
            year = f.year.orEmpty()
            genre = f.genre.orEmpty()
            track = f.track.orEmpty()
            loaded = true
        }
    }
    val busy = vm.tagsBusy.value
    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.96f).safeDrawingPadding().fillMaxHeight(0.9f).darkMetallicBorder(RoundedCornerShape(16.dp)), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.edit_tags), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(song.displayName, style = MaterialTheme.typography.bodySmall, color = mutedColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, enabled = loaded && !busy,
                        modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape), singleLine = true,
                        label = { Text(stringResource(R.string.label_title)) })
                    TextButton(
                        onClick = {
                            title = ir.musictag.core.FileNameParser.titleFromFileName(song.displayName, artist.ifBlank { song.artist })
                        },
                        enabled = loaded && !busy,
                    ) { Text(stringResource(R.string.title_from_filename)) }
                    OutlinedTextField(value = artist, onValueChange = { artist = it }, enabled = loaded && !busy,
                        modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape), singleLine = true,
                        label = { Text(stringResource(R.string.label_artist)) })
                    OutlinedTextField(value = album, onValueChange = { album = it }, enabled = loaded && !busy,
                        modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape), singleLine = true,
                        label = { Text(stringResource(R.string.label_album)) })
                    OutlinedTextField(value = albumArtist, onValueChange = { albumArtist = it }, enabled = loaded && !busy,
                        modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape), singleLine = true,
                        label = { Text(stringResource(R.string.label_album_artist)) })
                    OutlinedTextField(value = year, onValueChange = { year = it }, enabled = loaded && !busy,
                        modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape), singleLine = true,
                        label = { Text(stringResource(R.string.label_year)) })
                    OutlinedTextField(value = genre, onValueChange = { genre = it }, enabled = loaded && !busy,
                        modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape), singleLine = true,
                        label = { Text(stringResource(R.string.label_genre)) })
                    OutlinedTextField(value = track, onValueChange = { track = it }, enabled = loaded && !busy,
                        modifier = Modifier.fillMaxWidth().darkMetallicBorder(OutlinedTextFieldDefaults.shape), singleLine = true,
                        label = { Text(stringResource(R.string.label_track)) })
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.cancel)) }
                    Button(onClick = {
                        vm.saveTags(song, ir.musictag.core.Tagger.TextFields(
                            title = title, artist = artist, album = album, albumArtist = albumArtist,
                            year = year, genre = genre, track = track,
                        )) { ok -> if (ok) onDismiss() }
                    }, enabled = loaded && !busy, modifier = Modifier.weight(1f)) {
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.save))
                    }
                }
            }
        }
    }
}


/** Paparazzi / documentation preview of the library list with cover thumbnails. */
@Composable
fun LibraryCoverPreview(covers: List<android.graphics.Bitmap?>, titles: List<String>, artists: List<String>) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Music Tag Fixer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
        }
        HorizontalDivider()
        covers.forEachIndexed { i, bmp ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = false, onCheckedChange = {})
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bmp != null) Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Icon(Icons.Default.Star, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(titles.getOrElse(i) { "" }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
                    Text(artists.getOrElse(i) { "" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            HorizontalDivider(Modifier.padding(start = 72.dp))
        }
    }
}

/** Paparazzi / docs preview of the song-detail block that lists recognition attempts. */
@Composable
fun SongDetailServicesPreview(
    title: String,
    artist: String,
    samples: Int,
    quietSkipped: Int,
    attempts: List<ir.musictag.core.ServiceAttempt>,
    cover: android.graphics.Bitmap? = null,
) {
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.padding(20.dp)) {
            Box(
                Modifier.size(180.dp).clip(RoundedCornerShape(12.dp)).align(Alignment.CenterHorizontally)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) androidx.compose.foundation.Image(
                    cover.asImageBitmap(), contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                ) else Icon(Icons.Default.Star, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(artist, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            NotFoundSummary(SongStatus.NotFound(samples, quietSkipped, attempts))
            ServiceAttemptsList(attempts)
        }
    }
}
