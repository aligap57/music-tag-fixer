package ir.musictag.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ir.musictag.core.CancelToken
import ir.musictag.core.FixMarker
import ir.musictag.core.FullScan
import ir.musictag.core.LongFilePolicy
import ir.musictag.core.OperationCancelledException
import ir.musictag.core.Recognizer
import ir.musictag.core.ServiceKeys
import ir.musictag.core.ShazamRateLimiter
import ir.musictag.core.SongHints
import ir.musictag.core.Tagger
import ir.musictag.core.TextSearch
import ir.musictag.core.TrackInfo
import ir.musictag.core.Verifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import java.io.File
import javax.swing.SwingUtilities
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicReference

enum class SongStatus {
    Idle, Queued, Identifying, Enriching, Confirming, Writing, Done, NotFound, Review, CheckIt, Error, Stopped
}

class SongItem(
    val file: File,
    current: TrackInfo,
    val durationSec: Double?,
) {
    var current by mutableStateOf(current)
    var proposed by mutableStateOf<TrackInfo?>(null)
    var candidates by mutableStateOf<List<TrackInfo>>(emptyList())
    var status by mutableStateOf(SongStatus.Idle)
    var message by mutableStateOf("")
    var reviewReason by mutableStateOf<String?>(null)

    val displayName: String get() = file.name
}

class AppModel {
    val settings = SettingsStore().also { it.installRateLimiter() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)

