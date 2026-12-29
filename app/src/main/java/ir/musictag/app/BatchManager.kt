package ir.musictag.app

import android.content.Context
import android.os.Build
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import ir.musictag.core.CancelToken
import ir.musictag.core.Recognizer
import ir.musictag.core.Tagger
import ir.musictag.core.blockingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.UnknownHostException
import kotlin.coroutines.coroutineContext

/**
 * Process-wide batch state. The foreground service runs [runBatch]; the UI only reads the state,
 * so it shows the right progress when reopened. Stop (button or notification) cancels [job].
 */
object BatchManager {
    data class Summary(val fixed: Int, val notFound: Int, val failed: Int, val total: Int, val stopped: Boolean, val needsReview: Int = 0,
                       val probablyMix: Int = 0, val checkIt: Int = 0)

    val status = mutableStateMapOf<Long, SongStatus>()
    val running = mutableStateOf(false)
    val progress = mutableStateOf(0 to 0)
    val currentName = mutableStateOf<String?>(null)
    val lastSummary = mutableStateOf<Summary?>(null)

    @Volatile var pending: List<Song> = emptyList()
    /** Songs to full-scan (tracklist) instead of tagging as one song. */
    @Volatile var fullScanIds: Set<Long> = emptySet()
    /** Songs the user explicitly asked to process even if they are longer than 15 minutes ("Fix anyway"). */
    @Volatile var anywayIds: Set<Long> = emptySet()
    /** In-memory keys from the UI, so a token pasted just before Fix is used even if prefs lag. */
    @Volatile var keysOverride: ir.musictag.core.ServiceKeys? = null
    /** Shown in the bottom bar and the notification: full-scan step or "Shazam is busy, waiting…". */
    val detail = mutableStateOf<String?>(null)
    const val FULL_SCAN_MIN_MS = 12 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var job: Job? = null
    var onProgress: ((done: Int, total: Int, name: String?) -> Unit)? = null

    /**
     * Songs added while a batch runs ("Add to queue"): processed in order after the batch's own songs by the same
     * service run. Process-wide, so it survives rotation and the app being closed while the service runs.
     */
    val queue = mutableStateListOf<Song>()

    /** Paused: the remaining songs and the queue are kept; the service stays (notification "Paused"), no wake lock. */
    val paused = mutableStateOf(false)
    /** Called on pause / resume (service: wake lock + notification). */
    var onStateChanged: (() -> Unit)? = null
    @Volatile private var currentSong: Job? = null

    /**
     * Pause: the current song is interrupted unless it is already writing (the write-back to the original runs
     * NonCancellable, so it completes; a file is never half-written). An interrupted song is done again on resume.
     */
    fun pause() {
        if (!running.value || paused.value) return
        synchronized(lock) {
            paused.value = true
            // A song that is writing finishes and keeps its result (cancelling it would discard the result of the
            // completed write and redo the song); the batch pauses right after it.
            if (!writing) currentSong?.cancel()
        }
        onStateChanged?.invoke()
    }

    /** True while the current song writes back to the original file. */
    @Volatile private var writing = false

    /** Atomically: not paused/stopped yet -> from now on Pause waits for this write. */
    private fun beginWrite(ctx: kotlin.coroutines.CoroutineContext) = synchronized(lock) {
        ctx.ensureActive()
        writing = true
    }

    fun resume() {
        if (!paused.value) return
        paused.value = false
        onStateChanged?.invoke()
    }
    private val queueFullScan = HashSet<Long>()
    private val queueAnyway = HashSet<Long>()
    private val lock = Any()
    /** Every song of the current run (done, in progress or still to do), for de-duplication. */
    private val runIds = HashSet<Long>()
    @Volatile private var runFullScan: MutableSet<Long> = HashSet()
    @Volatile private var runAnyway: MutableSet<Long> = HashSet()

