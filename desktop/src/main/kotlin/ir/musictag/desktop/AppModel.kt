package ir.musictag.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ir.musictag.core.AdStripper
import ir.musictag.core.CancelToken
import ir.musictag.core.FixMarker
import ir.musictag.core.FullScan
import ir.musictag.core.LongFilePolicy
import ir.musictag.core.OperationCancelledException
import ir.musictag.core.Recognizer
import ir.musictag.core.RejectedLogic
import ir.musictag.core.RejectedRec
import ir.musictag.core.ShazamRateLimiter
import ir.musictag.core.SongHints
import ir.musictag.core.Tagger
import ir.musictag.core.TextSearch
import ir.musictag.core.TrackInfo
import ir.musictag.core.Verifier
import ir.musictag.core.WriteGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

enum class SongStatus {
    Idle, Queued, Identifying, Enriching, Confirming, Writing, Scanning, Done, NotFound, Review, CheckIt, Error, Stopped;

    val working get() = this == Identifying || this == Enriching || this == Confirming || this == Writing || this == Scanning
}

enum class Section { LIBRARY, PLAYER, PLAYLISTS, TOOLS, SETTINGS }

enum class LibraryFilter { ALL, MISSING, FIXED, PLAYLISTS, REVIEW }

class SongItem(
    val id: Long,
    file: File,
    current: TrackInfo,
    val durationSec: Double?,
    marker: FixMarker?,
    hasCover: Boolean,
) {
    var file by mutableStateOf(file)
        internal set
    var current by mutableStateOf(current)
    var marker by mutableStateOf(marker)
    var hasCover by mutableStateOf(hasCover)
    var proposed by mutableStateOf<TrackInfo?>(null)
    var candidates by mutableStateOf<List<TrackInfo>>(emptyList())
    var status by mutableStateOf(SongStatus.Idle)
    var message by mutableStateOf("")
    var reviewReason by mutableStateOf<String?>(null)
    var rejected by mutableStateOf(false)
    /** Bumped after every write so covers / lyrics views reload. */
    var version by mutableIntStateOf(0)

    val displayName: String get() = file.name
    val ext: String get() = file.extension.lowercase()
    val durationMs: Long get() = ((durationSec ?: 0.0) * 1000).toLong()
    val sizeBytes: Long get() = file.length()

    val missingInfo: Boolean
        get() = current.artist.isNullOrBlank() || current.artist == "<unknown>" || current.title.isNullOrBlank() ||
            current.title == file.nameWithoutExtension

    val title: String get() = current.title?.takeIf { !missingInfo } ?: file.nameWithoutExtension
    val artist: String get() = current.artist?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
    val fixed: Boolean get() = marker != null
}

/** One background error for the error dialog: a short line plus the full stack trace (copyable). */
data class ErrorInfo(val title: String, val detail: String)

