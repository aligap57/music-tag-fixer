package ir.musictag.app

import android.content.ComponentName
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import ir.musictag.core.LyricLineGroup
import ir.musictag.core.PlaybackLyrics
import ir.musictag.core.Tagger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * App-wide Media3 controller. The actual ExoPlayer lives in [PlaybackService] so playback
 * continues in the background with a media notification and lock-screen controls.
 */
object Playback {
    const val EXTRA_OPEN_NOW_PLAYING = "open_now_playing"
    const val NOTIFICATION_ID = 100

    val current = mutableStateOf<Song?>(null)
    val playing = mutableStateOf(false)
    val positionMs = mutableStateOf(0L)
    val durationMs = mutableStateOf(0L)
    val shuffle = mutableStateOf(false)
    val repeatMode = mutableStateOf(Player.REPEAT_MODE_OFF)
    val nowPlayingOpen = mutableStateOf(false)
    val lyricsGroups = mutableStateOf<List<LyricLineGroup>>(emptyList())
    val cover = mutableStateOf<ImageBitmap?>(null)
    val title = mutableStateOf("")
    val artist = mutableStateOf("")
    val album = mutableStateOf("")
    val queue = mutableStateOf<List<Song>>(emptyList())
    val wantsNotifications = mutableStateOf(false)
    /** 1.48 sleep timer: null = off. */
    val sleepMode = mutableStateOf<ir.musictag.core.SleepTimer.Mode?>(null)
    val sleepRemainingMs = mutableStateOf(0L)
    private var sleepJob: Job? = null

    private var controller: MediaController? = null
    private var connecting = false
    private val pending = ArrayList<(MediaController) -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile private var usingSnapshot = false
    @Volatile private var pausedForWrite = false
    private var snapshotFile: File? = null
    /** Queue index whose item currently points at [snapshotFile] (restored to the real file when playback moves on). */
    private var snapshotIndex = -1
    private var ticker: Job? = null
    private var displayJob: Job? = null
    private var appContext: Context? = null

