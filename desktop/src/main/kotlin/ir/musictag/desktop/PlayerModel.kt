package ir.musictag.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ir.musictag.core.CoverPalette
import ir.musictag.core.CoverSwatches
import ir.musictag.core.EqPresets
import ir.musictag.core.LyricLineGroup
import ir.musictag.core.NowPlayingLayout
import ir.musictag.core.PlaybackLyrics
import ir.musictag.core.SleepTimer
import ir.musictag.core.Tagger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.SwingUtilities

enum class RepeatMode { OFF, ALL, ONE }

/** Queue, transport, lyrics, cover colours, sleep timer and equalizer for the in-app player. */
class PlayerModel(private val app: AppModel) {
    val audio = AudioPlayer { Ffmpeg.path() }
    val queue = mutableStateListOf<SongItem>()
    var index by mutableIntStateOf(-1)
    val current: SongItem? get() = queue.getOrNull(index)

    var playing by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var shuffle by mutableStateOf(false)
    var repeat by mutableStateOf(RepeatMode.OFF)
    private var unshuffled: List<SongItem> = emptyList()

    /** Lyrics sync offset (ms, positive = lyrics earlier). Reset to 0 on every track change. */
    var offsetMs by mutableIntStateOf(0)
    var lyricsText by mutableStateOf("")
    var groups by mutableStateOf<List<LyricLineGroup>>(emptyList())
    var lyricsLoaded by mutableStateOf(false)
    var fontSp by mutableIntStateOf(app.settings.lyricsFontSp)

    var coverBytes by mutableStateOf<ByteArray?>(null)
    var colors by mutableStateOf(CoverPalette.fallback)

    var volume by mutableStateOf(app.settings.volume)

    var sleepMode by mutableStateOf<SleepTimer.Mode?>(null)
    private var sleepDeadline = 0L
    var sleepRemainingMs by mutableLongStateOf(0L)

    var eqEnabled by mutableStateOf(app.settings.eqEnabled)
    var eqGains by mutableStateOf(app.settings.eqGains)
    var eqBass by mutableIntStateOf(app.settings.eqBass)

    private var ticker: Job? = null

    init {
        audio.volume = volume
        applyEq()
        audio.listener = object : AudioPlayer.Listener {
            override fun onEnded() = SwingUtilities.invokeLater { onTrackEnded() }
            override fun onError(message: String) = SwingUtilities.invokeLater { playing = false; app.toast(message) }
        }
        ticker = app.scope.launch {
            while (isActive) {
                tick()
                delay(100)
            }
        }
    }

    private fun tick() {
        playing = audio.playing
        positionMs = audio.positionMs()
        val mode = sleepMode ?: return
        val rem = SleepTimer.remainingMs(mode, System.currentTimeMillis(), sleepDeadline, positionMs, durationMs)
        sleepRemainingMs = rem
        audio.fade = SleepTimer.volumeAt(rem, SleepTimer.fadeFor(mode, durationMs))
        if (SleepTimer.shouldStop(rem)) {
            audio.pause()
            audio.fade = 1f
            sleepMode = null
            app.toast(S.sleepDone)
        }
    }

    // ---------- queue / transport ----------
    fun playSongs(list: List<SongItem>, start: SongItem? = null) {
        if (list.isEmpty()) return
        queue.clear(); queue.addAll(list)
        unshuffled = list.toList()
        var i = start?.let { s -> list.indexOfFirst { it.id == s.id } }?.takeIf { it >= 0 } ?: 0
        if (shuffle) {
            val first = list[i]
            val rest = list.filter { it.id != first.id }.shuffled()
            queue.clear(); queue.add(first); queue.addAll(rest)
            i = 0
        }
        playAt(i)
    }

    fun playAt(i: Int, autoPlay: Boolean = true) {
        val item = queue.getOrNull(i) ?: return
        index = i
        offsetMs = 0
        val dur = item.durationMs.takeIf { it > 0 } ?: ((Ffmpeg.durationSec(item.file) ?: 0.0) * 1000).toLong()
        durationMs = dur
        positionMs = 0
        audio.load(item.file, dur, 0, autoPlay)
        playing = autoPlay
        if (sleepMode == SleepTimer.Mode.EndOfTrack) Unit
        loadExtras(item)
    }