class AppModel(val settings: SettingsStore = SettingsStore()) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)

    init {
        settings.installRateLimiter()
        quietTagLogs.level = java.util.logging.Level.OFF
    }

    // ---------- appearance ----------
    var theme by mutableStateOf(settings.theme)
    var accent by mutableStateOf(settings.accent)
    fun updateTheme(v: ThemeMode) { theme = v; settings.theme = v }
    fun updateAccent(v: String) { val n = DesktopAccent.normalize(v); accent = n; settings.accent = n }
    fun updateLanguage(v: Lang) { I18n.lang = v; settings.language = v }

    // ---------- navigation / messages ----------
    data class NavEntry(val section: Section, val playerTab: Int = 0, val selectedPlaylistPath: String? = null)
    var section by mutableStateOf(Section.LIBRARY)
    var playerTab by mutableIntStateOf(0)
    /** Kept on AppModel so navigating to Player from a playlist and hitting Back returns to that exact playlist. */
    var selectedPlaylistPath by mutableStateOf<String?>(null)
    val navStack = mutableStateListOf<NavEntry>()

    fun navigateTo(target: Section, tab: Int? = null) {
        val nextTab = tab ?: if (target == Section.PLAYER) playerTab else 0
        if (target == section && (target != Section.PLAYER || nextTab == playerTab)) return
        navStack.add(NavEntry(section, playerTab, selectedPlaylistPath))
        while (navStack.size > 30) navStack.removeAt(0)
        section = target
        if (target == Section.PLAYER) playerTab = nextTab
    }

    val canGoBack: Boolean
        get() = (section == Section.PLAYER && playerTab == 1) || navStack.isNotEmpty() ||
            (section == Section.PLAYLISTS && selectedPlaylistPath != null) || section != Section.LIBRARY

    fun goBack(): Boolean {
        if (section == Section.PLAYER && playerTab == 1) {
            playerTab = 0
            return true
        }
        if (navStack.isNotEmpty()) {
            val prev = navStack.removeAt(navStack.lastIndex)
            section = prev.section
            playerTab = prev.playerTab
            if (prev.selectedPlaylistPath != null) selectedPlaylistPath = prev.selectedPlaylistPath
            return true
        }
        if (section == Section.PLAYLISTS && selectedPlaylistPath != null) {
            selectedPlaylistPath = null
            return true
        }
        if (section != Section.LIBRARY) {
            section = Section.LIBRARY
            return true
        }
        return false
    }
    /** Bumped by ⌘F to focus the library search field. */
    var focusSearch by mutableIntStateOf(0)
    /** Library detail tab to open (0 info, 1 tags, 2 lyrics). */
    var detailTab by mutableIntStateOf(0)
    var snackbar by mutableStateOf<String?>(null)
    private var snackSeq = 0
    var error by mutableStateOf<ErrorInfo?>(null)

    fun toast(msg: String) {
        snackbar = msg
        val my = ++snackSeq
        scope.launch { kotlinx.coroutines.delay(6000); if (snackSeq == my) snackbar = null }
    }

    fun showError(title: String, e: Throwable) {
        CrashLog.writeNonFatal(e)
        error = ErrorInfo(title + ": " + errorText(e), e.stackTraceToString())
    }

    // ---------- library ----------
    val folders = mutableStateListOf<String>().apply { addAll(settings.musicFolders) }
    val songs = mutableStateListOf<SongItem>()
    private val byId = HashMap<Long, SongItem>()
    private val nextId = AtomicLong(1)
    var loading by mutableStateOf(false)
    var loadProgress by mutableStateOf(0 to 0)
    var query by mutableStateOf("")
    var filter by mutableStateOf(LibraryFilter.ALL)
    val selected = mutableStateMapOf<Long, Boolean>()
    var focused by mutableStateOf<SongItem?>(null)
    var running by mutableStateOf(false)
    var progress by mutableStateOf(0 to 0)
    var currentName by mutableStateOf<String?>(null)
    private val rejectedMarks = HashMap<Long, RejectedRec>()

    fun song(id: Long?): SongItem? = id?.let { byId[it] }

    fun visibleSongs(): List<SongItem> {
        val q = query.trim().lowercase()
        val inPlaylists = if (filter == LibraryFilter.PLAYLISTS) playlists.songIdsInPlaylists() else emptySet()
        return songs.filter { s ->
            val f = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.MISSING -> s.missingInfo && !s.fixed
                LibraryFilter.FIXED -> s.fixed
                LibraryFilter.PLAYLISTS -> s.id in inPlaylists
                LibraryFilter.REVIEW -> s.status == SongStatus.Review
            }
            f && (q.isEmpty() || s.displayName.lowercase().contains(q) || s.title.lowercase().contains(q) ||
                s.artist.lowercase().contains(q) || s.current.album.orEmpty().lowercase().contains(q))
        }
    }

    fun selectedSongs(): List<SongItem> = songs.filter { selected[it.id] == true }

    fun toggleSelect(item: SongItem) { if (selected[item.id] == true) selected.remove(item.id) else selected[item.id] = true }
    fun selectAll(list: List<SongItem>) { list.forEach { selected[it.id] = true } }
    fun clearSelection() = selected.clear()

    fun addFolder(dir: File) {
        val p = dir.absolutePath
        if (p !in folders) { folders.add(p); settings.musicFolders = folders.toList() }
        reload()
    }

    fun removeFolder(p: String) {
        folders.remove(p); settings.musicFolders = folders.toList()
        reload()
    }

    /** Adds dropped files / folders: folders become music folders, loose files are added for this session. */
    fun addPaths(files: List<File>) {
        val dirs = files.filter { it.isDirectory }
        dirs.forEach { if (it.absolutePath !in folders) folders.add(it.absolutePath) }
        if (dirs.isNotEmpty()) settings.musicFolders = folders.toList()
        val loose = files.filter { it.isFile && it.extension.lowercase() in Tagger.supportedExtensions }
        reload(extra = loose)
    }

    private var loadJob: Job? = null

    fun reload(extra: List<File> = emptyList()) {
        loadJob?.cancel()
        val roots = folders.map { File(it) }
        val keep = songs.filter { s -> roots.none { r -> s.file.path.startsWith(r.path + File.separator) } }.map { it.file }
        loading = true
        loadJob = scope.launch {
            try {
                val files = withContext(Dispatchers.IO) {
                    val out = linkedSetOf<File>()
                    roots.forEach { collect(it, out, 0) }
                    (keep + extra).forEach { if (it.isFile) out.add(it) }
                    out.toList().sortedBy { it.path.lowercase() }
                }
                loadProgress = 0 to files.size
                val old = songs.associateBy { it.file.canonicalPath }
                val sem = Semaphore(4)
                var done = 0
                val items = files.chunked(64).flatMap { chunk ->
                    val part = chunk.map { f ->
                        async(Dispatchers.IO) { sem.withPermit { old[f.canonicalPath]?.takeIf { it.file.lastModified() <= loadedAt } ?: readItem(f) } }
                    }.awaitAll()
                    done += chunk.size
                    loadProgress = done to files.size
                    part
                }
                loadedAt = System.currentTimeMillis()
                songs.clear(); byId.clear()
                songs.addAll(items); items.forEach { byId[it.id] = it }
                loadRejected()
                val ids = items.map { it.id }.toSet()
                selected.keys.filter { it !in ids }.forEach { selected.remove(it) }
                if (focused?.id !in ids) focused = items.firstOrNull()
                playlists.reload()
            } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                showError(S.loadFailed, e)
            } finally { loading = false }
        }
    }

    private var loadedAt = 0L

    private fun collect(f: File, out: MutableSet<File>, depth: Int) {
        if (depth > 24 || f.name.startsWith(".")) return
        if (f.isDirectory) {
            f.listFiles()?.forEach { collect(it, out, depth + 1) }
        } else if (f.extension.lowercase() in Tagger.supportedExtensions) out.add(f)
    }

    fun readItem(file: File): SongItem {
        val id = nextId.getAndIncrement()
        return try {
            val audio = AudioFileIO.read(file)
            val tag = audio.tag
            fun g(k: org.jaudiotagger.tag.FieldKey) = runCatching { tag?.getFirst(k) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            val info = TrackInfo(
                title = g(org.jaudiotagger.tag.FieldKey.TITLE), artist = g(org.jaudiotagger.tag.FieldKey.ARTIST),
                album = g(org.jaudiotagger.tag.FieldKey.ALBUM), year = g(org.jaudiotagger.tag.FieldKey.YEAR),
                genre = g(org.jaudiotagger.tag.FieldKey.GENRE),
            )
            val hasCover = runCatching { tag?.firstArtwork?.binaryData?.isNotEmpty() == true }.getOrDefault(false)
            val dur = runCatching { audio.audioHeader?.preciseTrackLength }.getOrNull()?.takeIf { it > 0 }
                ?: runCatching { audio.audioHeader?.trackLength?.toDouble() }.getOrNull()?.takeIf { it > 0 }
            SongItem(id, file, info, dur, Tagger.readMarker(file), hasCover)
        } catch (e: Throwable) {
            if (e is VirtualMachineError) throw e
            SongItem(id, file, TrackInfo(), null, null, false).also {
                it.status = SongStatus.Error
                it.message = errorText(e)
            }
        }
    }

    /** Re-reads one song's tags after a write. */
    suspend fun refresh(item: SongItem) {
        val fresh = withContext(Dispatchers.IO) { readItem(item.file) }
        item.current = fresh.current
        item.marker = fresh.marker
        item.hasCover = fresh.hasCover
        item.version++
        player.onSongChanged(item)
    }

    // ---------- settings mirrored as state ----------
    var writeLyrics by mutableStateOf(settings.writeLyrics)
    var lrcInField by mutableStateOf(settings.lrcInLyricsField)
    var writeSylt by mutableStateOf(settings.writeSylt)
    var autoTranslate by mutableStateOf(settings.autoTranslate)
    var translateLayout by mutableStateOf(settings.translateLayout)
    var stripAds by mutableStateOf(settings.stripAds)
    var adRules by mutableStateOf(settings.adRules)
    var fullScanLong by mutableStateOf(settings.fullScanLong)
    var renameOnFix by mutableStateOf(settings.renameOnFix)
    var manualEnabled by mutableStateOf(settings.shazamManual != null)
    var manualBurst by mutableStateOf(settings.manualValues().burst)
    var manualWindowSec by mutableStateOf((settings.manualValues().windowMs / 1000).toInt())
    var manualGapSec by mutableStateOf(settings.manualValues().minGapMs / 1000.0)
    var keys by mutableStateOf(settings.keys())

    fun saveSettings() {
        val manual = if (manualEnabled) ShazamRateLimiter.Manual(
            manualBurst, manualWindowSec * 1000L, (manualGapSec * 1000).toLong()
        ).clamped() else null
        val k = keys
        // Write all settings in a single disk flush instead of 12 separate read/write cycles.
        settings.saveBatch {
            setProperty("lyrics", writeLyrics.toString())
            setProperty("lrc_in_field", lrcInField.toString())
            setProperty("write_sylt", writeSylt.toString())
            setProperty("auto_translate", autoTranslate.toString())
            setProperty("translate_layout", translateLayout.pref)
            setProperty("strip_ads", stripAds.toString())
            setProperty("ad_rules", adRules.joinToString("\n"))
            setProperty("full_scan_long", fullScanLong.toString())
            setProperty("rename_on_fix", renameOnFix.toString())
            setProperty("shazam_manual", (manual != null).toString())
            manual?.clamped()?.let {
                setProperty("shazam_manual_burst", it.burst.toString())
                setProperty("shazam_manual_window_ms", it.windowMs.toString())
                setProperty("shazam_manual_gap_ms", it.minGapMs.toString())
            }
            setProperty("acoustid", k.acoustIdKey.trim())
            setProperty("audd", k.auddToken.trim())
            setProperty("acr_host", k.acrHost.trim())
            setProperty("acr_key", k.acrAccessKey.trim())
            setProperty("acr_secret", k.acrSecret.trim())
        }
        settings.installRateLimiter()
    }

    private fun options() = Tagger.Options(writeLyrics, lrcInField, writeSylt = writeSylt)

    // ---------- fix (recognition pipeline) ----------
    private val job = AtomicReference<Job?>(null)
    private val token = AtomicReference<CancelToken?>(null)

    /** Songs "Fix all" picks: missing info, not fixed by the app, not rejected by the user. */
    fun fixAllTargets(): List<SongItem> = songs.filter { it.missingInfo && !it.fixed && !it.rejected && it.status != SongStatus.Review }

    fun fix(targets: List<SongItem>, fullScan: Boolean = false) {
        if (running || renameTagsRunning || targets.isEmpty()) return
        val ffmpegProblem = Ffmpeg.selfCheck()
        if (ffmpegProblem != null) {
            error = ErrorInfo(ffmpegProblem, "")
            return
        }
        saveSettings()
        renamePlaylistCacheTime = 0L
        val t = CancelToken()
        token.set(t)
        running = true
        val pending = targets.toList()
        pending.forEach { it.status = SongStatus.Queued; it.message = S.queued }
        progress = 0 to pending.size
        val fixedNow = ArrayList<SongItem>()
        job.set(scope.launch(Dispatchers.IO) {
            try {
                CancelToken.runWith(t) {
                    var i = 0
                    for (item in pending) {
                        t.check()
                        onUi { progress = i to pending.size; currentName = item.title }
                        val full = fullScan || (fullScanLong && item.durationMs >= 12 * 60 * 1000L)
                        if (full) processFullScan(item, t) else process(item, t)
                        if (item.status == SongStatus.Done) fixedNow.add(item)
                        i++
                        onUi { progress = i to pending.size }
                    }
                }
            } catch (_: OperationCancelledException) {
            } catch (_: CancellationException) {
            } catch (e: Throwable) {
                e.printStackTrace()
                CrashLog.writeNonFatal(e)
                val text = errorText(e)
                onUi { error = ErrorInfo(S.runFailed.format(text), e.stackTraceToString()) }
            } finally {
                onUi {
                    pending.filter { it.status == SongStatus.Queued || it.status.working }.forEach {
                        it.status = SongStatus.Stopped; it.message = S.stopped
                    }
                    running = false
                    currentName = null
                    val done = pending.count { it.status == SongStatus.Done }
                    toast(S.doneOf.format(done, pending.size))
                }
                token.set(null)
                job.set(null)
                scope.launch { pending.filter { it.status == SongStatus.Done }.forEach { runCatching { refresh(it) } } }
                if (autoTranslate) autoTranslateAfterFix(fixedNow)
            }
        })
    }

    fun stop() {
        token.get()?.cancel()
        job.get()?.cancel()
    }

    /** Runs [block] on the Swing/Compose UI thread and waits for it. */
    private fun onUi(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block()
        else SwingUtilities.invokeAndWait(block)
    }

    // 1.0.0 named both helpers `ui`; inside the extension, `ui { block() }` resolved to the extension itself
    // (the SongItem receiver is closer), so the first status update recursed into a StackOverflowError.
    // Keep the two names different (onUi / update); DesktopModelTest guards this.
    internal fun SongItem.update(block: SongItem.() -> Unit) {
        val item = this
        onUi { item.block() }
    }

    internal fun updateForTest(item: SongItem, status: SongStatus) = item.update { this.status = status }

    private fun process(item: SongItem, t: CancelToken) {
        val ffmpeg = Ffmpeg.path() ?: run {
            item.update { status = SongStatus.Error; message = S.ffmpegMissing }
            return
        }
        try {
            item.update { status = SongStatus.Identifying; message = S.identifying }
            WriteGuard.check(item.file)
            val durationSec = item.durationSec
            val durationMs = durationSec?.times(1000)?.toLong() ?: 0L
            if (LongFilePolicy.needsCheckIt(durationMs, fullScan = false, anyway = false)) {
                item.update { status = SongStatus.CheckIt; message = S.checkIt }
                return
            }
            val longFile = LongFilePolicy.useLongFileSampling(durationMs, fullScan = false, anyway = false)
            val audio = FfmpegAudioSource(item.file, ffmpeg, durationSec)
            val hints = SongHints(item.displayName, item.current.title, item.current.artist, durationSec?.toInt()?.takeIf { it > 0 })
            val onWait: (Long) -> Unit = { ms -> val text = waitText(ms); onUi { item.message = text } }
            ShazamRateLimiter.awaitGap(onWait)
            t.check()
            val report = ir.musictag.core.RecognitionReport()
            val log: (String) -> Unit = { println("${item.displayName}: $it") }
            val first = Recognizer.identifyWithFallbacks(audio, hints, keys, report, onWait, longFile, log)
            if (first == null) {
                item.update {
                    status = if (report.probablyMix) SongStatus.CheckIt else SongStatus.NotFound
                    message = if (report.probablyMix) S.probablyMix else S.notFound
                }
                ShazamRateLimiter.release()
                return
            }
            val triedStarts = ArrayList<Double>()
            val outcome = Verifier.verify(
                first, hints, hints.durationSec,
                enrich = { info ->
                    hints.durationSec?.let { info.durationSec = it }
                    item.update { status = SongStatus.Enriching; message = S.enriching }
                    Recognizer.enrichAndFetchCover(info, DesktopCoverNormalizer, wantLyrics = writeLyrics, fileName = item.displayName)
                    t.check()
                },
                confirm = { doubtful ->
                    item.update { status = SongStatus.Confirming; message = S.confirming }
                    Recognizer.confirmShazam(audio, hints, doubtful.sampleStartSec, report, onWait, log, triedStarts)
                },
                textSearch = { h -> TextSearch.find(h) },
                log = log, longFile = longFile,
                others = { doubtful ->
                    item.update { status = SongStatus.Confirming; message = S.confirming }
                    Recognizer.otherServices(audio, hints, keys, report, doubtful.source, log)
                },
            )
            t.check()
            item.update { proposed = outcome.info; candidates = outcome.candidates }
            if (outcome.needsReview) {
                clearRejected(item)
                item.update {
                    status = SongStatus.Review
                    reviewReason = ir.musictag.core.ReviewReason.describe(outcome.reason)
                    message = S.review
                }
                ShazamRateLimiter.release()
                return
            }
            item.update { status = SongStatus.Writing; message = S.writing }
            writeFix(item, outcome.info)
            item.update { status = SongStatus.Done; message = S.done; reviewReason = null }
            clearRejected(item)
            ShazamRateLimiter.release()
        } catch (e: OperationCancelledException) {
            item.update { status = SongStatus.Stopped; message = S.stopped }
            throw e
        } catch (e: CancellationException) {
            item.update { status = SongStatus.Stopped; message = S.stopped }
            throw e
        } catch (e: Throwable) {
            e.printStackTrace()
            val text = errorText(e)
            item.update { status = SongStatus.Error; message = text }
            ShazamRateLimiter.release()
            if (e is VirtualMachineError) throw e
        }
    }

    /** Full scan (tracklist) of a long mix / podcast: Shazam every ~minute, chapters + tracklist written. */
    private fun processFullScan(item: SongItem, t: CancelToken) {
        val ffmpeg = Ffmpeg.path() ?: run {
            item.update { status = SongStatus.Error; message = S.ffmpegMissing }
            return
        }
        try {
            WriteGuard.check(item.file)
            item.update { status = SongStatus.Scanning; message = S.fullScanProgress.format(0, 0) }
            val dur = item.durationSec ?: Ffmpeg.durationSec(item.file) ?: error(S.noDuration)
            val audio = FfmpegAudioSource(item.file, ffmpeg, dur)
            val client = ir.musictag.core.ShazamClient()
            ShazamRateLimiter.awaitGap { ms -> val txt = waitText(ms); onUi { item.message = txt } }
            val result = FullScan.scan(audio, dur, object : FullScan.Listener {
                var last = 0 to 0
                override fun progress(done: Int, total: Int) {
                    last = done to total
                    onUi { item.message = S.fullScanProgress.format(done, total) }
                }
                override fun busy(waitMs: Long) {
                    val txt = S.fullScanProgress.format(last.first, last.second) + (if (waitMs > 0) " · " + waitText(waitMs) else "")
                    onUi { item.message = txt }
                }
            }, { println("${item.displayName}: $it") }) { ir.musictag.core.ShazamClient.parse(client.recognize(it)) }
            t.check()
            if (result.segments.isEmpty()) {
                result.error?.let { throw it }
                item.update { status = SongStatus.NotFound; message = S.notFound }
                ShazamRateLimiter.release()
                return
            }
            item.update { status = SongStatus.Writing; message = S.writing }
            writeSafely(item) { work ->
                Tagger.writeTracklist(work, result, marker = FixMarker.now(APP_VERSION, FixMarker.TYPE_FULLSCAN, "shazam"))
            }
            if (renameOnFix) renameAfterFix(item, Tagger.readCurrent(item.file))
            item.update { status = SongStatus.Done; message = S.fullScanDone.format(result.segments.size) }
            clearRejected(item)
            ShazamRateLimiter.release()
        } catch (e: OperationCancelledException) {
            item.update { status = SongStatus.Stopped; message = S.stopped }
            throw e
        } catch (e: CancellationException) {
            item.update { status = SongStatus.Stopped; message = S.stopped }
            throw e
        } catch (e: Throwable) {
            e.printStackTrace()
            val text = errorText(e)
            item.update { status = SongStatus.Error; message = text }
            ShazamRateLimiter.release()
            if (e is VirtualMachineError) throw e
        }
    }

    /** Copies to a hidden sibling, edits that copy, checks the audio is byte-identical, then replaces the original. */
    fun writeSafely(item: SongItem, edit: (File) -> Unit) {
        val src = item.file
        val tmp = File(src.parentFile, ".mtf-${System.nanoTime()}-${src.name}")
        try {
            src.copyTo(tmp, overwrite = true)
            edit(tmp)
            WriteGuard.checkWritten(src, tmp, src.extension)
            if (!tmp.renameTo(src)) {
                tmp.copyTo(src, overwrite = true)
                tmp.delete()
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
    }

    internal fun writeFix(item: SongItem, info: TrackInfo) {
        val stripper = if (stripAds) AdStripper(adRules) else null
        synchronized(renameLock) {
            writeSafely(item) { work ->
                Tagger.write(work, info, options().copy(marker = FixMarker.now(APP_VERSION, FixMarker.TYPE_TAG, info.source)))
                if (stripper != null) runCatching { Tagger.cleanAds(work, stripper) }
            }
            if (renameOnFix) renameAfterFix(item, info)
        }
    }

    private val renameLock = Any()
    private var renamePlaylistCache: List<File> = emptyList()
    private var renamePlaylistCacheTime = 0L
    private var renamePlaylistRoots: List<String> = emptyList()
    private val renameManualDirs = HashSet<String>()
    private var renamePartial = false

    /** The tags are already saved. A rename failure is reported without undoing or failing the Fix. */
    internal enum class RenameOutcome { RENAMED, MATCHING, MISSING, FAILED }

    var renameTagsConfirm by mutableStateOf<List<SongItem>?>(null)
    var renameTagsRunning by mutableStateOf(false)
        private set
    var renameTagsProgress by mutableStateOf(0 to 0)
        private set
    val renameTagsBlocked: Boolean get() = running || loading || toolsBusy || renameTagsRunning || songs.any { it.status.working }

    fun askRenameFromTags(targets: List<SongItem>) {
        if (targets.isEmpty()) return
        if (renameTagsBlocked) { toast(S.renameTagsBusy); return }
        renameTagsConfirm = targets.distinctBy { it.file.absolutePath }.toList()
    }

    fun confirmRenameFromTags() {
        val targets = renameTagsConfirm ?: return
        renameTagsConfirm = null
        if (renameTagsBlocked) { toast(S.renameTagsBusy); return }
        renameTagsRunning = true
        renameTagsProgress = 0 to targets.size
        scope.launch {
            try {
                val result = renameFromTags(targets) { done, total ->
                    if (done == total || done % 10 == 0) onUi { renameTagsProgress = done to total }
                }
                toast(S.renameTagsSummary(result))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showError(S.renameTags, e)
            } finally {
                renameTagsRunning = false
            }
        }
    }

    /** Offline rename using the tags already stored in each file, independent of renameOnFix. */
    suspend fun renameFromTags(targets: List<SongItem>, onProgress: (Int, Int) -> Unit = { _, _ -> }): ir.musictag.core.FileRename.Summary =
        withContext(Dispatchers.IO) {
            val list = targets.distinct()
            var renamed = 0; var matching = 0; var skipped = 0; var failed = 0
            synchronized(renameLock) {
                renamePlaylistCacheTime = 0L
                renamePlaylistCache = emptyList()
                renamePlaylistRoots = emptyList()
            }
            onProgress(0, list.size)
            for ((i, item) in list.withIndex()) {
                kotlinx.coroutines.currentCoroutineContext().let {
                    if (it[Job]?.isActive == false) throw kotlinx.coroutines.CancellationException()
                }
                when (synchronized(renameLock) { renameAfterFix(item, TrackInfo(), manual = true) }) {
                    RenameOutcome.RENAMED -> renamed++
                    RenameOutcome.MATCHING -> matching++
                    RenameOutcome.MISSING -> skipped++
                    RenameOutcome.FAILED -> failed++
                }
                onProgress(i + 1, list.size)
            }
            ir.musictag.core.FileRename.Summary(renamed, matching, skipped, failed)
        }

    internal fun renameAfterFix(item: SongItem, info: TrackInfo, manual: Boolean = false): RenameOutcome = synchronized(renameLock) {
        val old = item.file
        var new = old
        renamePartial = false
        try {
            val title: String?
            val artist: String?
            if (manual) {
                if (!old.isFile) error("file does not exist")
                val tags = Tagger.readNames(old)
                title = tags.first?.takeIf { ir.musictag.core.FileRename.clean(it).isNotEmpty() }
                artist = tags.second
            } else {
                val tags = Tagger.readCurrent(old)
                title = tags.title ?: info.title
                artist = if (tags.title != null) tags.artist else info.artist
            }
            val wanted = ir.musictag.core.FileRename.fileName(artist, title, old.name)
            if (manual && wanted == null) return@synchronized RenameOutcome.MISSING
            if (manual && wanted == old.name) return@synchronized RenameOutcome.MATCHING
            val dir = old.absoluteFile.parentFile ?: error("no parent folder")
            val names = dir.list()?.toList() ?: error("cannot read folder")
            val target = ir.musictag.core.FileRename.targetName(old.name, artist, title, names)
                ?: return@synchronized if (wanted == null) RenameOutcome.MISSING else RenameOutcome.MATCHING
            new = try {
                ir.musictag.core.FileRename.perform(old, target)
            } catch (e: ir.musictag.core.FileRename.PartialRenameException) {
                renamePartial = true
                e.actual
            }
        } catch (e: Exception) {
            System.err.println("Fixed ${old.name}, but could not rename it: $e")
            if (manual) return@synchronized RenameOutcome.FAILED
            onUi { toast(S.renameOnFixFailed(old.name)) }
            return@synchronized RenameOutcome.FAILED
        }
        val renamed = new
        var failedPlaylists = 0
        try {
            if (manual) {
                val baseRoots = onUiList { folders.toList() } + listOfNotNull(playlists.folder()?.absolutePath)
                val roots = baseRoots.distinct()
                val now = System.currentTimeMillis()
                fun scan(dir: File, found: MutableSet<File>) {
                    fun walk(f: File, depth: Int) {
                        if (depth > 12 || f.name.startsWith(".")) return
                        if (f.isDirectory) f.listFiles()?.forEach { walk(it, depth + 1) }
                        else if (f.extension.lowercase() in ir.musictag.core.Playlists.extensions) found.add(f.canonicalFile)
                    }
                    walk(dir, 0)
                }
                val found = LinkedHashSet(renamePlaylistCache)
                if (renamePlaylistCacheTime == 0L || roots != renamePlaylistRoots || now - renamePlaylistCacheTime > 30_000) {
                    found.clear()
                    roots.forEach { scan(File(it), found) }
                    renamePlaylistRoots = roots
                    renamePlaylistCacheTime = now
                    renameManualDirs.clear()
                }
                val parent = old.absoluteFile.parentFile!!
                if (renameManualDirs.add(parent.path)) {
                    parent.listFiles()?.filter {
                        it.isFile && it.extension.lowercase() in ir.musictag.core.Playlists.extensions
                    }?.forEach { found.add(it.canonicalFile) }
                }
                renamePlaylistCache = found.toList()
            } else {
                val roots = (folders.toList() + listOfNotNull(playlists.folder()?.absolutePath) +
                    listOf(old.absoluteFile.parent!!)).distinct()
                val now = System.currentTimeMillis()
                if (roots != renamePlaylistRoots || now - renamePlaylistCacheTime > 30_000) {
                    val found = LinkedHashSet<File>()
                    fun walk(f: File, depth: Int) {
                        if (depth > 12 || f.name.startsWith(".")) return
                        if (f.isDirectory) f.listFiles()?.forEach { walk(it, depth + 1) }
                        else if (f.extension.lowercase() in ir.musictag.core.Playlists.extensions) found.add(f.canonicalFile)
                    }
                    roots.forEach { walk(File(it), 0) }
                    renamePlaylistCache = found.toList()
                    renamePlaylistRoots = roots
                    renamePlaylistCacheTime = now
                }
            }
            val all = (renamePlaylistCache + onUiList { playlists.lists.map { it.file } }).distinctBy { it.canonicalPath }
            for (pl in all) {
                if (!pl.isFile) continue
                try {
                    ir.musictag.core.FileRename.updatePlaylistFile(pl, old.absolutePath, renamed.absolutePath)
                } catch (e: Exception) {
                    failedPlaylists++
                    System.err.println("Could not update playlist ${pl.path}: $e")
                }
            }
        } catch (e: Exception) {
            failedPlaylists++
            System.err.println("Could not update playlists: $e")
        }
        val playlistFailures = failedPlaylists
        onUi {
            item.file = renamed
            item.version++
            songs.filter { it !== item && it.file.absolutePath == old.absolutePath }.forEach { it.file = renamed }
            player.onSongRenamed(old, item)
            refreshPlaylistsAfterRename(old, renamed)
            if (playlistFailures > 0) toast(S.renamePlaylistsFailed(playlistFailures))
        }
        if (manual && renamePartial) RenameOutcome.FAILED else RenameOutcome.RENAMED
    }

    private fun <T> onUiList(block: () -> List<T>): List<T> {
        var out: List<T> = emptyList()
        onUi { out = block() }
        return out
    }

    private fun refreshPlaylistsAfterRename(old: File, renamed: File) {
        val oldResolved = runCatching { File(old.absoluteFile.parentFile.canonicalFile, old.name).path }.getOrDefault(old.path)
        fun affected(v: PlaylistView, e: ir.musictag.core.Playlists.Entry): Boolean {
            if (e.isStream) return false
            return e.candidates.any { c ->
                c == old.absolutePath || c == oldResolved || runCatching {
                    val f = File(c)
                    File(f.parentFile.canonicalFile, f.name).path == oldResolved
                }.getOrDefault(false)
            }
        }
        playlists.lists = playlists.lists.map { v ->
            if (v.entries.none { affected(v, it) }) v else {
                val entries = runCatching {
                    ir.musictag.core.Playlists.parse(v.file.readBytes(), v.file.name, v.file.parentFile.absolutePath)
                }.getOrNull()
                if (entries != null && entries.size == v.entries.size) PlaylistView(v.file, entries, v.songIds) else v
            }
        }
    }

    // ---------- review / rejected ----------
    fun acceptCandidate(item: SongItem, index: Int) {
        val info = item.candidates.getOrNull(index)?.copy() ?: item.proposed?.copy() ?: return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { writeFix(item, info) }
                item.status = SongStatus.Done; item.message = S.done; item.reviewReason = null
                clearRejected(item)
                refresh(item)
                toast(S.tagsSaved)
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.writeFailed, e) }
        }
    }

    fun reject(item: SongItem) {
        item.status = SongStatus.Idle; item.message = ""; item.proposed = null; item.candidates = emptyList(); item.reviewReason = null
        item.rejected = true
        rejectedMarks[item.id] = RejectedRec(item.id, item.file.lastModified(), item.file.absolutePath, item.sizeBytes)
        saveRejected()
        selected.remove(item.id)
    }

    fun clearRejected(item: SongItem) {
        onUi { item.rejected = false }
        val fp = RejectedLogic.fingerprint(item.file.absolutePath, item.sizeBytes)
        val removed = rejectedMarks.entries.removeIf { it.key == item.id || it.value.path == item.file.absolutePath || RejectedLogic.fingerprint(it.value.path, it.value.sizeBytes) == fp }
        if (removed) saveRejected()
    }

    private fun loadRejected() {
        rejectedMarks.clear()
        val f = settings.rejectedFile
        val raw = runCatching { if (f.isFile) org.json.JSONObject(f.readText()) else null }.getOrNull()
        val byPath = HashMap<String, RejectedRec>()
        raw?.keys()?.forEach { k -> RejectedRec.parse(0, raw.getString(k))?.let { r -> r.path?.let { byPath[it] = r } } }
        for (s in songs) {
            val r = byPath[s.file.absolutePath] ?: continue
            if (RejectedLogic.has(mapOf(0L to r), -1, s.file.absolutePath, s.sizeBytes)) {
                rejectedMarks[s.id] = RejectedRec(s.id, s.file.lastModified(), s.file.absolutePath, s.sizeBytes)
                s.rejected = true
            }
        }
    }

    private fun saveRejected() = runCatching {
        val o = org.json.JSONObject()
        rejectedMarks.values.forEachIndexed { i, r -> o.put(i.toString(), r.toJson()) }
        settings.dir.mkdirs()
        settings.rejectedFile.writeText(o.toString())
    }

    // ---------- tags / cover ----------
    suspend fun loadTags(item: SongItem): Tagger.TextFields = withContext(Dispatchers.IO) {
        runCatching { Tagger.readTextFields(item.file) }.getOrDefault(Tagger.TextFields())
    }

    fun saveTags(item: SongItem, fields: Tagger.TextFields, onDone: (Boolean) -> Unit = {}) {
        scope.launch {
            var ok = false
            try {
                withContext(Dispatchers.IO) {
                    writeSafely(item) { Tagger.writeTextFields(it, fields, FixMarker.now(APP_VERSION, FixMarker.TYPE_TAG, "Manual")) }
                }
                item.status = SongStatus.Done; item.message = S.done; item.proposed = null; item.candidates = emptyList()
                clearRejected(item)
                refresh(item)
                ok = true
                toast(S.tagsSaved)
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.writeFailed, e) } finally { onDone(ok) }
        }
    }

    suspend fun loadCover(item: SongItem): ByteArray? = withContext(Dispatchers.IO) {
        runCatching { AudioFileIO.read(item.file).tag?.firstArtwork?.binaryData }.getOrNull()
    }

    fun setCover(item: SongItem, image: File?) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val data = image?.readBytes()
                    val norm = data?.let { DesktopCoverNormalizer.normalize(it) ?: error(S.badImage) }
                    writeSafely(item) { Tagger.writeCover(it, norm?.first, norm?.second) }
                }
                refresh(item)
                toast(if (image == null) S.coverRemoved else S.coverSaved)
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.writeFailed, e) }
        }
    }

    // ---------- ads ----------
    fun cleanAds(targets: List<SongItem>) {
        if (targets.isEmpty()) return
        val stripper = AdStripper(adRules)
        scope.launch {
            var changed = 0
            try {
                for (item in targets) {
                    val did = withContext(Dispatchers.IO) {
                        if (!Tagger.hasAds(item.file, stripper)) false
                        else { writeSafely(item) { Tagger.cleanAds(it, stripper) }; true }
                    }
                    if (did) { changed++; refresh(item) }
                }
                toast(S.adsCleaned.format(changed))
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.writeFailed, e) }
        }
    }

    // ---------- lyrics ----------
    var lyricsBusy by mutableStateOf(false)

    suspend fun lyricsState(item: SongItem): Tagger.LyricsState = withContext(Dispatchers.IO) {
        runCatching { Tagger.readLyricsState(item.file) }.getOrDefault(Tagger.LyricsState())
    }

    private fun lrcInFieldFor(item: SongItem, text: String) =
        lrcInField || (item.ext != "mp3" && ir.musictag.core.Lyrics.isLrc(text))

    /** Writes only the lyrics (blank = remove) with the 1.40 rules (mp3 USLT plain + SYLT; m4a/flac LRC in the field). */
    fun writeLyrics(item: SongItem, text: String, successMsg: String, onDone: (Boolean) -> Unit = {}) {
        if (lyricsBusy) return
        lyricsBusy = true
        scope.launch {
            var ok = false
            try {
                withContext(Dispatchers.IO) {
                    writeSafely(item) { Tagger.writeLyricsOnly(it, text.ifBlank { null }, lrcInFieldFor(item, text), writeSylt = writeSylt) }
                }
                ok = true
                item.version++
                player.onSongChanged(item)
                toast(successMsg)
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.lyricsFailed, e) } finally {
                lyricsBusy = false
                onDone(ok)
            }
        }
    }

    /** LRCLIB lookup (no audio). Returns the LRC text, or null with a message shown. */
    suspend fun fetchSynced(item: SongItem): String? {
        val fields = loadTags(item)
        val info = ir.musictag.core.LyricsConvert.searchInfo(fields, item.current.title, item.current.artist, item.displayName, item.durationMs)
        if (!ir.musictag.core.LyricsConvert.hasSearchNames(info)) { toast(S.lyricsNeedTags); return null }
        lyricsBusy = true
        return try {
            when (val r = withContext(Dispatchers.IO) { ir.musictag.core.Lyrics.fetchSyncedLyrics(info, item.displayName) }) {
                is ir.musictag.core.Lyrics.SyncedFetch.Found -> r.lrc
                ir.musictag.core.Lyrics.SyncedFetch.NotFound -> { toast(S.lyricsNotFound); null }
                ir.musictag.core.Lyrics.SyncedFetch.NetworkError -> { toast(S.networkError); null }
            }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.lyricsFailed, e); null } finally { lyricsBusy = false }
    }

    /** Synced (LRC) version of the lyrics: local promote for mp3 with LRC in USLT, else LRCLIB. */
    suspend fun toLrc(item: SongItem, editorText: String): String? {
        if (ir.musictag.core.Lyrics.isLrc(editorText)) return editorText
        val state = lyricsState(item)
        return when (ir.musictag.core.LyricsConvert.planToLrc(state, item.ext == "mp3")) {
            ir.musictag.core.LyricsConvert.Plan.PromoteLocal, ir.musictag.core.LyricsConvert.Plan.AlreadySynced -> state.editorText
            else -> fetchSynced(item)
        }
    }

    fun toPlain(text: String): String = ir.musictag.core.Lyrics.toPlainLyrics(text)

    /** Persian translation preview; null with a message when nothing to do. */
    suspend fun translate(text: String): String? {
        if (text.isBlank()) { toast(S.translateNoLyrics); return null }
        if (ir.musictag.core.LyricsTranslate.hasTranslation(text)) { toast(S.translateAlready); return null }
        val lines = ir.musictag.core.LyricsTranslate.linesToTranslate(text)
        if (lines.isEmpty()) { toast(S.translateNothing); return null }
        lyricsBusy = true
        try {
            return when (val r = withContext(Dispatchers.IO) { ir.musictag.core.Translator.translate(lines) }) {
                is ir.musictag.core.Translator.Result.Ok -> {
                    val out = ir.musictag.core.LyricsTranslate.apply(text, r.map, translateLayout)
                    if (out == text) { toast(S.translateNothing); null } else out
                }
                ir.musictag.core.Translator.Result.NetworkError -> { toast(S.networkError); null }
                ir.musictag.core.Translator.Result.RateLimited -> { toast(S.translateLimited); null }
                ir.musictag.core.Translator.Result.Blocked -> { toast(S.translateBlocked); null }
                ir.musictag.core.Translator.Result.Failed -> { toast(S.translateFailed); null }
            }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.translateFailed, e); return null } finally { lyricsBusy = false }
    }

    fun removeTranslation(text: String): String? {
        if (!ir.musictag.core.LyricsTranslate.hasTranslation(text)) { toast(S.translateNothing); return null }
        return ir.musictag.core.LyricsTranslate.remove(text).takeIf { it != text }
    }

    /** Saves the Now Playing sync offset into the file (every timestamp moves by -offset). */
    fun saveLyricsOffset(item: SongItem, offsetMs: Int) {
        if (offsetMs == 0) return
        scope.launch {
            val text = lyricsState(item).editorText
            if (!ir.musictag.core.Lyrics.isLrc(text)) { toast(S.offsetPlain); return@launch }
            val shifted = ir.musictag.core.Lyrics.shiftTimestamps(text, -offsetMs)
            writeLyrics(item, shifted, S.offsetSaved) { ok -> if (ok) player.offsetMs = 0 }
        }
    }

    /** After a batch: translate the lyrics of the songs just fixed (setting "Translate lyrics after Fix"). */
    private fun autoTranslateAfterFix(items: List<SongItem>) {
        if (items.isEmpty()) return
        scope.launch {
            var n = 0
            for (item in items) {
                val text = lyricsState(item).editorText
                if (text.isBlank() || ir.musictag.core.LyricsTranslate.hasTranslation(text)) continue
                val lines = ir.musictag.core.LyricsTranslate.linesToTranslate(text)
                if (lines.isEmpty()) continue
                val r = withContext(Dispatchers.IO) { runCatching { ir.musictag.core.Translator.translate(lines) }.getOrNull() }
                if (r !is ir.musictag.core.Translator.Result.Ok) continue
                val out = ir.musictag.core.LyricsTranslate.apply(text, r.map, translateLayout)
                if (out == text) continue
                runCatching {
                    withContext(Dispatchers.IO) { writeSafely(item) { Tagger.writeLyricsOnly(it, out, lrcInFieldFor(item, out), writeSylt = writeSylt) } }
                    item.version++; n++
                }
            }
            if (n > 0) toast(S.autoTranslated.format(n))
        }
    }

    // ---------- library tools ----------
    var toolsBusy by mutableStateOf(false)
    var toolsProgress by mutableStateOf(0 to 0)
    var dupes by mutableStateOf<List<List<SongItem>>?>(null)
    var exactIds by mutableStateOf<Set<Long>>(emptySet())
    var noCover by mutableStateOf<List<SongItem>?>(null)
    var noLyrics by mutableStateOf<List<SongItem>?>(null)
    private var toolsJob: Job? = null

    fun findDuplicates(exact: Boolean) {
        if (toolsBusy) return
        val list = songs.toList()
        toolsBusy = true
        toolsJob = scope.launch {
            try {
                val items = list.map { ir.musictag.core.Duplicates.Item(it.id, it.current.title, it.current.artist, it.durationMs, it.displayName, it.sizeBytes) }
                val stripper = AdStripper(adRules)
                val groups = withContext(Dispatchers.Default) { ir.musictag.core.Duplicates.find(items, stripper) }
                    .map { g -> g.mapNotNull { byId[it.id] } }.toMutableList()
                var ex = emptySet<Long>()
                if (exact) {
                    val shared = items.filter { it.sizeBytes > 0 }.groupBy { it.sizeBytes }.values.filter { it.size > 1 }.sumOf { it.size }
                    var done = 0
                    val eg = withContext(Dispatchers.IO) {
                        ir.musictag.core.Duplicates.exact(items) { item ->
                            done++; val d = done
                            SwingUtilities.invokeLater { toolsProgress = d to shared }
                            byId[item.id]?.let { runCatching { sha256(it.file) }.getOrNull() }
                        }
                    }
                    ex = eg.flatten().map { it.id }.toSet()
                    val known = groups.map { g -> g.map { it.id }.toSet() }
                    for (g in eg) { val ids = g.map { it.id }.toSet(); if (known.none { it.containsAll(ids) }) groups.add(g.mapNotNull { byId[it.id] }) }
                }
                exactIds = ex
                dupes = groups
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { showError(S.toolsFailed, e) } finally { toolsBusy = false }
        }
    }

    fun scanCoversAndLyrics() {
        if (toolsBusy) return
        val list = songs.toList()
        toolsBusy = true
        toolsProgress = 0 to list.size
        toolsJob = scope.launch {
            val nc = ArrayList<SongItem>(); val nl = ArrayList<SongItem>()
            try {
                list.forEachIndexed { i, s ->
                    toolsProgress = i to list.size
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            val ly = Tagger.readLyricsState(s.file)
                            s.hasCover to (ly.hasSynced || ly.plain.isNotBlank())
                        }.getOrNull()
                    }
                    if (r != null) { if (!r.first) nc.add(s); if (!r.second) nl.add(s) }
                }
            } finally {
                noCover = nc; noLyrics = nl
                toolsBusy = false
            }
        }
    }

    fun stopTools() { toolsJob?.cancel() }

    fun moveToTrash(item: SongItem) {
        val ok = runCatching {
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH))
                java.awt.Desktop.getDesktop().moveToTrash(item.file)
            else false
        }.getOrDefault(false)
        if (!ok) { toast(S.trashFailed); return }
        if (player.current?.id == item.id) player.stop()
        player.removeFromQueue(item)
        songs.remove(item); byId.remove(item.id); selected.remove(item.id)
        dupes = dupes?.map { g -> g.filter { it.id != item.id } }?.filter { it.size > 1 }
        noCover = noCover?.filter { it.id != item.id }
        noLyrics = noLyrics?.filter { it.id != item.id }
        if (focused?.id == item.id) focused = null
        toast(S.movedToTrash)
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { inp ->
            val buf = ByteArray(256 * 1024)
            while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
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

    // ---------- player / playlists ----------
    val player = PlayerModel(this)
    val playlists = PlaylistsModel(this)

    fun dispose() {
        stop()
        player.dispose()
        scope.coroutineContext[Job]?.cancel()
    }

    companion object {
        const val APP_VERSION = "1.2.1"
        // Held strongly: java.util.logging keeps loggers weakly, so a level set on a dropped one is lost.
        private val quietTagLogs: java.util.logging.Logger = java.util.logging.Logger.getLogger("org.jaudiotagger")
    }
}

/** A short message for the UI; never blank. */
fun errorText(e: Throwable): String {
    val root = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.last()
    return when {
        e is ir.musictag.core.FormatMismatchException -> S.errFormat.format(e.detected.label, e.ext)
        root is java.net.UnknownHostException || root is java.net.ConnectException ||
            root is java.net.SocketTimeoutException -> S.errNetwork.format(root.message ?: root.javaClass.simpleName)
        root is javax.net.ssl.SSLException -> S.errSsl.format(root.message ?: root.javaClass.simpleName)
        root is java.nio.file.AccessDeniedException || (root is java.io.FileNotFoundException && root.message?.contains("denied", true) == true) ->
            S.errPermission
        e is StackOverflowError || e is OutOfMemoryError -> "Internal error (${e.javaClass.simpleName})"
        else -> {
            val m = e.message?.takeIf { it.isNotBlank() }
            listOfNotNull(e.javaClass.simpleName, m).joinToString(": ")
        }
    }
}