    var songs = mutableStateListOf<SongItem>()
    var rootFolder by mutableStateOf<File?>(null)
    var selected by mutableStateOf<SongItem?>(null)
    var running by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)
    var globalMessage by mutableStateOf<String?>(null)
    var progress by mutableStateOf(0 to 0)

    var writeLyrics by mutableStateOf(settings.writeLyrics)
    var lrcInField by mutableStateOf(settings.lrcInLyricsField)
    var fullScanLong by mutableStateOf(settings.fullScanLong)
    var manualEnabled by mutableStateOf(settings.shazamManual != null)
    var manualBurst by mutableStateOf(settings.manualValues().burst)
    var manualWindowSec by mutableStateOf((settings.manualValues().windowMs / 1000).toInt())
    var manualGapSec by mutableStateOf(settings.manualValues().minGapMs / 1000.0)
    var keys by mutableStateOf(settings.keys())

    private val job = AtomicReference<Job?>(null)
    private val token = AtomicReference<CancelToken?>(null)

    fun saveSettings() {
        settings.writeLyrics = writeLyrics
        settings.lrcInLyricsField = lrcInField
        settings.fullScanLong = fullScanLong
        val manual = if (manualEnabled) ShazamRateLimiter.Manual(
            manualBurst, manualWindowSec * 1000L, (manualGapSec * 1000).toLong()
        ).clamped() else null
        if (manual != null) settings.saveManualValues(manual)
        settings.shazamManual = manual
        settings.saveKeys(keys)
        settings.installRateLimiter()
    }

    fun addPaths(files: List<File>) {
        val found = linkedSetOf<File>()
        for (f in files) collect(f, found)
        val existing = songs.map { it.file.canonicalFile }.toHashSet()
        val added = found.filter { it.canonicalFile !in existing }.mapNotNull { toItem(it) }
        if (added.isEmpty() && songs.isEmpty()) globalMessage = S.noSongs
        songs.addAll(added.sortedBy { it.file.path.lowercase() })
        if (rootFolder == null) {
            rootFolder = files.firstOrNull { it.isDirectory } ?: files.firstOrNull()?.parentFile
        }
        if (selected == null) selected = songs.firstOrNull()
    }

    fun pickFolder(dir: File) {
        songs.clear()
        selected = null
        rootFolder = dir
        addPaths(listOf(dir))
    }

    private fun collect(f: File, out: MutableSet<File>) {
        if (f.isHidden || f.name.startsWith("._") || f.name.startsWith(".")) return
        if (f.isDirectory) {
            f.listFiles()?.forEach { collect(it, out) }
        } else if (f.extension.lowercase() in Tagger.supportedExtensions) {
            out.add(f)
        }
    }

    private fun toItem(file: File): SongItem? = try {
        val current = Tagger.readCurrent(file)
        val dur = runCatching {
            AudioFileIO.read(file).audioHeader?.trackLength?.toDouble()?.takeIf { it > 0 }
        }.getOrNull()
        SongItem(file, current, dur)
    } catch (e: Throwable) {
        SongItem(file, TrackInfo(), null).also {
            it.status = SongStatus.Error
            it.message = errorText(e)
        }
    }

    fun start() {
        if (running || songs.isEmpty()) return
        val ffmpegProblem = Ffmpeg.selfCheck()
        if (ffmpegProblem != null) {
            globalMessage = ffmpegProblem
            return
        }
        saveSettings()
        val t = CancelToken()
        token.set(t)
        running = true
        globalMessage = null
        val pending = songs.filter { it.status != SongStatus.Done }
        pending.forEach {
            if (it.status != SongStatus.Error) {
                it.status = SongStatus.Queued
                it.message = S.queued
            }
        }
        progress = 0 to pending.size
        job.set(scope.launch(Dispatchers.IO) {
            try {
                CancelToken.runWith(t) {
                    var i = 0
                    for (item in pending) {
                        t.check()
                        i++
                        progressOnMain(i, pending.size)
                        process(item, t)
                    }
                }
            } catch (_: OperationCancelledException) {
                pending.filter { it.status == SongStatus.Queued || it.status == SongStatus.Identifying ||
                    it.status == SongStatus.Enriching || it.status == SongStatus.Confirming ||
                    it.status == SongStatus.Writing }.forEach {
                    it.status = SongStatus.Stopped
                    it.message = S.stopped
                }
            } catch (_: CancellationException) {
            } catch (e: Throwable) {
                // Never leave songs silently "Queued": show what went wrong.
                e.printStackTrace()
                val text = errorText(e)
                withContext(Dispatchers.Swing) {
                    pending.filter { it.status == SongStatus.Queued || it.status == SongStatus.Identifying ||
                        it.status == SongStatus.Enriching || it.status == SongStatus.Confirming ||
                        it.status == SongStatus.Writing }.forEach {
                        it.status = SongStatus.Error
                        it.message = text
                    }
                    globalMessage = S.runFailed.format(text)
                }
            } finally {
                withContext(Dispatchers.Swing) { running = false }
                token.set(null)
                job.set(null)
            }
        })
    }

    fun stop() {
        token.get()?.cancel()
        job.get()?.cancel()
    }

    fun applyOne(item: SongItem, info: TrackInfo? = item.proposed) {
        if (info == null || !info.identified()) return
        scope.launch(Dispatchers.IO) {
            try {
                writeTags(item, info)
                withContext(Dispatchers.Swing) {
                    item.status = SongStatus.Done
                    item.message = S.done
                    item.current = Tagger.readCurrent(item.file)
                    item.reviewReason = null
                }
            } catch (e: Throwable) {
                e.printStackTrace()
                val text = errorText(e)
                withContext(Dispatchers.Swing) {
                    item.status = SongStatus.Error
                    item.message = text
                }
            }
        }
    }

    private fun progressOnMain(done: Int, total: Int) {
        onUi { progress = done to total }
    }

    /** Runs [block] on the Swing/Compose UI thread and waits for it. */
    private fun onUi(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block()
        else SwingUtilities.invokeAndWait(block)
    }

    // 1.0.0 named both helpers `ui`; inside the extension, `ui { block() }` resolved to the extension itself
    // (the SongItem receiver is closer), so the first status update recursed into a StackOverflowError.
    // That is an Error, not an Exception, so it escaped every catch and the song stayed "Queued".
    private fun SongItem.ui(block: SongItem.() -> Unit) {
        val item = this
        onUi { item.block() }
    }

    private fun process(item: SongItem, t: CancelToken) {
        val ffmpeg = Ffmpeg.path() ?: run {
            item.ui {
                status = SongStatus.Error
                message = S.ffmpegMissing
            }
            return
        }
        try {
            item.ui {
                status = SongStatus.Identifying
                message = S.identifying
            }
            val durationSec = item.durationSec
            val durationMs = durationSec?.times(1000)?.toLong() ?: 0L
            val anyway = false
            val full = fullScanLong && durationMs >= 12 * 60 * 1000L
            if (LongFilePolicy.needsCheckIt(durationMs, fullScan = full, anyway = anyway)) {
                item.ui {
                    status = SongStatus.CheckIt
                    message = S.checkIt
                }
                return
            }
            val longFile = LongFilePolicy.useLongFileSampling(durationMs, fullScan = full, anyway = anyway)
            val audio = FfmpegAudioSource(item.file, ffmpeg, durationSec)
            val hints = SongHints(
                item.displayName,
                item.current.title,
                item.current.artist,
                durationSec?.toInt()?.takeIf { it > 0 },
            )
            val onWait: (Long) -> Unit = { ms ->
                val text = waitText(ms)
                kotlinx.coroutines.runBlocking(Dispatchers.Swing) { item.message = text }
            }
            ShazamRateLimiter.awaitGap(onWait)
            t.check()
            val report = ir.musictag.core.RecognitionReport()
            val log: (String) -> Unit = { System.out.println("${item.displayName}: $it") }
            val first = Recognizer.identifyWithFallbacks(
                audio, hints, keys, report, onWait, longFile, log,
            )
            if (first == null) {
                item.ui {
                    status = if (report.probablyMix) SongStatus.CheckIt else SongStatus.NotFound
                    message = if (report.probablyMix) S.probablyMix else S.notFound
                }
                ShazamRateLimiter.release()
                return
            }
            val options = Tagger.Options(writeLyrics, lrcInField)
            val triedStarts = ArrayList<Double>()
            val outcome = Verifier.verify(
                first, hints, hints.durationSec,
                enrich = { info ->
                    hints.durationSec?.let { info.durationSec = it }
                    item.ui {
                        status = SongStatus.Enriching
                        message = S.enriching
                    }
                    Recognizer.enrichAndFetchCover(info, DesktopCoverNormalizer, wantLyrics = writeLyrics, fileName = item.displayName)
                    t.check()
                },
                confirm = { doubtful ->
                    item.ui {
                        status = SongStatus.Confirming
                        message = S.confirming
                    }
                    Recognizer.confirmShazam(audio, hints, doubtful.sampleStartSec, report, onWait, log, triedStarts)
                },
                textSearch = { h -> TextSearch.find(h) },
                log = log, longFile = longFile,
            )
            t.check()
            item.ui {
                proposed = outcome.info
                candidates = outcome.candidates
            }
            if (outcome.needsReview) {
                item.ui {
                    status = SongStatus.Review
                    reviewReason = ir.musictag.core.ReviewReason.describe(outcome.reason)
                    message = S.review
                }
                ShazamRateLimiter.release()
                return
            }
            item.ui {
                status = SongStatus.Writing
                message = S.writing
            }
            writeTags(item, outcome.info, options)
            val now = Tagger.readCurrent(item.file)
            item.ui {
                current = now
                status = SongStatus.Done
                message = S.done
            }
            ShazamRateLimiter.release()
        } catch (e: OperationCancelledException) {
            item.ui {
                status = SongStatus.Stopped
                message = S.stopped
            }
            throw e
        } catch (e: CancellationException) {
            item.ui {
                status = SongStatus.Stopped
                message = S.stopped
            }
            throw e
        } catch (e: Throwable) {
            e.printStackTrace()
            val text = errorText(e)
            item.ui {
                status = SongStatus.Error
                message = text
            }
            ShazamRateLimiter.release()
            if (e is VirtualMachineError) throw e
        }
    }

    private fun writeTags(item: SongItem, info: TrackInfo, options: Tagger.Options = Tagger.Options(writeLyrics, lrcInField)) {
        val tmp = File(item.file.parentFile, ".mtf-${item.file.name}")
        try {
            item.file.copyTo(tmp, overwrite = true)
            Tagger.write(
                tmp, info,
                options.copy(marker = FixMarker.now(APP_VERSION, FixMarker.TYPE_TAG, info.source)),
            )
            if (!tmp.renameTo(item.file)) {
                tmp.copyTo(item.file, overwrite = true)
                tmp.delete()
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    private fun waitText(ms: Long): String {
        if (ms <= 0) return S.identifying
        val t = FullScan.formatTime(ms / 1000.0, false)
        return when (ShazamRateLimiter.currentWaitKind()) {
            ShazamRateLimiter.WaitKind.RATE_LIMITED -> S.waitingLimit.format(t)
            ShazamRateLimiter.WaitKind.TRANSIENT -> S.waitingTransient.format(t)
            ShazamRateLimiter.WaitKind.PACING ->
                if (ShazamRateLimiter.manual != null) S.waitingManual.format(t) else S.waitingAuto.format(t)
        }
    }

    fun dispose() {
        stop()
        scope.coroutineContext[Job]?.cancel()
    }

    companion object {
        const val APP_VERSION = "1.0.1"
    }
}

/** A short English message for the UI; never blank. */
fun errorText(e: Throwable): String {
    val root = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.last()
    return when {
        e is ir.musictag.core.FormatMismatchException ->
            "The file is really ${e.detected.label} but its extension is .${e.ext}; left untouched. Fix the extension."
        root is java.net.UnknownHostException || root is java.net.ConnectException ||
            root is java.net.SocketTimeoutException -> "Network error: ${root.message ?: root.javaClass.simpleName}. Check the internet connection."
        root is javax.net.ssl.SSLException -> "Secure connection failed: ${root.message ?: root.javaClass.simpleName}"
        root is java.nio.file.AccessDeniedException || (root is java.io.FileNotFoundException && root.message?.contains("denied", true) == true) ->
            "No permission to read or write this file. Allow Music Tag Fixer in System Settings > Privacy & Security > Files and Folders (or Full Disk Access)."
        e is StackOverflowError || e is OutOfMemoryError -> "Internal error (${e.javaClass.simpleName})"
        else -> {
            val m = e.message?.takeIf { it.isNotBlank() }
            if (m != null && m.any { it in '\u0600'..'\u06FF' }) "${e.javaClass.simpleName}: operation failed"
            else listOfNotNull(e.javaClass.simpleName, m).joinToString(": ")
        }
    }
}
