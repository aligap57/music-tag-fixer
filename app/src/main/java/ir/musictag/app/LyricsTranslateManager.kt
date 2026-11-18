package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import ir.musictag.core.Lyrics
import ir.musictag.core.LyricsTranslate
import ir.musictag.core.TranslationLayout
import ir.musictag.core.Tagger
import ir.musictag.core.Translator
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
 * Process-wide bulk line-by-line translation (or removal). The foreground service runs [start];
 * the UI only reads the state. One write-consent request is collected by the ViewModel first.
 * There is no per-song preview in bulk (the single-song action previews before saving).
 */
object LyricsTranslateManager {
    enum class Mode { TRANSLATE, REMOVE, RELAYOUT }

    data class Summary(
        val converted: Int,
        val already: Int,
        val skipped: Int,
        val failed: Int,
        val total: Int,
        val stopped: Boolean,
        val mode: Mode,
    )

    val running = mutableStateOf(false)
    val progress = mutableStateOf(0 to 0)
    val currentName = mutableStateOf<String?>(null)
    val lastSummary = mutableStateOf<Summary?>(null)
    val mode = mutableStateOf(Mode.TRANSLATE)
    val lyricsVersion = mutableStateOf(0)

    @Volatile var pending: List<Song> = emptyList()
    @Volatile var pendingMode: Mode = Mode.TRANSLATE
    @Volatile var pendingLayout: TranslationLayout = TranslationLayout.CONTINUATION
    @Volatile var lrcInField: Boolean = false
    @Volatile var writeSylt: Boolean = true

    var onProgress: ((done: Int, total: Int, name: String?) -> Unit)? = null
    var onFinished: ((Summary) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var job: Job? = null

    fun wantsStart() = pending.isNotEmpty() && !running.value

    fun start(context: Context): Boolean {
        if (running.value || pending.isEmpty()) return false
        val targets = pending.distinctBy { it.id }
        val jobMode = pendingMode
        val layout = pendingLayout
        val lrcField = lrcInField
        pending = emptyList()
        val app = context.applicationContext
        running.value = true
        lastSummary.value = null
        mode.value = jobMode
        progress.value = 0 to targets.size
        currentName.value = null
        job = scope.launch { run(app, targets, jobMode, layout, lrcField) }
        return true
    }

    fun stop() { job?.cancel() }

    private suspend fun run(ctx: Context, targets: List<Song>, jobMode: Mode, layout: TranslationLayout, lrcField: Boolean) {
        var converted = 0
        var already = 0
        var skipped = 0
        var failed = 0
        var stopped = false
        try {
            for ((i, song) in targets.withIndex()) {
                coroutineContext.ensureActive()
                currentName.value = song.displayName
                progress.value = i to targets.size
                onProgress?.invoke(i, targets.size, song.displayName)
                when (process(ctx, song, jobMode, layout, lrcField)) {
                    Result.Converted -> converted++
                    Result.Already -> already++
                    Result.Skipped -> skipped++
                    Result.Failed -> failed++
                }
                progress.value = (i + 1) to targets.size
                onProgress?.invoke(i + 1, targets.size, song.displayName)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            stopped = true
        } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics translate: $e")
            failed++
        } finally {
            val summary = Summary(converted, already, skipped, failed, targets.size, stopped, jobMode)
            lastSummary.value = summary
            currentName.value = null
            running.value = false
            job = null
            onFinished?.invoke(summary)
        }
    }

    private enum class Result { Converted, Already, Skipped, Failed }

    private suspend fun process(ctx: Context, song: Song, jobMode: Mode, layout: TranslationLayout, lrcField: Boolean): Result {
        val workCopy = try {
            withContext(Dispatchers.IO) { MusicRepository.copyHeadToCache(ctx, song, "tr-read") }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics translate read ${song.displayName}: $e")
            return Result.Failed
        }
        val state: Tagger.LyricsState
        try {
            state = Tagger.readLyricsState(workCopy)
        } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics translate parse ${song.displayName}: $e")
            return Result.Failed
        } finally {
            workCopy.delete()
        }
        val text = state.editorText.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return Result.Skipped
        return when (jobMode) {
            Mode.TRANSLATE -> processTranslate(ctx, song, text, layout, lrcField)
            Mode.REMOVE -> processRemove(ctx, song, text, lrcField)
            Mode.RELAYOUT -> processRelayout(ctx, song, text, layout, lrcField)
        }
    }

    private suspend fun processTranslate(ctx: Context, song: Song, text: String, layout: TranslationLayout, lrcField: Boolean): Result {
        if (LyricsTranslate.hasTranslation(text)) return Result.Already
        val lines = LyricsTranslate.linesToTranslate(text)
        if (lines.isEmpty()) return Result.Skipped
        val fetch = try {
            blockingCancellable { Translator.translate(lines) }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics translate net ${song.displayName}: $e")
            Translator.Result.NetworkError
        }
        delay(400)
        return when (fetch) {
            is Translator.Result.Ok -> {
                val out = LyricsTranslate.apply(text, fetch.map, layout)
                if (out == text) Result.Skipped
                else if (write(ctx, song, out, lrcInField = lrcField || (song.extension != "mp3" && Lyrics.isLrc(out)))) Result.Converted
                else Result.Failed
            }
            else -> Result.Failed
        }
    }

    private suspend fun processRemove(ctx: Context, song: Song, text: String, lrcField: Boolean): Result {
        if (!LyricsTranslate.hasTranslation(text)) return Result.Already
        val out = LyricsTranslate.remove(text)
        if (out == text) return Result.Already
        val isLrc = Lyrics.isLrc(out)
        return if (write(ctx, song, out, lrcInField = lrcField || (song.extension != "mp3" && isLrc))) Result.Converted
        else Result.Failed
    }

    private suspend fun processRelayout(ctx: Context, song: Song, text: String, layout: TranslationLayout, lrcField: Boolean): Result {
        if (!LyricsTranslate.hasTranslation(text)) return Result.Skipped
        val out = LyricsTranslate.relayout(text, layout)
        if (out == text) return Result.Already
        val isLrc = Lyrics.isLrc(out)
        return if (write(ctx, song, out, lrcInField = lrcField || (song.extension != "mp3" && isLrc))) Result.Converted
        else Result.Failed
    }

    private suspend fun write(ctx: Context, song: Song, text: String, lrcInField: Boolean): Boolean {
        return try {
            withContext(Dispatchers.IO) {
                val backup = MusicRepository.copyToCache(ctx, song, "tr-backup")
                val work = MusicRepository.workFor(backup)
                try {
                    backup.copyTo(work, overwrite = true)
                    Tagger.writeLyricsOnly(work, text, lrcInField, writeSylt = writeSylt)
                    withContext(NonCancellable) { MusicRepository.writeBack(ctx, song, work, backup) }
                } finally {
                    work.delete(); backup.delete()
                }
            }
            lyricsVersion.value++
            true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("MusicTagFixer", "lyrics translate write ${song.displayName}: $e")
            false
        }
    }
}
