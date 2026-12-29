package ir.musictag.app

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import ir.musictag.core.LyricLineGroup
import ir.musictag.core.LyricsTranslate
import ir.musictag.core.NowPlayingLayout
import ir.musictag.core.PlaybackLyrics
import kotlin.math.roundToInt

private val LyricWhite = Color.White
private val PlayerScrim = Color(0xE6101014)
private val CoverDimMatrix = ColorMatrix().apply {
    setToSaturation(0.35f)
    timesAssign(
        ColorMatrix(
            floatArrayOf(
                0.55f, 0f, 0f, 0f, 0f,
                0f, 0.55f, 0f, 0f, 0f,
                0f, 0f, 0.55f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        ),
    )
}

private val LyricAnim = tween<Float>(NowPlayingLayout.ANIM_MS, easing = FastOutSlowInEasing)
private val WeightAnim = tween<Int>(NowPlayingLayout.ANIM_MS, easing = FastOutSlowInEasing)
private val LyricScrollEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
private val LyricScrollSpec = tween<Float>(NowPlayingLayout.SCROLL_ANIM_MS, easing = LyricScrollEasing)

/** Compact bar above the bottom action bar. Hidden when nothing is loaded. */
@Composable
fun MiniPlayerBar(modifier: Modifier = Modifier) {
    val song = Playback.current.value ?: return
    val playing = Playback.playing.value
    val title = Playback.title.value.ifBlank { song.title ?: song.displayName }
    val artist = Playback.artist.value
    val cover = Playback.cover.value
    val ctx = LocalContext.current
    MiniPlayerBarContent(
        title = title,
        artist = artist,
        cover = cover,
        playing = playing,
        onOpen = { Playback.openNowPlaying() },
        onPrevious = { Playback.previous() },
        onToggle = { Playback.togglePlay(ctx) },
        onNext = { Playback.next() },
        onStop = { Playback.stop() },
        modifier = modifier,
    )
}

/** Bottom bar on the song list: cover, title, artist, then prev / play / next / close. */
@Composable
fun MiniPlayerBarContent(
    title: String,
    artist: String,
    cover: ImageBitmap?,
    playing: Boolean,
    onOpen: () -> Unit,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        color = scheme.surfaceContainerHigh,
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).sharedPlayer("np-container", bounds = true)
            .clip(RoundedCornerShape(18.dp)).clickable(onClick = onOpen).darkMetallicBorder(RoundedCornerShape(18.dp)),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(48.dp).sharedPlayer("np-cover").clip(RoundedCornerShape(10.dp)).background(scheme.primaryContainer),
                    Alignment.Center,
                ) {
                    if (cover != null) Image(cover, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Icon(AppIcons.Library, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(IconSize.Medium))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold, color = scheme.onSurface,
                    )
                    if (artist.isNotBlank()) Text(
                        artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                    )
                }
                // Always LTR so the order stays prev, play/pause, next, close.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Narrow screens / large fonts: drop "previous" so the title stays readable.
                        if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp /
                            androidx.compose.ui.platform.LocalDensity.current.fontScale >= 340f)
                            IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                                Icon(PlayerIcons.SkipPrevious, stringResource(R.string.player_prev), tint = scheme.onSurface)
                            }
                        IconButton(onClick = onToggle, modifier = Modifier.size(48.dp)) {
                            Icon(
                                if (playing) PlayerIcons.Pause else Icons.Filled.PlayArrow,
                                stringResource(if (playing) R.string.player_pause else R.string.player_play),
                                tint = scheme.onSurface,
                            )
                        }
                        IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                            Icon(PlayerIcons.SkipNext, stringResource(R.string.player_next), tint = scheme.onSurface)
                        }
                        IconButton(onClick = onStop, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.Close, stringResource(R.string.player_stop), tint = scheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NowPlayingScreen() {
    val song = Playback.current.value
    if (song == null) {
        Playback.closeNowPlaying()
        return
    }
    BackHandler { Playback.closeNowPlaying() }
    val ctx = LocalContext.current
    val playing = Playback.playing.value
    val vm: MainViewModel = viewModel()
    NowPlayingDisplayBoost(
        highRefresh = vm.highRefresh.value,
        keepScreenOn = playing,
        batchRunning = vm.running.value,
    )
    val title = Playback.title.value.ifBlank { song.title ?: song.displayName }
    val artist = Playback.artist.value
    val cover = Playback.cover.value
    val groups = Playback.lyricsGroups.value
    val dur = Playback.durationMs.value.coerceAtLeast(0L)
    // Read position only inside derivedStateOf so a 200 ms ticker does not
    // recompose the lyrics list (or re-blur the cover) unless the line changes.
    val highlightIndex by remember {
        derivedStateOf {
            PlaybackLyrics.indexAt(
                Playback.lyricsGroups.value,
                Playback.positionMs.value,
                vm.lyricsOffsetMs.value,
            )
        }
    }
    val centerIndex by remember {
        derivedStateOf {
            PlaybackLyrics.centerIndex(
                Playback.lyricsGroups.value,
                Playback.positionMs.value,
                vm.lyricsOffsetMs.value,
            )
        }
    }

    val androidCover = remember(cover) {
        runCatching { cover?.asAndroidBitmap()?.let { it.copy(it.config ?: Bitmap.Config.ARGB_8888, false) } }.getOrNull()
    }
    val preBlurred = remember(androidCover) { androidCover?.let { CoverBlur.prepare(it) } }

    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, view) }
        val prevLightStatus = insets?.isAppearanceLightStatusBars
        val prevLightNav = insets?.isAppearanceLightNavigationBars
        val prevStatus = window?.statusBarColor
        val prevNav = window?.navigationBarColor
        window?.statusBarColor = 0x00000000
        window?.navigationBarColor = 0x00000000
        insets?.isAppearanceLightStatusBars = false
        insets?.isAppearanceLightNavigationBars = false
        onDispose {
            if (window != null && insets != null) {
                prevStatus?.let { window.statusBarColor = it }
                prevNav?.let { window.navigationBarColor = it }
                prevLightStatus?.let { insets.isAppearanceLightStatusBars = it }
                prevLightNav?.let { insets.isAppearanceLightNavigationBars = it }
            }
        }
    }

    var palette by remember { mutableStateOf(ir.musictag.core.CoverPalette.fallback) }
    LaunchedEffect(androidCover) {
        palette = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { coverPaletteOf(androidCover) }
    }
    // 1.51: when the cover has no usable palette, the Now Playing accent follows the app's accent colour.
    val themePrimary = MaterialTheme.colorScheme.primary.toArgb()
    val themeOnPrimary = MaterialTheme.colorScheme.onPrimary.toArgb()
    val shownPalette = if (palette.fromCover) palette else palette.copy(accent = themePrimary, onAccent = themeOnPrimary)
    var sleepOpen by remember { mutableStateOf(false) }
    var eqOpen by remember { mutableStateOf(false) }
    if (sleepOpen) SleepTimerDialog { sleepOpen = false }
    if (eqOpen) EqualizerDialog { eqOpen = false }
    val sleepOn = Playback.sleepMode.value != null
    val lyricsFontSp = vm.lyricsFontSp.value
    val lyricsOffsetMs = vm.lyricsOffsetMs.value
    NowPlayingContent(
        palette = shownPalette,
        sleepLabel = if (sleepOn) ir.musictag.core.SleepTimer.label(Playback.sleepRemainingMs.value) else null,
        onSleep = { sleepOpen = true },
        onEqualizer = { eqOpen = true },
        title = title,
        artist = artist,
        cover = cover,
        preBlurred = preBlurred,
        groups = groups,
        activeIndex = highlightIndex,
        centerIndex = centerIndex,
        playing = playing,
        positionMs = null,
        durationMs = dur,
        lyricsFontSp = lyricsFontSp,
        onLyricsFontSmaller = { vm.shrinkLyricsFont() },
        onLyricsFontLarger = { vm.growLyricsFont() },
        lyricsOffsetMs = lyricsOffsetMs,
        onLyricsOffsetDown = { vm.addLyricsOffset(it) },
        onLyricsOffsetUp = { vm.addLyricsOffset(it) },
        onLyricsOffsetReset = { vm.resetLyricsOffset() },
        onLyricsOffsetSave = { vm.saveLyricsOffset(song) },
        lyricsOffsetSaving = vm.lyricsBusy.value,
        onClose = { Playback.closeNowPlaying() },
        onToggle = { Playback.togglePlay(ctx) },
        onPrevious = { Playback.previous() },
        onNext = { Playback.next() },
        shuffle = Playback.shuffle.value,
        repeatMode = Playback.repeatMode.value,
        onShuffle = { Playback.toggleShuffle() },
        onRepeat = { Playback.cycleRepeat() },
        onSeek = { Playback.seek(it) },
        onSeekAndPlay = { Playback.seekAndPlay(ctx, PlaybackLyrics.seekPosition(it, vm.lyricsOffsetMs.value)) },
    )
}