    fun ensure(context: Context, then: (MediaController) -> Unit = {}) {
        val app = context.applicationContext
        appContext = app
        val c = controller
        if (c != null && c.isConnected) {
            then(c)
            return
        }
        pending.add(then)
        if (connecting) return
        connecting = true
        val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            try {
                val ctrl = future.get()
                controller = ctrl
                connecting = false
                attachListener(ctrl)
                val ops = pending.toList()
                pending.clear()
                ops.forEach { it(ctrl) }
            } catch (_: Exception) {
                connecting = false
                pending.clear()
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private fun attachListener(c: MediaController) {
        c.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                syncFromPlayer(player)
            }
        })
        syncFromPlayer(c)
    }

    private fun syncFromPlayer(player: Player) {
        playing.value = player.isPlaying ||
            (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
        val song = currentOf(player)
        val dur = player.duration
        durationMs.value = if (dur > 0) dur else song?.durationMs ?: 0L
        positionMs.value = player.currentPosition.coerceAtLeast(0L)
        shuffle.value = player.shuffleModeEnabled
        repeatMode.value = player.repeatMode
        if (song != null && song.id != current.value?.id) {
            // 1.53: the song that was playing from a private snapshot during a write gets its real file back in the queue.
            val prev = current.value
            if (usingSnapshot && prev != null && snapshotIndex >= 0) {
                QueueSwap.restoreAt(player, snapshotIndex, prev.toMediaItem())
            }
            snapshotIndex = -1
            usingSnapshot = false
        snapshotIndex = -1
            pausedForWrite = false
            current.value = song
            title.value = song.title ?: song.displayName
            artist.value = song.artist?.takeIf { it != "<unknown>" }.orEmpty()
            album.value = song.album.orEmpty()
            snapshotFile?.delete()
            snapshotFile = null
            appContext?.let { loadDisplay(it, song) }
        } else if (song == null && player.mediaItemCount == 0) {
            current.value = null
        }
        if (player.isPlaying) startTicker() else stopTicker()
    }

    private fun currentOf(player: Player): Song? {
        val id = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return current.value
        return queue.value.firstOrNull { it.id == id }
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val c = controller
                if (c != null && c.isConnected) positionMs.value = c.currentPosition.coerceAtLeast(0L)
                delay(200)
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    fun play(context: Context, requested: List<Song>, index: Int) {
        if (requested.isEmpty()) return
        val songs = requested.map { FixRename.latest(it) }
        val i = index.coerceIn(0, songs.lastIndex)
        queue.value = songs
        usingSnapshot = false
        snapshotIndex = -1
        pausedForWrite = false
        if (Build.VERSION.SDK_INT >= 33) wantsNotifications.value = true
        ensure(context) { c ->
            c.shuffleModeEnabled = shuffle.value
            c.repeatMode = repeatMode.value
            c.setMediaItems(songs.map { it.toMediaItem() }, i, 0L)
            c.prepare()
            c.play()
            val song = songs[i]
            current.value = song
            title.value = song.title ?: song.displayName
            artist.value = song.artist?.takeIf { it != "<unknown>" }.orEmpty()
            album.value = song.album.orEmpty()
            loadDisplay(context, song)
        }
    }

    fun togglePlay(context: Context) {
        ensure(context) { c -> if (c.isPlaying) c.pause() else c.play() }
    }

    /** Same song that's already loaded: toggle play/pause. Otherwise start a new queue. */
    fun playPauseOrStart(context: Context, songs: List<Song>, index: Int) {
        val target = songs.getOrNull(index)
        if (target != null && current.value?.id == target.id && controller != null) togglePlay(context)
        else play(context, songs, index)
    }

    fun seek(position: Long) {
        controller?.seekTo(position.coerceAtLeast(0L))
        positionMs.value = position.coerceAtLeast(0L)
    }

    /** Seek to [position] and start playback if the player is paused. */
    fun seekAndPlay(context: Context, position: Long) {
        val pos = position.coerceAtLeast(0L)
        positionMs.value = pos
        ensure(context) { c ->
            c.seekTo(pos)
            if (!c.isPlaying) c.play()
        }
    }

    fun next() { controller?.seekToNextMediaItem() }

    fun previous() {
        val c = controller ?: return
        if (c.currentPosition > 3000 && c.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) c.seekTo(0)
        else c.seekToPreviousMediaItem()
    }

    fun toggleShuffle() {
        val c = controller
        if (c != null && c.isConnected) shuffle.value = PlaybackModes.toggleShuffle(c)
        else shuffle.value = !shuffle.value
    }

    fun cycleRepeat() {
        val c = controller
        if (c != null && c.isConnected) repeatMode.value = PlaybackModes.cycleRepeat(c)
        else repeatMode.value = PlaybackModes.nextRepeat(repeatMode.value)
    }

    /** Starts (or replaces) the sleep timer. The volume fades out at the end, then playback pauses and the volume is restored. */
    fun startSleepTimer(mode: ir.musictag.core.SleepTimer.Mode) {
        cancelSleepTimer()
        val T = ir.musictag.core.SleepTimer
        sleepMode.value = mode
        val deadline = if (mode is ir.musictag.core.SleepTimer.Mode.Minutes) T.deadline(android.os.SystemClock.elapsedRealtime(), mode.minutes) else 0L
        val trackId = current.value?.id
        sleepJob = scope.launch {
            var lastRemaining = Long.MAX_VALUE
            while (isActive) {
                val c = controller
                val pos = c?.currentPosition ?: positionMs.value
                val dur = c?.duration?.takeIf { it > 0 } ?: durationMs.value
                val rem = T.remainingMs(mode, android.os.SystemClock.elapsedRealtime(), deadline, pos, dur)
                val endOfTrack = mode == ir.musictag.core.SleepTimer.Mode.EndOfTrack
                // End of track: the song changed (auto-advance) or restarted (repeat one) before we caught the end.
                val passed = endOfTrack && (current.value?.id != trackId || (lastRemaining < 3_000 && rem > lastRemaining + 5_000))
                if (passed) { finishSleep(c, rewind = true); break }
                sleepRemainingMs.value = rem
                if (c != null && c.isPlaying) runCatching { c.volume = T.volumeAt(rem, T.fadeFor(mode, dur)) }
                if (T.shouldStop(rem) || (endOfTrack && rem <= 200)) { finishSleep(c, rewind = false); break }
                lastRemaining = rem
                delay(200)
            }
        }
    }

    private fun finishSleep(c: MediaController?, rewind: Boolean) {
        runCatching { c?.pause() }
        if (rewind) runCatching { c?.seekTo(0) }
        runCatching { c?.volume = 1f }
        sleepMode.value = null
        sleepRemainingMs.value = 0
        sleepJob = null
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel(); sleepJob = null
        if (sleepMode.value != null) runCatching { controller?.volume = 1f }
        sleepMode.value = null
        sleepRemainingMs.value = 0
    }

    fun stop() {
        cancelSleepTimer()
        controller?.let {
            it.stop()
            it.clearMediaItems()
        }
        stopTicker()
        playing.value = false
        current.value = null
        positionMs.value = 0
        durationMs.value = 0
        lyricsGroups.value = emptyList()
        cover.value = null
        title.value = ""
        artist.value = ""
        album.value = ""
        nowPlayingOpen.value = false
        usingSnapshot = false
        snapshotIndex = -1
        pausedForWrite = false
        snapshotFile?.delete()
        snapshotFile = null
    }

    /** 1.55: update the library data and media items of a song renamed by Fix, keeping playback state. */
    fun onRenamed(old: Song, updated: Song) {
        runOnMainBlocking {
            queue.value = queue.value.map { if (it.id == old.id) updated else it }
            if (current.value?.id == old.id) {
                current.value = updated
                title.value = updated.title ?: updated.displayName
                artist.value = updated.artist?.takeIf { it != "<unknown>" }.orEmpty()
                album.value = updated.album.orEmpty()
            }
            val c = controller
            if (c != null && c.isConnected) {
                val isCurrent = c.currentMediaItem?.mediaId == old.id.toString()
                QueueSwap.renamed(c, old.id, updated.toMediaItem(), keepCurrentSnapshot = isCurrent && usingSnapshot)
            }
        }
    }

    fun openNowPlaying() { nowPlayingOpen.value = true }
    fun closeNowPlaying() { nowPlayingOpen.value = false }

    /**
     * Before overwriting the song that's currently playing, switch ExoPlayer to a private
     * snapshot of the file so the URI/path can be truncated safely.
     */
    fun prepareWrite(context: Context, song: Song) {
        if (current.value?.id != song.id) return
        if (usingSnapshot) return
        val app = context.applicationContext
        try {
            val state = runOnMainBlocking {
                val c = controller ?: return@runOnMainBlocking null
                Triple(c.currentPosition, c.isPlaying, c.currentMediaItem?.mediaMetadata)
            } ?: return
            val snap = File(app.cacheDir, "play-snap.${song.extension}")
            app.contentResolver.openInputStream(song.uri)?.use { inn ->
                snap.outputStream().use { inn.copyTo(it) }
            } ?: run {
                pauseForWrite()
                return
            }
            snapshotFile = snap
            runOnMainBlocking {
                val c = controller ?: return@runOnMainBlocking
                val item = MediaItem.Builder()
                    .setUri(Uri.fromFile(snap))
                    .setMediaId(song.id.toString())
                    .setMediaMetadata(state.third ?: song.toMetadata())
                    .build()
                // 1.53: replace only the current queue entry (playlist, index, shuffle/repeat stay).
                snapshotIndex = QueueSwap.replaceCurrent(c, item, state.first)
                if (state.second) c.play()
                usingSnapshot = true
            }
        } catch (_: Exception) {
            pauseForWrite()
        }
    }

    private fun pauseForWrite() {
        pausedForWrite = true
        runOnMainBlocking { controller?.pause() }
    }

    /** After tags are written back, refresh title/artist/cover/lyrics without restarting the track. */
    fun afterWrite(context: Context, requested: Song) {
        val song = FixRename.latest(requested)
        if (current.value?.id != song.id) return
        val app = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val display = runCatching { loadDisplaySync(app, song) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (current.value?.id != song.id) return@withContext
                if (display != null) applyDisplay(display)
                if (pausedForWrite && !usingSnapshot) {
                    val c = controller
                    if (c != null) {
                        val pos = c.currentPosition
                        // 1.53: was setMediaItem(), which threw away the playlist after any tag / lyrics write.
                        QueueSwap.replaceCurrent(c, song.toMediaItem(), pos)
                        c.play()
                    }
                    pausedForWrite = false
                }
            }
        }
    }

    private fun loadDisplay(context: Context, song: Song) {
        val app = context.applicationContext
        displayJob?.cancel()
        displayJob = scope.launch(Dispatchers.IO) {
            val display = runCatching { loadDisplaySync(app, song) }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main) {
                if (current.value?.id == song.id) applyDisplay(display)
            }
        }
    }

    private data class Display(
        val title: String,
        val artist: String,
        val album: String,
        val cover: ImageBitmap?,
        val artBytes: ByteArray?,
        val groups: List<LyricLineGroup>,
    )

    private fun loadDisplaySync(context: Context, song: Song): Display {
        val copy = MusicRepository.copyHeadToCache(context, song, "play-meta")
        try {
            val info = Tagger.readCurrent(copy)
            val state = Tagger.readLyricsState(copy)
            val text = if (state.hasSynced) state.editorText else state.plain
            val groups = PlaybackLyrics.groupsFromText(text)
            val bytes = info.coverData
            return Display(
                title = info.title ?: song.title ?: song.displayName,
                artist = info.artist ?: song.artist?.takeIf { it != "<unknown>" }.orEmpty(),
                album = info.album ?: song.album.orEmpty(),
                cover = decodeCover(bytes),
                artBytes = bytes?.let { AndroidCoverNormalizer.small(it) },
                groups = groups,
            )
        } finally {
            copy.delete()
        }
    }

    private fun applyDisplay(d: Display) {
        title.value = d.title
        artist.value = d.artist
        album.value = d.album
        cover.value = d.cover
        lyricsGroups.value = d.groups
        val c = controller ?: return
        val idx = c.currentMediaItemIndex
        if (idx < 0 || idx >= c.mediaItemCount) return
        val cur = c.getMediaItemAt(idx)
        val meta = MediaMetadata.Builder()
            .setTitle(d.title)
            .setArtist(d.artist)
            .setAlbumTitle(d.album)
            .apply {
                if (d.artBytes != null) setArtworkData(d.artBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }
            .build()
        try {
            c.replaceMediaItem(idx, cur.buildUpon().setMediaMetadata(meta).build())
        } catch (_: Exception) { }
    }

    private fun decodeCover(data: ByteArray?): ImageBitmap? {
        if (data == null || data.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        var sample = 1
        val max = 800
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > max) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(
            data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample },
        )
        return bmp?.asImageBitmap()
    }

    /** Hop to the main thread without deadlocking if we are already on it. */
    private fun <T> runOnMainBlocking(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val box = arrayOfNulls<Any>(2)
        val latch = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                box[0] = block()
            } catch (e: Throwable) {
                box[1] = e
            }
            latch.countDown()
        }
        latch.await(15, TimeUnit.SECONDS)
        (box[1] as? Throwable)?.let { throw it }
        @Suppress("UNCHECKED_CAST")
        return box[0] as T
    }
}

fun Song.toMetadata(): MediaMetadata = MediaMetadata.Builder()
    .setTitle(title ?: displayName)
    .setArtist(artist)
    .setAlbumTitle(album)
    .build()

fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
    .setUri(uri)
    .setMediaId(id.toString())
    .setMediaMetadata(toMetadata())
    .build()

fun formatPlaybackTime(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val total = (ms / 1000L).toInt()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) java.lang.String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    else java.lang.String.format(Locale.ROOT, "%d:%02d", m, s)
}