    /**
     * Appends [songs] to the running batch. Songs already in this run (done / in progress / waiting) or already
     * queued are skipped. Returns the number added, or -1 if no batch is running (the caller starts a new one).
     */
    fun enqueue(songs: List<Song>, fullScan: Boolean = false, anyway: Boolean = false): Int = synchronized(lock) {
        if (!running.value || job == null) return -1
        var added = 0
        for (s in songs) {
            if (s.id in runIds || queue.any { it.id == s.id }) continue
            queue.add(s); added++
            if (fullScan) queueFullScan.add(s.id)
            if (anyway) queueAnyway.add(s.id)
            status[s.id] = SongStatus.Queued
        }
        added
    }

    /** This run's songs in order (done, current at [runIndex], then waiting); for the Queue tab. */
    val runSongs = mutableStateListOf<Song>()
    val runIndex = mutableStateOf(0)

    /** Songs still waiting: the rest of this run, then the queue (Queue tab, in processing order). */
    fun waiting(): List<Song> = synchronized(lock) { runSongs.drop(runIndex.value + 1) + queue }

    /** Removes a waiting song (from the rest of the run or from the queue); the current song is not affected. */
    fun removeFromQueue(id: Long) = synchronized(lock) {
        var removed = queue.removeAll { it.id == id }
        val idx = runSongs.indexOfFirst { it.id == id }
        if (idx > runIndex.value) { runSongs.removeAt(idx); runIds.remove(id); removed = true }
        if (removed) { queueFullScan.remove(id); queueAnyway.remove(id); if (status[id] is SongStatus.Queued) status.remove(id) }
    }

    /** Clears the queue (Stop also does this). */
    fun clearQueue() = synchronized(lock) {
        queue.forEach { if (status[it.id] is SongStatus.Queued) status.remove(it.id) }
        queue.clear(); queueFullScan.clear(); queueAnyway.clear()
    }

    /** Queue tab "Clear all": every waiting song (rest of the run + queue); the current song finishes. */
    fun clearWaiting() = synchronized(lock) {
        clearQueue()
        while (runSongs.size > runIndex.value + 1) {
            val s = runSongs.removeAt(runSongs.size - 1); runIds.remove(s.id)
            if (status[s.id] is SongStatus.Queued) status.remove(s.id)
        }
    }

    /** Next queued song, moved into the run; null = queue empty, and then the run is marked finished atomically. */
    private fun takeQueued(): Song? = synchronized(lock) {
        val s = if (queue.isEmpty()) null else queue.removeAt(0)
        if (s != null) {
            runIds.add(s.id)
            if (queueFullScan.remove(s.id)) runFullScan.add(s.id)
            if (queueAnyway.remove(s.id)) runAnyway.add(s.id)
        }
        else job = null // enqueue() now returns -1: new songs start a new batch instead of being lost
        s
    }
    var onFinished: ((Summary) -> Unit)? = null

    fun start(context: Context): Boolean {
        if (running.value || pending.isEmpty()) return false
        val targets = pending.distinctBy { it.id }
        val scanIds = fullScanIds
        val forceIds = anywayIds
        pending = emptyList(); fullScanIds = emptySet(); anywayIds = emptySet()
        synchronized(lock) {
            runIds.clear(); targets.mapTo(runIds) { it.id }
            runFullScan = HashSet(scanIds); runAnyway = HashSet(forceIds)
        }
        val app = context.applicationContext
        running.value = true
        lastSummary.value = null
        targets.forEach { status[it.id] = SongStatus.Queued }
        progress.value = 0 to targets.size
        job = scope.launch { runBatch(app, targets, scanIds) }
        return true
    }

    /** Stops within ~1 s: aborts network calls and decode loops of the current song, and clears the queue. */
    fun stop() { clearQueue(); job?.cancel(); if (job == null && running.value) paused.value = false }

