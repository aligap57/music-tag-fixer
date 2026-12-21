@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ir.musictag.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.musictag.app.PlayerIcons
import ir.musictag.core.EqPresets
import ir.musictag.core.NowPlayingLayout
import ir.musictag.core.PlaybackLyrics
import ir.musictag.core.SleepTimer
import kotlinx.coroutines.delay

@Composable
fun PlayerScreen(model: AppModel) {
    val p = model.player
    if (p.current == null) {
        Column(Modifier.fillMaxSize()) {
            if (model.canGoBack) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BackButton({ model.goBack() })
                }
            }
            EmptyState(S.nothingPlaying, S.nothingPlayingSub) {
                Button(onClick = { p.toggle() }, enabled = model.songs.isNotEmpty()) { Text(S.playLibrary) }
            }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        when (model.playerTab) {
            1 -> QueueView(model)
            else -> NowPlaying(model)
        }
    }
}

@Composable
private fun NowPlaying(model: AppModel) {
    val p = model.player
    val item = p.current ?: return
    val top by animateColorAsState(Color(p.colors.top), tween(600))
    val bottom by animateColorAsState(Color(p.colors.bottom), tween(600))
    val accent by animateColorAsState(Color(p.colors.accent), tween(600))
    val onAccent = Color(p.colors.onAccent)
    val white = Color(0xFFF7F7FA)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, bottom)))) {
        Row(Modifier.fillMaxSize().padding(28.dp)) {
            Column(Modifier.width(400.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    BackButton({ model.goBack() }, tint = white)
                    Text(S.nowPlaying, color = white.copy(alpha = 0.75f), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(start = 4.dp))
                    TextButton(onClick = { model.playerTab = 1 }) { Text(S.queueCount.format(p.queue.size), color = white) }
                }
                Spacer(Modifier.height(10.dp))
                BytesCover(p.coverBytes, 340.dp, RoundedCornerShape(24.dp), item.title)
                Spacer(Modifier.height(20.dp))
                Text(item.title, color = white, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                Text(item.artist.ifBlank { item.displayName }, color = white.copy(alpha = 0.8f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.current.album?.let { Text(it, color = white.copy(alpha = 0.6f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.height(16.dp))
                Ltr { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SeekBar(model, accent, white)
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(onClick = { p.toggleShuffle() }) { Icon(PlayerIcons.Shuffle, S.shuffle, tint = if (p.shuffle) accent else white.copy(alpha = 0.6f)) }
                    IconButton(onClick = { p.previous() }, modifier = Modifier.size(52.dp)) { Icon(PlayerIcons.SkipPrevious, S.previous, tint = white, modifier = Modifier.size(32.dp)) }
                    FilledIconButton(onClick = { p.toggle() }, modifier = Modifier.size(68.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = onAccent)) {
                        Icon(if (p.playing) PlayerIcons.Pause else Icons.Filled.PlayArrow, if (p.playing) S.pause else S.play, modifier = Modifier.size(36.dp))
                    }
                    IconButton(onClick = { p.next() }, modifier = Modifier.size(52.dp)) { Icon(PlayerIcons.SkipNext, S.next, tint = white, modifier = Modifier.size(32.dp)) }
                    IconButton(onClick = { p.cycleRepeat() }) {
                        Icon(if (p.repeat == RepeatMode.ONE) PlayerIcons.RepeatOne else PlayerIcons.Repeat, S.repeat,
                            tint = if (p.repeat != RepeatMode.OFF) accent else white.copy(alpha = 0.6f))
                    }
                }
                } }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(S.volume, color = white.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                    Slider(p.volume, { p.updateVolume(it) }, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = white.copy(alpha = 0.2f)))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SleepButton(model, white, accent)
                    EqButton(model, white, accent)
                    OutlinedButton(onClick = { model.focused = item; model.detailTab = 2; model.navigateTo(Section.LIBRARY) }) {
                        Text(S.editLyrics, color = white)
                    }
                }
            }
            Spacer(Modifier.width(32.dp))
            LyricsPanel(model, Modifier.weight(1f).fillMaxHeight(), white, accent)
        }
    }
}

@Composable
private fun SeekBar(model: AppModel, accent: Color, white: Color) {
    val p = model.player
    var dragging by remember { mutableStateOf<Float?>(null) }
    val dur = p.durationMs.coerceAtLeast(1)
    val frac = dragging ?: (p.positionMs.toFloat() / dur).coerceIn(0f, 1f)
    Slider(
        frac, { dragging = it }, onValueChangeFinished = { dragging?.let { p.seek((it * dur).toLong()) }; dragging = null },
        colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = white.copy(alpha = 0.2f)),
    )
    Row(Modifier.fillMaxWidth()) {
        Text(formatTime((frac * dur).toLong()), color = white.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.weight(1f))
        Text(formatTime(p.durationMs), color = white.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun SleepButton(model: AppModel, white: Color, accent: Color) {
    val p = model.player
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text(if (p.sleepMode != null) S.sleepIn.format(SleepTimer.label(p.sleepRemainingMs)) else S.sleepTimer,
                color = if (p.sleepMode != null) accent else white)
        }
        DropdownMenu(open, { open = false }) {
            SleepTimer.PRESET_MINUTES.forEach { m -> DropdownMenuItem(text = { Text(S.minutes.format(m)) }, onClick = { open = false; p.startSleep(m) }) }
            DropdownMenuItem(text = { Text(S.endOfTrack) }, onClick = { open = false; p.sleepEndOfTrack() })
            if (p.sleepMode != null) DropdownMenuItem(text = { Text(S.cancelTimer) }, onClick = { open = false; p.cancelSleep() })
        }
    }
}

@Composable
private fun EqButton(model: AppModel, white: Color, accent: Color) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text(S.equalizer, color = if (model.player.eqEnabled) accent else white) }
    if (open) EqDialog(model) { open = false }
}

