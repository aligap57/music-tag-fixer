package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import ir.musictag.core.Lyrics
import ir.musictag.core.LyricsConvert
import ir.musictag.core.Tagger
import ir.musictag.core.blockingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Process-wide bulk lyrics conversion (plain ↔ LRC). The foreground service runs [start]; the UI only
 * reads the state. Stop cancels [job]. One write-consent request is collected by the ViewModel first.
 */
object LyricsConvertManager {
    /** CLEAN_STAMPS: «پاک کردن زمان‌ها از متن آهنگ‌ها» — plain lyrics field without timestamps, synced kept in SYLT. */
    enum class Mode { TO_LRC, TO_PLAIN, CLEAN_STAMPS }

    data class Summary(
        val converted: Int,
        val alreadySynced: Int,
        val alreadyPlain: Int,
        val notFound: Int,
        val failed: Int,
        val total: Int,
        val stopped: Boolean,
        val mode: Mode,
    )

    data class NotFoundItem(
        val id: Long,
        val displayName: String,
        val title: String?,
        val artist: String?,
        val needTags: Boolean,
    )

    const val GAP_MS = 600L
    const val NETWORK_RETRIES = 3

    val running = mutableStateOf(false)
    val progress = mutableStateOf(0 to 0)
    val currentName = mutableStateOf<String?>(null)
    val lastSummary = mutableStateOf<Summary?>(null)
    val notFound = mutableStateListOf<NotFoundItem>()
    val mode = mutableStateOf(Mode.TO_LRC)
    /** Bumped after each successful write so an open song view reloads the lyrics. */
    val lyricsVersion = mutableStateOf(0)

    @Volatile var pending: List<Song> = emptyList()
    @Volatile var pendingMode: Mode = Mode.TO_LRC
    @Volatile var lrcInField: Boolean = false
    /** Settings → SYLT on/off, for CLEAN_STAMPS (off = an existing SYLT is removed). */
    @Volatile var writeSylt: Boolean = true

    var onProgress: ((done: Int, total: Int, name: String?) -> Unit)? = null
    var onFinished: ((Summary) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var job: Job? = null

    fun wantsStart() = pending.isNotEmpty() && !running.value

    fun start(context: Context): Boolean {
        if (running.value || pending.isEmpty()) return false
        val targets = pending.distinctBy { it.id }
        val convertMode = pendingMode
        val lrcField = lrcInField
        val sylt = writeSylt
        pending = emptyList()
        val app = context.applicationContext
        running.value = true
        lastSummary.value = null
        if (convertMode == Mode.TO_LRC) notFound.clear()
        mode.value = convertMode
        progress.value = 0 to targets.size
        currentName.value = null
        job = scope.launch { run(app, targets, convertMode, lrcField, sylt) }
        return true
    }

    fun stop() { job?.cancel() }

    private suspend fun run(ctx: Context, targets: List<Song>, convertMode: Mode, lrcField: Boolean, sylt: Boolean) {
        var converted = 0
        var alreadySynced = 0
        var alreadyPlain = 0
        var missing = 0
        var failed = 0
        var stopped = false
        try {
            for ((i, song) in targets.withIndex()) {
                coroutineContext.ensureActive()
                currentName.value = song.displayName
                progress.value = i to targets.size
                onProgress?.invoke(i, targets.size, song.displayName)
                when (val result = if (convertMode == Mode.CLEAN_STAMPS) clean(ctx, song, lrcField, sylt) else process(ctx, song, convertMode, lrcField)) {
                    Result.Converted -> converted++
                    Result.AlreadySynced -> alreadySynced++
                    Result.AlreadyPlain, Result.NoLyrics -> alreadyPlain++
                    Result.NotFound -> missing++
                    Result.NeedTags -> {
                        missing++
                        notFound.add(NotFoundItem(song.id, song.displayName, song.title, song.artist, needTags = true))
                    }
                    Result.Failed -> failed++
                }
                progress.value = (i + 1) to targets.size
                onProgress?.invoke(i + 1, targets.size, song.displayName)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            stopped = true
        } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics convert: $e")
            failed++
        } finally {
            val summary = Summary(converted, alreadySynced, alreadyPlain, missing, failed, targets.size, stopped, convertMode)
            lastSummary.value = summary
            currentName.value = null
            running.value = false
            job = null
            onFinished?.invoke(summary)
        }
    }

    private enum class Result { Converted, AlreadySynced, AlreadyPlain, NoLyrics, NotFound, NeedTags, Failed }

    private suspend fun process(ctx: Context, song: Song, convertMode: Mode, lrcField: Boolean): Result {
        val workCopy = try {
            withContext(Dispatchers.IO) { MusicRepository.copyHeadToCache(ctx, song, "lrc-read") }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics convert read ${song.displayName}: $e")
            return Result.Failed
        }
        val state: Tagger.LyricsState
        val fields: Tagger.TextFields
        try {
            state = Tagger.readLyricsState(workCopy)
            fields = Tagger.readTextFields(workCopy)
        } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics convert parse ${song.displayName}: $e")
            return Result.Failed
        } finally {
            workCopy.delete()
        }
        val isMp3 = song.extension == "mp3"
        return if (convertMode == Mode.TO_LRC) processToLrc(ctx, song, state, fields, isMp3, lrcField)
        else processToPlain(ctx, song, state)
    }