@Composable
private fun OffsetHoldButton(
    label: String,
    enabled: Boolean,
    sign: Int,
    description: String,
    onStep: (Int) -> Unit,
) {
    Box(
        Modifier
            .size(48.dp)
            .clearAndSetSemantics { contentDescription = description }
            .pointerInput(sign) {
                detectTapGestures(onPress = {
                    // Stay inside this gesture. A composition-scoped job kept running after the
                    // finger lifted or the limit disabled the button, so the offset stuck at ±60
                    // and the next song inherited it.
                    coroutineScope {
                        val job = launch {
                            var n = 0
                            while (isActive) {
                                onStep(sign * NowPlayingLayout.OFFSET_TAP_MS)
                                delay(if (n < 3) 140L else 45L)
                                n++
                            }
                        }
                        tryAwaitRelease()
                        job.cancel()
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = LyricWhite.copy(alpha = if (enabled) 0.95f else 0.35f),
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun LyricsOffsetRow(
    offsetMs: Int,
    onDown: (Int) -> Unit,
    onUp: (Int) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    saving: Boolean,
) {
    val canDown = NowPlayingLayout.canNudgeOffsetDown(offsetMs)
    val canUp = NowPlayingLayout.canNudgeOffsetUp(offsetMs)
    val laterLabel = stringResource(R.string.lyrics_offset_later)
    val earlierLabel = stringResource(R.string.lyrics_offset_earlier)
    val resetLabel = stringResource(R.string.lyrics_offset_reset)
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.lyrics_offset_label),
            color = LyricWhite.copy(alpha = 0.7f),
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        OffsetHoldButton("−", canDown, -1, laterLabel, onDown)
        Text(
            NowPlayingLayout.formatOffset(offsetMs),
            color = LyricWhite.copy(alpha = if (offsetMs != 0) 1f else 0.85f),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clearAndSetSemantics { contentDescription = resetLabel }
                .clickable(onClick = onReset)
                .padding(horizontal = 4.dp, vertical = 12.dp),
        )
        OffsetHoldButton("+", canUp, 1, earlierLabel, onUp)
    }
    if (offsetMs != 0) {
        TextButton(
            onClick = onSave,
            enabled = !saving,
            modifier = Modifier.padding(start = 8.dp),
        ) {
            Text(stringResource(R.string.lyrics_offset_save), color = LyricWhite, fontSize = 13.sp)
        }
    }
}

/**
 * Full-screen Now Playing body (no Dialog). Hosted as a [Box] overlay that is a sibling of
 * [Scaffold], so the layout is bounded by the window and never inherits an unbounded or
 * extra-tall parent. System-bar insets are applied here so the player card sits fully above
 * the navigation bar.
 *
 * The active lyric is placed so its center equals the lyrics viewport center in the same
 * layout pass (no delayed LazyList scroll).
 */
@Composable
fun NowPlayingContent(
    title: String,
    artist: String,
    cover: ImageBitmap?,
    preBlurred: Bitmap?,
    groups: List<LyricLineGroup>,
    activeIndex: Int,
    centerIndex: Int = activeIndex.coerceAtLeast(0),
    playing: Boolean,
    durationMs: Long,
    positionMs: Long? = null,
    onClose: () -> Unit,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekAndPlay: (Long) -> Unit,
    modifier: Modifier = Modifier,
    insets: WindowInsets = WindowInsets.safeDrawing,
    animateScroll: Boolean = true,
    lyricsFontSp: Int = NowPlayingLayout.ORIGINAL_SP,
    onLyricsFontSmaller: () -> Unit = {},
    onLyricsFontLarger: () -> Unit = {},
    lyricsOffsetMs: Int = 0,
    onLyricsOffsetDown: (Int) -> Unit = { _ -> },
    onLyricsOffsetUp: (Int) -> Unit = { _ -> },
    onLyricsOffsetReset: () -> Unit = {},
    onLyricsOffsetSave: () -> Unit = {},
    lyricsOffsetSaving: Boolean = false,
    palette: ir.musictag.core.CoverPalette.Colors = ir.musictag.core.CoverPalette.fallback,
    sleepLabel: String? = null,
    onSleep: (() -> Unit)? = null,
    onEqualizer: (() -> Unit)? = null,
    shuffle: Boolean = false,
    repeatMode: Int = androidx.media3.common.Player.REPEAT_MODE_OFF,
    onShuffle: () -> Unit = {},
    onRepeat: () -> Unit = {},
) {
    val accent = Color(palette.accent)
    Box(modifier.fillMaxSize().sharedPlayer("np-container", bounds = true).background(Color.Black)) {
        NowPlayingBackdrop(cover, preBlurred, palette)
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(insets),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        stringResource(R.string.close),
                        tint = LyricWhite,
                    )
                }
                Text(
                    stringResource(R.string.now_playing),
                    color = LyricWhite.copy(alpha = 0.9f),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val canShrink = NowPlayingLayout.canShrinkFont(lyricsFontSp)
                val canGrow = NowPlayingLayout.canGrowFont(lyricsFontSp)
                val shrinkLabel = stringResource(R.string.lyrics_font_smaller)
                val growLabel = stringResource(R.string.lyrics_font_larger)
                if (onSleep != null) {
                    if (sleepLabel != null) Text(sleepLabel, color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    IconButton(onClick = onSleep) {
                        Icon(AppIcons.Bedtime, stringResource(R.string.sleep_timer), tint = if (sleepLabel != null) accent else LyricWhite.copy(alpha = 0.9f),
                            modifier = Modifier.size(22.dp))
                    }
                }
                if (onEqualizer != null) IconButton(onClick = onEqualizer) {
                    Icon(AppIcons.Equalizer, stringResource(R.string.equalizer),
                        tint = if (AudioFx.enabled.value) accent else LyricWhite.copy(alpha = 0.9f), modifier = Modifier.size(22.dp))
                }
                IconButton(
                    onClick = onLyricsFontSmaller,
                    enabled = canShrink,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = shrinkLabel },
                ) {
                    Text(
                        "A−",
                        color = LyricWhite.copy(alpha = if (canShrink) 0.95f else 0.35f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                IconButton(
                    onClick = onLyricsFontLarger,
                    enabled = canGrow,
                    modifier = Modifier.clearAndSetSemantics { contentDescription = growLabel },
                ) {
                    Text(
                        "A+",
                        color = LyricWhite.copy(alpha = if (canGrow) 0.95f else 0.35f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (groups.any { it.timed }) {
                LyricsOffsetRow(
                    offsetMs = lyricsOffsetMs,
                    onDown = onLyricsOffsetDown,
                    onUp = onLyricsOffsetUp,
                    onReset = onLyricsOffsetReset,
                    onSave = onLyricsOffsetSave,
                    saving = lyricsOffsetSaving,
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clipToBounds(),
            ) {
                if (groups.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.lyrics_none_player),
                            color = LyricWhite.copy(alpha = 0.7f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                } else {
                    LyricsViewport(
                        groups = groups,
                        activeIndex = activeIndex,
                        centerIndex = centerIndex,
                        animateScroll = animateScroll,
                        originalFontSp = lyricsFontSp,
                        onSeekAndPlay = onSeekAndPlay,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            NowPlayingPlayerCard(
                title = title,
                artist = artist,
                cover = cover,
                blurred = preBlurred,
                playing = playing,
                positionMs = positionMs,
                durationMs = durationMs,
                onToggle = onToggle,
                onPrevious = onPrevious,
                onNext = onNext,
                onSeek = onSeek,
                palette = palette,
                shuffle = shuffle,
                repeatMode = repeatMode,
                onShuffle = onShuffle,
                onRepeat = onRepeat,
            )
        }
    }
}

/**
 * Places the active block so its center equals the viewport center in the same measure/layout
 * pass. A user drag or fling adds an offset and pauses auto-follow for 3 seconds, with the
 * range limited so the first and last lines can be centred but never leave the screen.
 * Follow resumes after the pause, when a line is tapped, or via "back to current line".
 *
 * Unsynced (plain) lyrics are a free, top-aligned list: no auto-follow, no centering, no
 * highlight. Scroll is only reset when the track (lyrics content) changes.
 */
@Composable
private fun LyricsViewport(
    groups: List<LyricLineGroup>,
    activeIndex: Int,
    centerIndex: Int,
    animateScroll: Boolean,
    originalFontSp: Int,
    onSeekAndPlay: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val unsynced = NowPlayingLayout.isUnsynced(groups)
    val unsyncedHolder = remember { UnsyncedScrollMode() }
    unsyncedHolder.value = unsynced
    // Read only in the placement / graphicsLayer phase so a running animation
    // never recomposes or remeasures the line list.
    val originAnim = remember { Animatable(0f) }
    val userOffset = remember { mutableFloatStateOf(0f) }
    var followPausedUntil by remember { mutableStateOf(0L) }
    val originHolder = remember { LyricsScrollHolder() }
    val scrollScope = rememberCoroutineScope()
    var originReady by remember { mutableStateOf(false) }
    var lastFontSp by remember { mutableStateOf(originalFontSp) }
    // 1.52: viewport height as state, so the follow effect re-runs when the lyrics area is (re)measured,
    // e.g. after the mini player -> Now Playing shared-bounds transition or the lyrics loading late.
    var viewportPx by remember { mutableIntStateOf(0) }
    // True once the origin has been snapped to the centred target for the current lyrics.
    val density = LocalDensity.current
    val unsyncedBottomPadPx = with(density) { NowPlayingLayout.UNSYNCED_BOTTOM_PAD_DP.dp.roundToPx() }
    val lyricsKey = NowPlayingLayout.lyricsContentKey(groups)
    var originSynced by remember(lyricsKey) { mutableStateOf(false) }
    var lastFollowViewport by remember { mutableStateOf(0) }

    // Reset unsynced scroll only when the song / lyrics text changes, not on ticks.
    LaunchedEffect(lyricsKey) {
        if (unsynced) {
            userOffset.floatValue = 0f
            originAnim.snapTo(0f)
            originReady = true
        } else {
            // New song / new lyrics: manual scroll offset / pause are cleared; originSynced is reset by remember(lyricsKey).
            userOffset.floatValue = 0f
            followPausedUntil = 0L
        }
    }

    LaunchedEffect(centerIndex, groups, animateScroll, originalFontSp, viewportPx) {
        if (viewportPx <= 0 || originHolder.viewport != viewportPx) {
            // Wait until the lyrics area has been measured with this size.
            withFrameNanos { }
            if (viewportPx <= 0) return@LaunchedEffect
        }
        withFrameNanos { }
        if (unsynced) {
            if (lastFontSp != originalFontSp) {
                userOffset.floatValue = NowPlayingLayout.scaleUnsyncedScroll(
                    userOffset.floatValue,
                    originHolder.prevContentHeight,
                    originHolder.contentHeight,
                    originHolder.viewport,
                    originHolder.bottomPad,
                )
                lastFontSp = originalFontSp
            }
            originReady = true
            return@LaunchedEffect
        }
        val target = originHolder.target.toFloat()
        val fontChanged = lastFontSp != originalFontSp
        lastFontSp = originalFontSp
        val followPaused = !NowPlayingLayout.shouldAutoFollow(followPausedUntil, SystemClock.elapsedRealtime())
        if (!originSynced && !followPaused) {
            // 1.52: first positioning for this song (intro, before the first timestamp): snap, never glide from 0.
            originAnim.snapTo(target)
            originSynced = true
            lastFollowViewport = viewportPx
            originReady = true
            return@LaunchedEffect
        }
        if (viewportPx != lastFollowViewport && !followPaused && kotlin.math.abs(userOffset.floatValue) < 0.5f) {
            // 1.52: the lyrics area was resized (shared-bounds transition, rotation): keep the centred line centred.
            lastFollowViewport = viewportPx
            originAnim.snapTo(target)
            originReady = true
            return@LaunchedEffect
        }
        lastFollowViewport = viewportPx
        if (!animateScroll || fontChanged) {
            originAnim.snapTo(target)
            originReady = true
            return@LaunchedEffect
        }
        if (!NowPlayingLayout.shouldAutoFollow(followPausedUntil, SystemClock.elapsedRealtime())) {
            originReady = true
            return@LaunchedEffect
        }
        originReady = true
        val distance = (originAnim.value - target).toInt()
        if (NowPlayingLayout.shouldSnapScroll(distance, originHolder.viewport)) {
            originAnim.snapTo(target)
        } else {
            originAnim.animateTo(target, LyricScrollSpec)
        }
    }
    LaunchedEffect(followPausedUntil) {
        if (unsynced) return@LaunchedEffect
        if (followPausedUntil <= 0L) return@LaunchedEffect
        val wait = followPausedUntil - SystemClock.elapsedRealtime()
        if (wait > 0) delay(wait)
        if (!NowPlayingLayout.shouldAutoFollow(followPausedUntil, SystemClock.elapsedRealtime())) return@LaunchedEffect
        if (!animateScroll) return@LaunchedEffect
        val user = userOffset.floatValue
        if (user != 0f) {
            originAnim.snapTo(originAnim.value + user)
            userOffset.floatValue = 0f
        }
        val target = originHolder.target.toFloat()
        val distance = (originAnim.value - target).toInt()
        if (NowPlayingLayout.shouldSnapScroll(distance, originHolder.viewport)) {
            originAnim.snapTo(target)
        } else {
            originAnim.animateTo(target, LyricScrollSpec)
        }
    }

    val anyTimed = groups.any { it.timed }
    val scrollState = rememberScrollableState { delta ->
        if (unsyncedHolder.value) {
            val min = NowPlayingLayout.unsyncedMinScroll(
                originHolder.contentHeight, originHolder.viewport, originHolder.bottomPad,
            ).toFloat()
            val next = (userOffset.floatValue + delta).coerceIn(min, 0f)
            val consumed = next - userOffset.floatValue
            userOffset.floatValue = next
            consumed
        } else {
            if (originAnim.isRunning) {
                scrollScope.launch { originAnim.stop() }
            }
            followPausedUntil = SystemClock.elapsedRealtime() + NowPlayingLayout.USER_SCROLL_PAUSE_MS
            val next = NowPlayingLayout.clampUserLyricDrag(
                userOffset.floatValue + delta,
                originAnim.value,
                originHolder.viewport,
                originHolder.firstH,
                originHolder.lastH,
                originHolder.contentHeight,
            )
            val consumed = next - userOffset.floatValue
            userOffset.floatValue = next
            consumed
        }
    }
    val followPaused = !unsynced &&
        !NowPlayingLayout.shouldAutoFollow(followPausedUntil, SystemClock.elapsedRealtime())

    Box(modifier.fillMaxSize()) {
    Layout(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { if (it.height != viewportPx) viewportPx = it.height }
            .scrollable(scrollState, Orientation.Vertical),
        content = {
            groups.forEachIndexed { i, g ->
                key("${g.startMs}-$i") {
                    LyricBlock(
                        group = g,
                        active = anyTimed && i == activeIndex,
                        upcoming = anyTimed && (activeIndex < 0 || i > activeIndex),
                        static = unsynced,
                        originalFontSp = originalFontSp,
                        onClick = {
                            if (g.timed) {
                                followPausedUntil = 0L
                                userOffset.floatValue = 0f
                                onSeekAndPlay(g.startMs.toLong())
                            }
                        },
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val childConstraints = Constraints.fixedWidth(constraints.maxWidth)
        val placeables = measurables.map { it.measure(childConstraints) }
        val viewport = constraints.maxHeight
        val contentH = placeables.sumOf { it.height }
        val bottomPad = if (unsynced) unsyncedBottomPadPx else 0
        if (originHolder.contentHeight > 0 && originHolder.contentHeight != contentH) {
            originHolder.prevContentHeight = originHolder.contentHeight
        }
        originHolder.contentHeight = contentH
        originHolder.viewport = viewport
        originHolder.bottomPad = bottomPad
        originHolder.firstH = placeables.firstOrNull()?.height ?: 0
        originHolder.lastH = placeables.lastOrNull()?.height ?: 0
        if (unsynced) {
            originHolder.target = 0
            val ty = NowPlayingLayout.clampUnsyncedScroll(
                userOffset.floatValue, contentH, viewport, bottomPad,
            )
            layout(constraints.maxWidth, viewport) {
                var y = 0
                placeables.forEach { p ->
                    p.placeWithLayer(0, y) { translationY = ty }
                    y += p.height
                }
            }
        } else {
            val idx = when {
                placeables.isEmpty() -> 0
                centerIndex < 0 -> 0
                else -> centerIndex.coerceIn(0, placeables.lastIndex)
            }
            val before = placeables.take(idx).sumOf { it.height }
            val activeH = placeables.getOrElse(idx) { null }?.height ?: 0
            val target = NowPlayingLayout.originToCenterItem(viewport, before, activeH)
            originHolder.target = target
            layout(constraints.maxWidth, viewport) {
                // Animatable / user-offset are read here (placement / layer), not in
                // composition or measure, so frames stay on the GPU at 60/120 fps.
                val origin = if (!animateScroll || !originReady) target.toFloat() else originAnim.value
                val firstH = placeables.firstOrNull()?.height ?: 0
                val lastH = placeables.lastOrNull()?.height ?: 0
                val raw = NowPlayingLayout.clampSyncedScroll(
                    origin + userOffset.floatValue, viewport, firstH, lastH, contentH,
                )
                var y = 0
                placeables.forEach { p ->
                    p.placeWithLayer(0, y) {
                        translationY = raw
                    }
                    y += p.height
                }
            }
        }
    }
    if (followPaused) {
        Surface(
            onClick = {
                scrollScope.launch {
                    val user = userOffset.floatValue
                    if (user != 0f) {
                        originAnim.snapTo(originAnim.value + user)
                        userOffset.floatValue = 0f
                    }
                    followPausedUntil = 0L
                    val target = originHolder.target.toFloat()
                    val distance = (originAnim.value - target).toInt()
                    if (NowPlayingLayout.shouldSnapScroll(distance, originHolder.viewport)) {
                        originAnim.snapTo(target)
                    } else {
                        originAnim.animateTo(target, LyricScrollSpec)
                    }
                }
            },
            shape = RoundedCornerShape(20.dp),
            color = Color.Black.copy(alpha = 0.45f),
            contentColor = LyricWhite,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp).darkMetallicBorder(RoundedCornerShape(20.dp)),
        ) {
            Text(
                stringResource(R.string.lyrics_back_to_current),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
    }
}

private class UnsyncedScrollMode {
    var value: Boolean = false
}

private class LyricsScrollHolder {
    var target: Int = 0
    var viewport: Int = 0
    var contentHeight: Int = 0
    var prevContentHeight: Int = 0
    var bottomPad: Int = 0
    var firstH: Int = 0
    var lastH: Int = 0
}

@Composable
private fun NowPlayingBackdrop(cover: ImageBitmap?, preBlurred: Bitmap?, palette: ir.musictag.core.CoverPalette.Colors) {
    when {
        Build.VERSION.SDK_INT >= 31 && cover != null -> {
            Image(
                cover,
                null,
                modifier = Modifier.fillMaxSize().blur(70.dp),
                contentScale = ContentScale.Crop,
                colorFilter = ColorFilter.colorMatrix(CoverDimMatrix),
            )
        }
        preBlurred != null -> {
            Image(
                preBlurred.asImageBitmap(),
                null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        else -> Box(Modifier.fillMaxSize().background(Color(0xFF0A0A12)))
    }
    // Cover-tinted gradient (androidx.palette, contrast-checked in CoverPalette) over the blurred cover.
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Color(palette.top).copy(alpha = 0.62f),
                0.5f to Color(palette.top).copy(alpha = 0.78f),
                1f to Color(palette.bottom).copy(alpha = 0.94f),
            ),
        ),
    )
}

@Composable
private fun LyricBlock(group: LyricLineGroup, active: Boolean, upcoming: Boolean, static: Boolean, originalFontSp: Int, onClick: () -> Unit) {
    val targetScale = if (static) 1f else if (active) 1f else NowPlayingLayout.INACTIVE_SCALE
    val targetAlpha = when {
        static -> NowPlayingLayout.STATIC_ALPHA
        active -> NowPlayingLayout.ACTIVE_ALPHA
        upcoming -> NowPlayingLayout.UPCOMING_ALPHA
        else -> NowPlayingLayout.PASSED_ALPHA
    }
    val targetWeight = if (static) 500 else if (active) 700 else 400
    val scale by animateFloatAsState(targetScale, LyricAnim, label = "lyricScale")
    val alpha by animateFloatAsState(targetAlpha, LyricAnim, label = "lyricAlpha")
    val weight by animateIntAsState(targetWeight, WeightAnim, label = "lyricWeight")
    val enFamily = if (LyricsTranslate.isArabicScript(group.original)) Vazirmatn else FontFamily.SansSerif
    val tr = group.translation
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                transformOrigin = TransformOrigin.Center
            }
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                enabled = group.timed,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = Color.White.copy(alpha = 0.28f)),
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            group.original,
            color = LyricWhite,
            fontSize = originalFontSp.sp,
            fontWeight = FontWeight(weight),
            fontFamily = enFamily,
            textAlign = TextAlign.Center,
            style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Content),
            modifier = Modifier.fillMaxWidth(),
        )
        if (!tr.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                tr,
                color = LyricWhite,
                fontSize = NowPlayingLayout.translationSp(originalFontSp).sp,
                fontWeight = FontWeight(if (active || static) maxOf(weight, 500) else weight),
                fontFamily = Vazirmatn,
                textAlign = TextAlign.Center,
                style = androidx.compose.ui.text.TextStyle(textDirection = TextDirection.Content),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun NowPlayingPlayerCard(
    title: String,
    artist: String,
    cover: ImageBitmap?,
    blurred: Bitmap?,
    playing: Boolean,
    positionMs: Long? = null,
    durationMs: Long,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    palette: ir.musictag.core.CoverPalette.Colors = ir.musictag.core.CoverPalette.fallback,
    shuffle: Boolean = false,
    repeatMode: Int = androidx.media3.common.Player.REPEAT_MODE_OFF,
    onShuffle: () -> Unit = {},
    onRepeat: () -> Unit = {},
) {
    val accent = Color(palette.accent)
    val onAccent = Color(palette.onAccent)
    // Isolated from the lyrics tree: reading Playback.position here only
    // recomposes this card (the seek bar), not the line list.
    val resolvedPositionMs = positionMs ?: Playback.positionMs.value
    val shape = RoundedCornerShape(20.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .clip(shape),
    ) {
        if (Build.VERSION.SDK_INT >= 31 && cover != null) {
            Image(
                cover, null,
                modifier = Modifier.matchParentSize().blur(40.dp),
                contentScale = ContentScale.Crop,
                colorFilter = ColorFilter.colorMatrix(CoverDimMatrix),
            )
        } else if (blurred != null) {
            Image(blurred.asImageBitmap(), null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.matchParentSize().background(Color(palette.bottom).copy(alpha = 0.80f)))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).sharedPlayer("np-cover").clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A2A2E)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (cover != null) Image(cover, title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else Icon(Icons.Default.Star, null, tint = LyricWhite.copy(alpha = 0.7f))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = LyricWhite,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (artist.isNotBlank()) Text(
                        artist,
                        color = Color(0xFFB0B0B0),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                // Media controls keep the same left-to-right order in Persian and English.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShuffleButton(shuffle, onShuffle)
                    IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                        Icon(
                            PlayerIcons.SkipPrevious, stringResource(R.string.player_prev),
                            tint = Color.White, modifier = Modifier.size(36.dp),
                        )
                    }
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(accent)
                            .clickable(onClick = onToggle),
                        contentAlignment = Alignment.Center,
                    ) {
                        val icon: ImageVector = if (playing) PlayerIcons.Pause else Icons.Filled.PlayArrow
                        Icon(
                            icon,
                            stringResource(if (playing) R.string.player_pause else R.string.player_play),
                            tint = onAccent,
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                        Icon(
                            PlayerIcons.SkipNext, stringResource(R.string.player_next),
                            tint = Color.White, modifier = Modifier.size(36.dp),
                        )
                    }
                    RepeatButton(repeatMode, onRepeat)
                }
                Spacer(Modifier.height(4.dp))
                var dragging by remember { mutableStateOf(false) }
                var dragPos by remember { mutableStateOf(0f) }
                val shown = if (dragging) dragPos else resolvedPositionMs.toFloat()
                val range = 0f..(durationMs.toFloat().coerceAtLeast(1f))
                Slider(
                    value = shown.coerceIn(range.start, range.endInclusive),
                    onValueChange = { dragging = true; dragPos = it },
                    onValueChangeFinished = {
                        onSeek(dragPos.toLong())
                        dragging = false
                    },
                    valueRange = range,
                    modifier = Modifier.fillMaxWidth().height(20.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = accent,
                        activeTrackColor = accent,
                        inactiveTrackColor = LyricWhite.copy(alpha = 0.30f),
                    ),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatPlaybackTime(shown.toLong()), color = LyricWhite.copy(alpha = 0.7f), fontSize = 11.sp)
                    val remain = (durationMs - shown.toLong()).coerceAtLeast(0L)
                    Text("−${formatPlaybackTime(remain)}", color = LyricWhite.copy(alpha = 0.7f), fontSize = 11.sp)
                }
            }
        }
    }
}

/** androidx.palette swatches -> contrast-safe Now Playing colours (fallback when there is no cover). */
fun coverPaletteOf(bmp: Bitmap?): ir.musictag.core.CoverPalette.Colors {
    if (bmp == null) return ir.musictag.core.CoverPalette.fallback
    return runCatching {
        val p = androidx.palette.graphics.Palette.from(bmp).maximumColorCount(16).generate()
        ir.musictag.core.CoverPalette.derive(
            background = listOf(p.darkMutedSwatch?.rgb, p.darkVibrantSwatch?.rgb, p.dominantSwatch?.rgb, p.mutedSwatch?.rgb),
            accent = listOf(p.vibrantSwatch?.rgb, p.lightVibrantSwatch?.rgb, p.dominantSwatch?.rgb, p.lightMutedSwatch?.rgb),
        )
    }.getOrDefault(ir.musictag.core.CoverPalette.fallback)
}