@Composable
fun EqDialog(model: AppModel, onDismiss: () -> Unit) {
    val p = model.player
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.equalizer) },
        text = {
            Column(Modifier.width(520.dp)) {
                SwitchRow(S.eqOn, p.eqEnabled) { p.setEq(enabled = it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val cur = EqPresets.match(p.eqGains, p.eqBass)
                    EqPresets.ALL.forEach { pr ->
                        FilterChip(selected = cur?.id == pr.id, onClick = { p.applyPreset(pr) }, label = { Text(S.presetName(pr.id)) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                EqPresets.REFERENCE_HZ.forEachIndexed { i, hz ->
                    val g = p.eqGains.getOrElse(i) { 0f }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (hz >= 1000) "%.1f kHz".format(hz / 1000.0) else "$hz Hz", modifier = Modifier.width(76.dp), style = MaterialTheme.typography.labelMedium)
                        Slider(g, { v -> p.setEq(gains = p.eqGains.toMutableList().also { it[i] = (Math.round(v * 2) / 2f) }) },
                            valueRange = -12f..12f, modifier = Modifier.weight(1f), enabled = p.eqEnabled)
                        Text("%+.1f dB".format(g), modifier = Modifier.width(70.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(S.bassBoost, modifier = Modifier.width(76.dp), style = MaterialTheme.typography.labelMedium)
                    Slider(p.eqBass.toFloat(), { p.setEq(bass = it.toInt()) }, valueRange = 0f..1000f, modifier = Modifier.weight(1f), enabled = p.eqEnabled)
                    Text("${p.eqBass / 10}%", modifier = Modifier.width(70.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
                }
                Text(S.eqNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text(S.close) } },
        dismissButton = { TextButton(onClick = { p.applyPreset(EqPresets.ALL.first()) }) { Text(S.reset) } },
    )
}

/**
 * Synced lyrics with free scrolling: content padding of half the viewport lets the first and last line reach the
 * middle without leaving the screen; a user scroll pauses auto-follow for [NowPlayingLayout.USER_SCROLL_PAUSE_MS].
 */
@Composable
private fun LyricsPanel(model: AppModel, modifier: Modifier, white: Color, accent: Color) {
    val p = model.player
    val item = p.current ?: return
    Column(modifier.clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = 0.18f)).padding(vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(S.lyrics, color = white, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            val synced = p.groups.isNotEmpty() && !NowPlayingLayout.isUnsynced(p.groups)
            if (synced) {
                Text(S.sync, color = white.copy(alpha = 0.7f), style = MaterialTheme.typography.labelMedium)
                RepeatIconButton("−", NowPlayingLayout.canNudgeOffsetDown(p.offsetMs), white) { p.nudgeOffset(-NowPlayingLayout.OFFSET_TAP_MS) }
                Text(NowPlayingLayout.formatOffset(p.offsetMs), color = white, style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.widthIn(min = 54.dp), textAlign = TextAlign.Center)
                RepeatIconButton("+", NowPlayingLayout.canNudgeOffsetUp(p.offsetMs), white) { p.nudgeOffset(NowPlayingLayout.OFFSET_TAP_MS) }
                if (p.offsetMs != 0) {
                    TextButton(onClick = { p.resetOffset() }) { Text(S.reset, color = white.copy(alpha = 0.8f)) }
                    TextButton(enabled = !model.lyricsBusy, onClick = { model.saveLyricsOffset(item, p.offsetMs) }) { Text(S.saveTiming, color = accent) }
                }
                Spacer(Modifier.width(8.dp))
            }
            TextButton(onClick = { p.shrinkFont() }, enabled = NowPlayingLayout.canShrinkFont(p.fontSp)) { Text("A−", color = white) }
            TextButton(onClick = { p.growFont() }, enabled = NowPlayingLayout.canGrowFont(p.fontSp)) { Text("A+", color = white) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !p.lyricsLoaded -> {}
                p.groups.isEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(S.noLyricsForSong, color = white.copy(alpha = 0.7f))
                    TextButton(onClick = { model.focused = item; model.detailTab = 2; model.navigateTo(Section.LIBRARY) }) { Text(S.findLyrics, color = accent) }
                }
                NowPlayingLayout.isUnsynced(p.groups) -> UnsyncedLyrics(model, white)
                else -> SyncedLyrics(model, white, accent)
            }
        }
    }
}

@Composable
private fun RepeatIconButton(label: String, enabled: Boolean, color: Color, onTap: () -> Unit) {
    // Click = one step; holding repeats (like Android 1.47).
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        delay(450)
        while (pressed) { onTap(); delay(110) }
    }
    Box(
        Modifier.size(34.dp).clip(RoundedCornerShape(50)).background(color.copy(alpha = if (enabled) 0.14f else 0.05f))
            .clickable(enabled = enabled) { onTap() }
            .pointerHold { pressed = it },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = color.copy(alpha = if (enabled) 1f else 0.4f), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
}

private fun Modifier.pointerHold(onChange: (Boolean) -> Unit): Modifier = this.then(
    Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent()
                when (e.type) {
                    androidx.compose.ui.input.pointer.PointerEventType.Press -> onChange(true)
                    androidx.compose.ui.input.pointer.PointerEventType.Release, androidx.compose.ui.input.pointer.PointerEventType.Exit -> onChange(false)
                    else -> {}
                }
            }
        }
    }
)

@Composable
private fun UnsyncedLyrics(model: AppModel, white: Color) {
    val p = model.player
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 20.dp)) {
        p.groups.forEach { g ->
            Text(g.original, color = white.copy(alpha = NowPlayingLayout.STATIC_ALPHA), fontSize = p.fontSp.sp, lineHeight = (p.fontSp * 1.35f).sp,
                fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                modifier = Modifier.padding(vertical = 4.dp))
            g.translation?.let {
                Text(it, color = white.copy(alpha = 0.7f), fontSize = NowPlayingLayout.translationSp(p.fontSp).sp,
                    style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Rtl), modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SyncedLyrics(model: AppModel, white: Color, accent: Color) {
    val p = model.player
    val groups = p.groups
    val state = rememberLazyListState()
    val active = PlaybackLyrics.indexAt(groups, p.positionMs, p.offsetMs)
    // 1.52: before the first timestamp (active == -1) still centre the first timed line, shown as upcoming.
    val center = PlaybackLyrics.centerIndex(groups, p.positionMs, p.offsetMs)
    val lyricsKey = NowPlayingLayout.lyricsContentKey(groups)
    var snappedFor by remember { mutableStateOf<String?>(null) }
    var viewportPx by remember { mutableIntStateOf(0) }
    var pausedUntil by remember { mutableLongStateOf(0L) }
    var programmatic by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current

    LaunchedEffect(state.isScrollInProgress) {
        if (state.isScrollInProgress && !programmatic) pausedUntil = System.currentTimeMillis() + NowPlayingLayout.USER_SCROLL_PAUSE_MS
    }
    LaunchedEffect(Unit) { while (true) { delay(500); tick++ } }
    LaunchedEffect(center, lyricsKey, tick >= 0 && NowPlayingLayout.shouldAutoFollow(pausedUntil, System.currentTimeMillis()), viewportPx) {
        if (center < 0 || viewportPx == 0 || !NowPlayingLayout.shouldAutoFollow(pausedUntil, System.currentTimeMillis())) return@LaunchedEffect
        val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == center }
        val itemH = info?.size ?: with(density) { (p.fontSp * 2).sp.roundToPx() }
        val snap = snappedFor != lyricsKey
        programmatic = true
        try {
            // contentPadding top = viewport / 2, so offset itemH / 2 puts the line's centre in the middle.
            if (snap) state.scrollToItem(center, itemH / 2) else state.animateScrollToItem(center, itemH / 2)
            snappedFor = lyricsKey
        } catch (_: Exception) {
        } finally { programmatic = false }
    }
    val pad = with(density) { (viewportPx / 2).toDp() }
    Box(Modifier.fillMaxSize().onSizeChanged { viewportPx = it.height }) {
        LazyColumn(state = state, contentPadding = PaddingValues(top = pad, bottom = pad), modifier = Modifier.fillMaxSize()) {
            itemsIndexed(groups) { i, g ->
                val isActive = i == active
                val alpha by animateFloatAsState(
                    when { isActive -> NowPlayingLayout.ACTIVE_ALPHA; i < active -> NowPlayingLayout.PASSED_ALPHA; else -> NowPlayingLayout.UPCOMING_ALPHA }, tween(NowPlayingLayout.ANIM_MS))
                val scale by animateFloatAsState(if (isActive) 1f else 0.92f, tween(NowPlayingLayout.ANIM_MS))
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { if (g.timed) { p.seek(PlaybackLyrics.seekPosition(g.startMs.toLong(), p.offsetMs)); pausedUntil = 0 } }
                        .padding(horizontal = 28.dp, vertical = 8.dp)
                        .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f) },
                ) {
                    Text(g.original, color = if (isActive) white else white, fontSize = p.fontSp.sp, lineHeight = (p.fontSp * 1.3f).sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                        style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
                    g.translation?.let {
                        Text(it, color = if (isActive) accent.copy(alpha = 0.95f) else white.copy(alpha = 0.8f), fontSize = NowPlayingLayout.translationSp(p.fontSp).sp,
                            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Rtl), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        val following = NowPlayingLayout.shouldAutoFollow(pausedUntil, System.currentTimeMillis()) || tick < 0
        if (!following && center >= 0) {
            FilledTonalButton(onClick = { pausedUntil = 0 }, modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)) { Text(S.backToCurrentLine) }
        }
    }
}

@Composable
private fun QueueView(model: AppModel) {
    val p = model.player
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackButton({ model.goBack() }, label = S.nowPlaying)
            Text(S.queue, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f).padding(start = 8.dp))
            OutlinedButton(onClick = { p.stop() }) { Text(S.clearQueue) }
        }
        Spacer(Modifier.height(8.dp))
        val state = rememberLazyListState(initialFirstVisibleItemIndex = p.index.coerceAtLeast(0))
        LazyColumn(state = state) {
            itemsIndexed(p.queue, key = { _, s -> s.id }) { i, s ->
                val cur = i == p.index
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (cur) c.secondaryContainer.copy(alpha = 0.6f) else Color.Transparent)
                        .clickable { p.playAt(i) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant, modifier = Modifier.width(32.dp))
                    SongCover(s, 40.dp, RoundedCornerShape(8.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal, color = if (cur) c.primary else c.onSurface)
                        Text(s.artist, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1)
                    }
                    Text(formatTime(s.durationMs), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                    IconButton(onClick = { p.moveInQueue(i, i - 1) }, enabled = i > 0) { Icon(Icons.Filled.KeyboardArrowUp, S.moveUp) }
                    IconButton(onClick = { p.moveInQueue(i, i + 1) }, enabled = i < p.queue.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, S.moveDown) }
                    IconButton(onClick = { p.removeFromQueue(s) }) { Icon(Icons.Filled.Close, S.remove) }
                }
            }
        }
    }
}