    fun toggle() {
        if (current == null) {
            val list = app.visibleSongs()
            if (list.isNotEmpty()) playSongs(list, app.focused)
            return
        }
        audio.toggle(); playing = audio.playing
    }

    fun next(auto: Boolean = false) {
        if (queue.isEmpty()) return
        if (auto && repeat == RepeatMode.ONE) { playAt(index); return }
        val n = index + 1
        when {
            n < queue.size -> playAt(n)
            repeat == RepeatMode.ALL || !auto -> playAt(0, autoPlay = repeat == RepeatMode.ALL || !auto)
            else -> { audio.seek(0); audio.pause(); playing = false; positionMs = 0 }
        }
    }

    fun previous() {
        if (queue.isEmpty()) return
        if (audio.positionMs() > 3000 || index == 0) { seek(0); return }
        playAt(index - 1)
    }

    fun seek(ms: Long) { audio.seek(ms); positionMs = ms }

    private fun onTrackEnded() {
        playing = false
        if (sleepMode == SleepTimer.Mode.EndOfTrack) {
            sleepMode = null; audio.fade = 1f
            app.toast(S.sleepDone)
            return
        }
        next(auto = true)
    }

    fun toggleShuffle() {
        val cur = current
        shuffle = !shuffle
        if (queue.isEmpty()) return
        if (shuffle) {
            unshuffled = queue.toList()
            val rest = queue.filter { it.id != cur?.id }.shuffled()
            queue.clear(); cur?.let { queue.add(it) }; queue.addAll(rest)
            index = if (cur != null) 0 else -1
        } else {
            val known = unshuffled.map { it.id }.toSet()
            val extra = queue.filter { it.id !in known }
            queue.clear(); queue.addAll(unshuffled.filter { s -> app.song(s.id) != null }); queue.addAll(extra)
            index = queue.indexOfFirst { it.id == cur?.id }
        }
    }

    fun cycleRepeat() {
        repeat = when (repeat) { RepeatMode.OFF -> RepeatMode.ALL; RepeatMode.ALL -> RepeatMode.ONE; RepeatMode.ONE -> RepeatMode.OFF }
    }

    fun enqueue(items: List<SongItem>) {
        if (queue.isEmpty()) { playSongs(items); return }
        queue.addAll(items); unshuffled = unshuffled + items
        app.toast(S.addedToQueue.format(items.size))
    }

    fun playNext(items: List<SongItem>) {
        if (queue.isEmpty()) { playSongs(items); return }
        queue.addAll(index + 1, items); unshuffled = unshuffled + items
        app.toast(S.addedToQueue.format(items.size))
    }

    fun removeFromQueue(item: SongItem) {
        val i = queue.indexOfFirst { it.id == item.id }
        if (i < 0) return
        queue.removeAt(i)
        unshuffled = unshuffled.filter { it.id != item.id }
        if (i < index) index-- else if (i == index) {
            if (queue.isEmpty()) stop() else playAt(index.coerceAtMost(queue.lastIndex), autoPlay = playing)
        }
    }