    private suspend fun runBatch(ctx: Context, targets: List<Song>, scanIds: Set<Long>) {
        FixRename.resetDiscovery()
        RateLimitStore.install(ctx)
        val settings = Settings(ctx)
        ir.musictag.core.ShazamSampler.maxSamplesPerSong = settings.shazamMaxSamples
        val version = FixedMarks.appVersion(ctx)
        val options = Tagger.Options(settings.writeLyrics, settings.lrcInLyricsField, writeSylt = settings.writeSylt)
        var fixed = 0; var notFound = 0; var failed = 0; var review = 0; var mixes = 0; var checkIt = 0
        MixMarks.load(ctx)
        ReviewStore.load(ctx)
        RejectedMarks.load(ctx)
        CheckItMarks.load(ctx)
        var stopped = false
        try {
            synchronized(lock) { runSongs.clear(); runSongs.addAll(targets); runIndex.value = 0 }
            val work = runSongs
            var i = 0
            while (true) {
                coroutineContext.ensureActive()
                if (paused.value) {
                    detail.value = null
                    onProgress?.invoke(i, work.size, currentName.value)
                    while (paused.value) delay(250) // Stop cancels this wait
                }
                val song = synchronized(lock) { if (i < work.size) work[i].also { runIndex.value = i } else null }
                    ?: (takeQueued()?.also { synchronized(lock) { work.add(it); runIndex.value = i } } ?: break)
                // total = this run's songs so far; queued ones are shown separately ("+5 queued").
                progress.value = i to work.size
                currentName.value = song.title?.takeIf { !song.missingInfo } ?: song.displayName
                onProgress?.invoke(i, work.size, currentName.value)
                val anyway = song.id in runAnyway
                val keys = keysOverride ?: settings.keys()
                val full = song.id in runFullScan || (settings.fullScanLong && song.durationMs >= FULL_SCAN_MIN_MS)
                val result: SongStatus? = try {
                    coroutineScope {
                        val d = async {
                            if (full) processFullScan(ctx, song, i, work.size, version)
                            else if (ir.musictag.core.LongFilePolicy.needsCheckIt(song.durationMs, anyway = anyway)) {
                                CheckItMarks.mark(ctx, song)
                                MixMarks.clear(ctx, song.id)
                                android.util.Log.i("MusicTagFixer", "${song.displayName}: longer than 15 min, skipped (check it)")
                                SongStatus.CheckIt
                            } else processOne(ctx, song, keys, options, version,
                                longFile = ir.musictag.core.LongFilePolicy.useLongFileSampling(song.durationMs, anyway = anyway))
                        }
                        currentSong = d
                        if (paused.value) d.cancel() // paused right before the song started
                        d.await()
                    }
                } catch (e: java.util.concurrent.CancellationException) {
                    // Song interrupted by Pause (the batch itself is still active): do it again after Resume.
                    if (paused.value && coroutineContext.isActive) null else throw e
                } finally {
                    currentSong = null
                }
                if (result == null) {
                    status[song.id] = SongStatus.Queued
                    detail.value = null
                    continue
                }
                status[song.id] = result
                when (result) {
                    is SongStatus.Done -> fixed++
                    is SongStatus.NotFound -> notFound++
                    is SongStatus.Failed -> failed++
                    is SongStatus.NeedsReview -> review++
                    is SongStatus.ProbablyMix -> mixes++
                    is SongStatus.CheckIt -> checkIt++
                    else -> {}
                }
                progress.value = (i + 1) to work.size
                onProgress?.invoke(i + 1, work.size, currentName.value)
                i++
                // Start the min-gap clock now (after write / enrich), so the next song's
                // countdown is the full configured gap, not the remainder after processing.
                // A Check-it skip did not use the network, so it does not open a new gap.
                if (result !is SongStatus.CheckIt) ir.musictag.core.ShazamRateLimiter.release()
            }
        } catch (e: java.util.concurrent.CancellationException) {
            stopped = true
        } finally {
            withContext(NonCancellable) {
                val all = synchronized(lock) { job = null; val ids = HashSet(runIds); runSongs.clear(); runIndex.value = 0; ids }
                if (stopped) clearQueue()
                all.forEach {
                    val s = status[it]
                    if (s is SongStatus.Queued || s is SongStatus.Working) status.remove(it)
                }
                val summary = Summary(fixed, notFound, failed, all.size, stopped, review, mixes, checkIt)
                lastSummary.value = summary
                currentName.value = null
                detail.value = null
                running.value = false
                paused.value = false
                job = null
                onFinished?.invoke(summary)
            }
        }
    }