    /**
     * Reads only the start of the song to see whether it needs cleaning; only then the whole song is copied once,
     * cleaned and written back through the checked path. Both temporary copies are deleted right after the song:
     * nothing is kept (unlike "Repair all").
     */
    private suspend fun clean(ctx: Context, song: Song, lrcField: Boolean, sylt: Boolean): Result {
        val need = try {
            withContext(Dispatchers.IO) {
                val head = MusicRepository.copyHeadToCache(ctx, song, "clean-read")
                try { Tagger.cleanLyrics(head, keepSylt = sylt, lrcInFieldNonMp3 = lrcField, dryRun = true) } finally { head.delete() }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "clean read ${song.displayName}: $e")
            return Result.Failed
        }
        when (need) {
            Tagger.CleanResult.NO_LYRICS -> return Result.NoLyrics
            Tagger.CleanResult.ALREADY_CLEAN -> return Result.AlreadyPlain
            Tagger.CleanResult.CHANGED -> {}
        }
        return try {
            withContext(Dispatchers.IO) {
                MusicRepository.checkWritable(ctx, song)
                val backup = MusicRepository.copyToCache(ctx, song, "clean-backup")
                val work = MusicRepository.workFor(backup)
                try {
                    backup.copyTo(work, overwrite = true)
                    if (Tagger.cleanLyrics(work, keepSylt = sylt, lrcInFieldNonMp3 = lrcField) == Tagger.CleanResult.CHANGED)
                        withContext(NonCancellable) { MusicRepository.writeBack(ctx, song, work, backup) }
                } finally {
                    work.delete(); backup.delete()
                }
            }
            lyricsVersion.value++
            Result.Converted
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "clean write ${song.displayName}: $e")
            Result.Failed
        }
    }

    private suspend fun processToLrc(
        ctx: Context, song: Song, state: Tagger.LyricsState, fields: Tagger.TextFields,
        isMp3: Boolean, lrcField: Boolean,
    ): Result = when (LyricsConvert.planToLrc(state, isMp3)) {
        LyricsConvert.Plan.AlreadySynced -> Result.AlreadySynced
        LyricsConvert.Plan.PromoteLocal -> {
            val lrc = state.editorText
            if (lrc.isBlank() || !Lyrics.isLrc(lrc)) Result.Failed
            else if (write(ctx, song, lrc, lrcInField = lrcField || !isMp3)) Result.Converted else Result.Failed
        }
        LyricsConvert.Plan.Fetch, LyricsConvert.Plan.AlreadyPlain, LyricsConvert.Plan.NoLyrics -> {
            val info = LyricsConvert.searchInfo(fields, song.title, song.artist, song.displayName, song.durationMs)
            if (!LyricsConvert.hasSearchNames(info)) Result.NeedTags
            else {
                val fetch = fetchWithRetry(info, song.displayName)
                when (fetch) {
                    is Lyrics.SyncedFetch.Found -> {
                        delay(GAP_MS)
                        if (write(ctx, song, fetch.lrc, lrcInField = lrcField || !isMp3)) Result.Converted else Result.Failed
                    }
                    Lyrics.SyncedFetch.NotFound -> {
                        delay(GAP_MS)
                        notFound.add(NotFoundItem(song.id, song.displayName, info.title, info.artist, needTags = false))
                        Result.NotFound
                    }
                    Lyrics.SyncedFetch.NetworkError -> {
                        delay(GAP_MS)
                        Result.Failed
                    }
                }
            }
        }
    }

    private suspend fun processToPlain(ctx: Context, song: Song, state: Tagger.LyricsState): Result =
        when (LyricsConvert.planToPlain(state)) {
            LyricsConvert.Plan.AlreadyPlain -> Result.AlreadyPlain
            LyricsConvert.Plan.NoLyrics -> Result.NoLyrics
            LyricsConvert.Plan.AlreadySynced, LyricsConvert.Plan.PromoteLocal, LyricsConvert.Plan.Fetch -> {
                val plain = state.plain
                if (plain.isBlank()) Result.NoLyrics
                else if (write(ctx, song, plain, lrcInField = false)) Result.Converted else Result.Failed
            }
        }

    private suspend fun fetchWithRetry(info: ir.musictag.core.TrackInfo, fileName: String): Lyrics.SyncedFetch {
        var last: Lyrics.SyncedFetch = Lyrics.SyncedFetch.NotFound
        for (attempt in 0 until NETWORK_RETRIES) {
            coroutineContext.ensureActive()
            last = try {
                blockingCancellable { Lyrics.fetchSyncedLyrics(info, fileName) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Lyrics.SyncedFetch.NetworkError
            }
            when (last) {
                is Lyrics.SyncedFetch.Found, Lyrics.SyncedFetch.NotFound -> return last
                Lyrics.SyncedFetch.NetworkError -> if (attempt < NETWORK_RETRIES - 1) delay(500L * (attempt + 1))
            }
        }
        return last
    }

    private suspend fun write(ctx: Context, song: Song, text: String, lrcInField: Boolean): Boolean {
        return try {
            withContext(Dispatchers.IO) {
                val backup = MusicRepository.copyToCache(ctx, song, "lrc-backup")
                val work = MusicRepository.workFor(backup)
                try {
                    backup.copyTo(work, overwrite = true)
                    Tagger.writeLyricsOnly(work, text, lrcInField)
                    withContext(NonCancellable) { MusicRepository.writeBack(ctx, song, work, backup) }
                } finally {
                    work.delete(); backup.delete()
                }
            }
            lyricsVersion.value++
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics convert write ${song.displayName}: $e")
            false
        }
    }
}