    fun moveInQueue(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices || from == to) return
        val cur = current
        val x = queue.removeAt(from); queue.add(to, x)
        index = queue.indexOfFirst { it.id == cur?.id }
    }

    fun stop() {
        audio.stop()
        playing = false
        queue.clear(); index = -1
        positionMs = 0; durationMs = 0
        groups = emptyList(); lyricsText = ""; coverBytes = null; colors = CoverPalette.fallback
    }

    fun updateVolume(v: Float) { volume = v.coerceIn(0f, 1f); audio.volume = volume; app.settings.volume = volume }

    // ---------- lyrics offset / font ----------
    fun nudgeOffset(deltaMs: Int) { offsetMs = NowPlayingLayout.nudgeOffset(offsetMs, deltaMs) }
    fun resetOffset() { offsetMs = 0 }
    fun growFont() { fontSp = NowPlayingLayout.growFont(fontSp); app.settings.lyricsFontSp = fontSp }
    fun shrinkFont() { fontSp = NowPlayingLayout.shrinkFont(fontSp); app.settings.lyricsFontSp = fontSp }

    // ---------- sleep timer ----------
    fun startSleep(minutes: Int) {
        sleepMode = SleepTimer.Mode.Minutes(minutes)
        sleepDeadline = SleepTimer.deadline(System.currentTimeMillis(), minutes)
        app.toast(S.sleepSet.format(minutes))
    }

    fun sleepEndOfTrack() { sleepMode = SleepTimer.Mode.EndOfTrack; app.toast(S.sleepEndOfTrackSet) }
    fun cancelSleep() { sleepMode = null; audio.fade = 1f }

    // ---------- equalizer ----------
    fun setEq(enabled: Boolean = eqEnabled, gains: List<Float> = eqGains, bass: Int = eqBass) {
        eqEnabled = enabled; eqGains = gains; eqBass = bass
        app.settings.eqEnabled = enabled; app.settings.eqGains = gains; app.settings.eqBass = bass
        applyEq()
    }

    fun applyPreset(p: EqPresets.Preset) = setEq(true, p.gainsDb, p.bassBoost)

    private fun applyEq() {
        audio.equalizer.set(eqGains, eqBass)
        audio.equalizer.enabled = eqEnabled
    }

    // ---------- lyrics / cover of the current song ----------
    /** Update paths without reloading audio, so playback position, order, shuffle and repeat stay as they are. */
    fun onSongRenamed(old: java.io.File, item: SongItem) {
        val renamed = item.file
        fun same(s: SongItem) = s.id == item.id || s.file.absolutePath == old.absolutePath
        for (i in queue.indices) if (same(queue[i])) { queue[i].file = renamed; queue[i] = queue[i] }
        unshuffled = unshuffled.map { if (same(it)) { it.file = renamed }; it }
        audio.onRenamed(old, renamed, item.file == current?.file)
    }

    fun onSongChanged(item: SongItem) {
        if (current?.id == item.id) loadExtras(item)
    }

    private var extrasJob: Job? = null

    private fun loadExtras(item: SongItem) {
        extrasJob?.cancel()
        lyricsLoaded = false
        extrasJob = app.scope.launch {
            val (text, cover) = withContext(Dispatchers.IO) {
                val st = runCatching { Tagger.readLyricsState(item.file) }.getOrDefault(Tagger.LyricsState())
                val c = runCatching { org.jaudiotagger.audio.AudioFileIO.read(item.file).tag?.firstArtwork?.binaryData }.getOrNull()
                st.editorText.replace("\r\n", "\n") to c
            }
            lyricsText = text
            groups = runCatching { PlaybackLyrics.groupsFromText(text) }.getOrDefault(emptyList())
            lyricsLoaded = true
            coverBytes = cover
            colors = withContext(Dispatchers.Default) { cover?.let { paletteOf(it) } ?: CoverPalette.fallback }
        }
    }

    fun dispose() {
        ticker?.cancel()
        audio.close()
    }

    companion object {
        /** Cover colours: Skia decodes and downsamples to 48x48, [CoverSwatches] picks the swatches. */
        fun paletteOf(bytes: ByteArray): CoverPalette.Colors = runCatching {
            val img = org.jetbrains.skia.Image.makeFromEncoded(bytes)
            val bmp = org.jetbrains.skia.Bitmap()
            bmp.allocN32Pixels(48, 48)
            val canvas = org.jetbrains.skia.Canvas(bmp)
            canvas.drawImageRect(img, org.jetbrains.skia.Rect.makeWH(48f, 48f))
            val px = IntArray(48 * 48) { i -> bmp.getColor(i % 48, i / 48) }
            CoverSwatches.colors(px)
        }.getOrDefault(CoverPalette.fallback)
    }
}