    private suspend fun processOne(ctx: Context, song: Song, keys: ir.musictag.core.ServiceKeys,
                                   options: Tagger.Options, version: String, longFile: Boolean = false): SongStatus {
        status[song.id] = SongStatus.Working(R.string.step_identifying)
        val report = ir.musictag.core.RecognitionReport()
        return try {
            // A song whose real format does not match its extension is never touched (its start would be cut off).
            blockingCancellable { _ -> MusicRepository.checkWritable(ctx, song) }
            // Recognition + enrichment + tagging a private copy: fully cancellable.
            val prepared = blockingCancellable { _ -> prepare(ctx, song, keys, options, report, version, longFile) }
                ?: return if (report.probablyMix) { MixMarks.mark(ctx, song); SongStatus.ProbablyMix(report.shazamSamples, report.attempts.toList()) }
                          else SongStatus.NotFound(report.shazamSamples, report.quietSkipped, report.attempts.toList())
            MixMarks.clear(ctx, song.id)
            if (prepared is Prepared.Review) return SongStatus.NeedsReview(prepared.reason)
            val (info, work, backup) = prepared as Prepared.Write
            // Writing back to the original: never interrupted, so a file is never left half-written.
            var resultSong = song
            try {
                beginWrite(coroutineContext)
                status[song.id] = SongStatus.Working(R.string.step_writing)
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        writeBack(ctx, song, work, backup)
                        resultSong = FixRename.afterFix(ctx, song, work, info)
                    }
                } finally { writing = false }
            } finally {
                work.delete(); backup.delete()
            }
            val thumb = info.coverData?.let { AndroidCoverNormalizer.thumbnail(it) }
            if (thumb != null) CoverThumbs.putImage(resultSong, thumb)
            info.coverData = null // keep memory low on big batches
            FixedMarks.markWritten(ctx, song.id, ir.musictag.core.FixMarker.now(version, ir.musictag.core.FixMarker.TYPE_TAG, info.source))
            ReviewStore.remove(ctx, song.id) // re-fixed and fitting now: an older proposal is obsolete
            RejectedMarks.clear(ctx, song.id)
            CheckItMarks.clear(ctx, song.id)
            SongStatus.Done(info, thumb)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: ir.musictag.core.ServiceNetworkException) {
            SongStatus.Failed(if (e.cause is UnknownHostException) R.string.err_no_internet else R.string.err_network,
                e.message, network = e.service, attempts = report.attempts.toList())
        } catch (e: UnknownHostException) {
            SongStatus.Failed(R.string.err_no_internet, attempts = report.attempts.toList())
        } catch (e: java.io.IOException) {
            SongStatus.Failed(R.string.err_network, attempts = report.attempts.toList())
        } catch (e: ir.musictag.core.RecognitionServiceException) {
            SongStatus.Failed(null, e.message, attempts = report.attempts.toList())
        } catch (e: LocalizedException) {
            SongStatus.Failed(e.res, attempts = report.attempts.toList())
        } catch (e: Exception) {
            SongStatus.Failed(null, e.message ?: e.javaClass.simpleName, attempts = report.attempts.toList())
        }
    }

    private suspend fun processFullScan(ctx: Context, song: Song, index: Int, total: Int, version: String): SongStatus {
        status[song.id] = SongStatus.Working(R.string.step_full_scan)
        val res = Notifications.localized(ctx)
        val name = currentName.value
        fun show(text: String) { detail.value = text; onProgress?.invoke(index, total, "$text · $name") }
        return try {
            blockingCancellable { _ -> MusicRepository.checkWritable(ctx, song) }
            val prepared = blockingCancellable { _ ->
                val audio = object : ir.musictag.core.AudioSource {
                    override fun window16k(position: Double): ShortArray? = null
                    override fun head11k(seconds: Int): ShortArray? = null
                    override val durationSec: Double? = (song.durationMs / 1000.0).takeIf { it > 0 }
                    override fun pcm16k(startSec: Double, seconds: Double) = AudioDecoder.decodeRange(ctx, song.uri, startSec, seconds)
                }
                val dur = audio.durationSec ?: throw LocalizedException(R.string.err_duration)
                val client = ir.musictag.core.ShazamClient()
                ir.musictag.core.ShazamRateLimiter.awaitGap { ms ->
                    if (ms <= 0) show(res.getString(R.string.full_scan_progress, 0, 0))
                    else show(waitText(res, ms))
                }
                val result = ir.musictag.core.FullScan.scan(audio, dur, object : ir.musictag.core.FullScan.Listener {
                    var last = 0 to 0
                    override fun progress(done: Int, total: Int) { last = done to total; show(res.getString(R.string.full_scan_progress, done, total)) }
                    override fun busy(waitMs: Long) {
                        if (waitMs <= 0) progress(last.first, last.second)
                        else show(res.getString(R.string.full_scan_progress, last.first, last.second) + " · " +
                            waitText(res, waitMs))
                    }
                }, { android.util.Log.i("MusicTagFixer", "${song.displayName}: $it") }) { ir.musictag.core.ShazamClient.parse(client.recognize(it)) }
                if (result.segments.isEmpty()) {
                    result.error?.let { throw it }
                    return@blockingCancellable null
                }
                status[song.id] = SongStatus.Working(R.string.step_writing)
                val backup = MusicRepository.copyToCache(ctx, song, "backup")
                val work = MusicRepository.workFor(backup)
                try {
                    backup.copyTo(work, overwrite = true)
                    ir.musictag.core.Tagger.writeTracklist(work, result,
                        marker = ir.musictag.core.FixMarker.now(version, ir.musictag.core.FixMarker.TYPE_FULLSCAN, "shazam"))
                    CancelToken.checkCurrent()
                } catch (e: Throwable) { work.delete(); backup.delete(); throw e }
                Triple(result, work, backup)
            } ?: return SongStatus.NotFound()
            val (result, work, backup) = prepared
            try {
                beginWrite(coroutineContext)
                try {
                    withContext(NonCancellable + Dispatchers.IO) {
                        writeBack(ctx, song, work, backup)
                        FixRename.afterFix(ctx, song, work, ir.musictag.core.TrackInfo(title = song.title, artist = song.artist))
                    }
                } finally { writing = false }
            } finally { work.delete(); backup.delete() }
            val info = ir.musictag.core.TrackInfo(title = song.title, artist = song.artist, album = song.album, source = "fullscan")
            MixMarks.clear(ctx, song.id)
            FixedMarks.markWritten(ctx, song.id, ir.musictag.core.FixMarker.now(version, ir.musictag.core.FixMarker.TYPE_FULLSCAN, "shazam"))
            RejectedMarks.clear(ctx, song.id)
            CheckItMarks.clear(ctx, song.id)
            SongStatus.Done(info, null, result, (result.error as? ir.musictag.core.ServiceNetworkException)?.service)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: ir.musictag.core.ServiceNetworkException) {
            SongStatus.Failed(if (e.cause is UnknownHostException) R.string.err_no_internet else R.string.err_network, e.message, network = e.service)
        } catch (e: LocalizedException) {
            SongStatus.Failed(e.res)
        } catch (e: Exception) {
            SongStatus.Failed(null, e.message ?: e.javaClass.simpleName)
        } finally {
            detail.value = null
        }
    }

    /**
     * Wait message by cause: only a real HTTP 429 pause says "Shazam limit"; planned waits (Manual speed setting,
     * or Automatic pacing) and 403/503 retries have their own wording.
     */
    fun waitText(res: android.content.res.Resources, ms: Long): String {
        val t = ir.musictag.core.FullScan.formatTime(ms / 1000.0, false)
        return when (ir.musictag.core.ShazamRateLimiter.currentWaitKind()) {
            ir.musictag.core.ShazamRateLimiter.WaitKind.RATE_LIMITED -> res.getString(R.string.shazam_pacing, t)
            ir.musictag.core.ShazamRateLimiter.WaitKind.TRANSIENT -> res.getString(R.string.shazam_wait_transient, t)
            ir.musictag.core.ShazamRateLimiter.WaitKind.PACING -> res.getString(
                if (ir.musictag.core.ShazamRateLimiter.manual != null) R.string.shazam_wait_manual else R.string.shazam_wait_auto, t)
        }
    }

    private sealed class Prepared {
        data class Write(val info: ir.musictag.core.TrackInfo, val work: File, val backup: File) : Prepared()
        /** Held back by the sanity check; the proposal is in [ReviewStore]. */
        data class Review(val reason: String) : Prepared()
    }

    private fun prepare(ctx: Context, song: Song, keys: ir.musictag.core.ServiceKeys,
                        options: Tagger.Options, report: ir.musictag.core.RecognitionReport, version: String,
                        longFile: Boolean = false): Prepared? {
        val audio = object : ir.musictag.core.AudioSource {
            override fun window16k(position: Double) = AudioDecoder.decodeWindow(ctx, song.uri, position)
            override fun head11k(seconds: Int) = AudioDecoder.decodeHead(ctx, song.uri, seconds)
            override val durationSec: Double? = (song.durationMs / 1000.0).takeIf { it > 0 }
            override fun pcm16k(startSec: Double, seconds: Double) = AudioDecoder.decodeRange(ctx, song.uri, startSec, seconds)
        }
        val hints = ir.musictag.core.SongHints(song.displayName, song.title, song.artist,
            (song.durationMs / 1000).toInt().takeIf { it > 0 })
        val res = Notifications.localized(ctx)
        val name = currentName.value
        val onWait: (Long) -> Unit = { ms ->
            if (ms <= 0) { detail.value = null; onProgress?.invoke(progress.value.first, progress.value.second, name) }
            else {
                val text = waitText(res, ms)
                detail.value = text; onProgress?.invoke(progress.value.first, progress.value.second, "$text · $name")
            }
        }
        // Wait the configured gap (or a 429 backoff) before fingerprinting so the
        // countdown starts at the full remaining value after the previous song.
        ir.musictag.core.ShazamRateLimiter.awaitGap(onWait)
        val log: (String) -> Unit = { android.util.Log.i("MusicTagFixer", "${song.displayName}: $it") }
        val first = Recognizer.identifyWithFallbacks(audio, hints, keys, report, onWait, longFile, log) ?: return null
        // Sanity check against the file name / existing tags, radio / mix titles and the length; a doubtful result
        // gets more samples, the other services and a text search, otherwise the song waits for review.
        val triedStarts = ArrayList<Double>()
        val outcome = ir.musictag.core.Verifier.verify(first, hints, hints.durationSec,
            enrich = { info ->
                hints.durationSec?.let { info.durationSec = it }
                status[song.id] = SongStatus.Working(R.string.step_enriching)
                Recognizer.enrichAndFetchCover(info, AndroidCoverNormalizer, wantLyrics = options.writeLyrics, fileName = song.displayName)
                CancelToken.checkCurrent()
            },
            confirm = { doubtful ->
                status[song.id] = SongStatus.Working(R.string.step_confirming)
                Recognizer.confirmShazam(audio, hints, doubtful.sampleStartSec, report, onWait, log, triedStarts)
            },
            textSearch = { h -> ir.musictag.core.TextSearch.find(h) },
            log = log, longFile = longFile,
            others = { doubtful ->
                status[song.id] = SongStatus.Working(R.string.step_confirming)
                Recognizer.otherServices(audio, hints, keys, report, doubtful.source, log)
            })
        CancelToken.checkCurrent()
        if (outcome.needsReview) {
            val current = runCatching {
                val copy = MusicRepository.copyHeadToCache(ctx, song, "review")
                try { Tagger.readCurrent(copy) } finally { copy.delete() }
            }.getOrDefault(ir.musictag.core.TrackInfo())
            if (current.title == null) current.title = song.title
            if (current.artist == null) current.artist = song.artist?.takeIf { it != "<unknown>" }
            if (current.album == null) current.album = song.album
            if ((current.coverData?.size ?: 0) > 4 * 1024 * 1024) current.coverData = null
            ReviewStore.put(ctx, song, outcome.reason, current, outcome.candidates)
            RejectedMarks.clear(ctx, song.id) // a new proposal supersedes an earlier rejection
            return Prepared.Review(outcome.reason)
        }
        val info = outcome.info
        val backup = MusicRepository.copyToCache(ctx, song, "backup")
        val work = MusicRepository.workFor(backup)
        try {
            backup.copyTo(work, overwrite = true)
            Tagger.write(work, info, options.copy(marker = ir.musictag.core.FixMarker.now(version, ir.musictag.core.FixMarker.TYPE_TAG, info.source)))
            // 1.48: remove site ads from the text fields (on by default; Settings).
            val st = Settings(ctx)
            if (st.stripAds) runCatching { Tagger.cleanAds(work, ir.musictag.core.AdStripper(st.adRules)) }
            CancelToken.checkCurrent()
        } catch (e: Throwable) {
            work.delete(); backup.delete(); throw e
        }
        return Prepared.Write(info, work, backup)
    }

    private fun writeBack(ctx: Context, song: Song, work: File, backup: File) {
        try {
            MusicRepository.writeBack(ctx, song, work, backup)
        } catch (e: SecurityException) {
            // Consent is collected in the UI before the batch starts (createWriteRequest on Android 11+).
            throw LocalizedException(if (Build.VERSION.SDK_INT >= 29) R.string.err_permission_denied else R.string.err_no_write)
        }
    }
}

/** Persists the learned Shazam request limit across runs. */
class RateLimitStore(context: Context) : ir.musictag.core.ShazamRateLimiter.Store {
    private val prefs = context.applicationContext.getSharedPreferences("shazam_rate", Context.MODE_PRIVATE)
    override fun load(): ir.musictag.core.ShazamRateLimiter.State? =
        if (!prefs.contains("window_ms")) null
        else ir.musictag.core.ShazamRateLimiter.State(prefs.getInt("burst", 5), prefs.getLong("window_ms", ir.musictag.core.ShazamRateLimiter.DEFAULT_WINDOW_MS),
            prefs.getLong("floor_ms", ir.musictag.core.ShazamRateLimiter.MEASURED_FLOOR_MS), prefs.getLong("floor_at", 0), prefs.getLong("burst_at", 0))
    override fun clear() { prefs.edit().clear().apply() }

    companion object {
        /** Once per process: the limiter loads the learned limit (slower-than-default state is clamped). */
        fun install(ctx: Context) = synchronized(this) {
            if (ir.musictag.core.ShazamRateLimiter.store == null) {
                ir.musictag.core.ShazamRateLimiter.store = RateLimitStore(ctx)
                ir.musictag.core.ShazamRateLimiter.reset(null)
            }
            // Automatic or Manual pacing, as chosen in Settings (cheap; applied every time).
            val m = Settings(ctx).shazamManual
            if (m != ir.musictag.core.ShazamRateLimiter.manual) ir.musictag.core.ShazamRateLimiter.setManual(m)
        }
    }

    override fun save(s: ir.musictag.core.ShazamRateLimiter.State) {
        prefs.edit().putInt("burst", s.burst).putLong("window_ms", s.windowMs).putLong("floor_ms", s.floorWindowMs)
            .putLong("floor_at", s.floorAtMs).putLong("burst_at", s.burstAtMs).apply()
    }
}
