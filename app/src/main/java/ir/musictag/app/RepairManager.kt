package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import ir.musictag.core.AudioFormat
import ir.musictag.core.AudioKind
import ir.musictag.core.FileRepair
import ir.musictag.core.Tagger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * "Repair all": looks at every song's real content and fixes what the old versions could have damaged.
 * Step 1 (scan) only reads. Step 2 (repair) runs in the foreground service, one song at a time through the same
 * checked write path as every other tag write, and keeps a copy of each original it changes until the user says so.
 */
object RepairManager {
    enum class Phase { IDLE, SCANNING, READY, REPAIRING, DONE }

    data class Item(val songId: Long, val name: String)

    data class Report(
        val total: Int = 0,
        val healthy: Int = 0,
        /** AAC stream saved as .mp3 whose start was cut: rebuilt into a clean, playable stream (the cut part is gone). */
        val recovered: List<Item> = emptyList(),
        /** Oversized cover replaced by a normal one. */
        val coverShrunk: List<Item> = emptyList(),
        /** Whole files whose real format differs from the extension: not touched, will not be tag-written. */
        val wrongExtension: List<Item> = emptyList(),
        /** Damaged beyond what can be rebuilt (e.g. M4A with its start cut off): left exactly as they are. */
        val unrecoverable: List<Item> = emptyList(),
        val failed: List<Item> = emptyList(),
        val unreadable: Int = 0,
        val stopped: Boolean = false,
        val backupFiles: Int = 0,
        val backupBytes: Long = 0,
        /** Repaired without keeping the original: "keep originals" was off, or storage was too low for a copy. */
        val notBackedUp: Int = 0,
    ) {
        val repaired get() = recovered.size + coverShrunk.size
    }

    data class Planned(val song: Song, val verdict: FileRepair.Verdict)

    val phase = mutableStateOf(Phase.IDLE)
    val progress = mutableStateOf(0 to 0)
    val currentName = mutableStateOf<String?>(null)
    val report = mutableStateOf<Report?>(null)
    val running get() = phase.value == Phase.SCANNING || phase.value == Phase.REPAIRING

    /** Songs the scan found fixable; the ViewModel asks for write consent, then starts the service. */
    @Volatile var pending: List<Planned> = emptyList()
    var onProgress: ((done: Int, total: Int, name: String?) -> Unit)? = null
    var onFinished: ((Report) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var job: Job? = null
    @Volatile private var scanned = Report()
    @Volatile private var runDir: File? = null

    fun wantsStart() = pending.isNotEmpty() && phase.value == Phase.READY

    fun stop() { job?.cancel() }

    fun reset() { if (!running) { phase.value = Phase.IDLE; report.value = null; pending = emptyList() } }

    private fun backupRoot(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "repair-backup")

    /** (files, bytes) of originals kept by earlier repairs. */
    fun backupInfo(ctx: Context): Pair<Int, Long> {
        val files = backupRoot(ctx).walkTopDown().filter { it.isFile }.toList()
        return files.size to files.sumOf { it.length() }
    }

    fun deleteBackups(ctx: Context) { backupRoot(ctx).deleteRecursively() }

    /** Keep a copy of each changed original (Settings / dialog). Off = deleted right after the verified write. */
    @Volatile var keepBackups: Boolean = true

    /** Free space that must stay on the phone after a kept copy; below it the original is not kept. */
    const val RESERVE_BYTES = 1024L * 1024 * 1024

    const val BACKUP_MAX_AGE_DAYS = 7

    /** Deletes kept originals of repair runs older than [days]; returns the bytes freed. */
    fun deleteOldBackups(ctx: Context, days: Int = BACKUP_MAX_AGE_DAYS, now: Long = System.currentTimeMillis()): Long {
        val cutoff = now - days * 24L * 60 * 60 * 1000
        var freed = 0L
        for (run in backupRoot(ctx).listFiles().orEmpty()) {
            val newest = run.walkTopDown().maxOfOrNull { it.lastModified() } ?: run.lastModified()
            if (newest < cutoff) {
                freed += run.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                run.deleteRecursively()
            }
        }
        return freed
    }

    /** (available, total) bytes of the storage that holds the kept originals. */
    fun freeSpace(ctx: Context): Pair<Long, Long> = try {
        val dir = (ctx.getExternalFilesDir(null) ?: ctx.filesDir)
        val st = android.os.StatFs(dir.path)
        st.availableBytes to st.totalBytes
    } catch (_: Exception) { 0L to 0L }

    /** Less than 15% or 2 GB free. */
    fun isLowStorage(free: Long, total: Long): Boolean =
        total > 0 && (free < total * 0.15 || free < 2L * 1024 * 1024 * 1024)

    // ---- step 1: scan (read-only) ----

    /** Reads the start of every song; no file is changed. Runs on the caller's coroutine. */
    suspend fun scan(ctx: Context, songs: List<Song>) {
        phase.value = Phase.SCANNING
        report.value = null
        pending = emptyList()
        var healthy = 0; var unreadable = 0
        val wrongExt = ArrayList<Item>(); val unrec = ArrayList<Item>()
        val todo = ArrayList<Planned>()
        val list = songs.filter { it.extension in setOf("mp3", "m4a", "mp4", "flac") }.distinctBy { it.id }
        progress.value = 0 to list.size
        try {
            withContext(Dispatchers.IO) {
                for ((i, song) in list.withIndex()) {
                    coroutineContext.ensureActive()
                    currentName.value = song.displayName
                    val plan = try {
                        ctx.contentResolver.openInputStream(song.uri)?.use { FileRepair.classify(it, song.sizeBytes, song.extension) }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                    if (plan == null) unreadable++
                    else when (plan.verdict) {
                        FileRepair.Verdict.UNKNOWN -> healthy++
                        FileRepair.Verdict.HEALTHY ->
                            // Only an mp3 with an oversized (or a second) picture is touched; every other healthy file is left alone.
                            if (song.extension == "mp3" && plan.info.tagLen > 0 && hasBigCover(ctx, song)) todo.add(Planned(song, FileRepair.Verdict.BIG_COVER))
                            else healthy++
                        FileRepair.Verdict.BIG_COVER, FileRepair.Verdict.RECOVERABLE_ADTS -> todo.add(Planned(song, plan.verdict))
                        FileRepair.Verdict.MISMATCH_INTACT -> wrongExt.add(Item(song.id, song.displayName))
                        FileRepair.Verdict.NEEDS_MARKER_CHECK ->
                            if (tagHasMarker(ctx, song, plan.info.tagLen)) unrec.add(Item(song.id, song.displayName)) else healthy++
                    }
                    progress.value = (i + 1) to list.size
                    onProgress?.invoke(i + 1, list.size, song.displayName)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            phase.value = Phase.IDLE; currentName.value = null
            throw e
        }
        currentName.value = null
        scanned = Report(total = list.size, healthy = healthy, wrongExtension = wrongExt, unrecoverable = unrec, unreadable = unreadable)
        pending = todo
        if (todo.isEmpty()) { report.value = scanned; phase.value = Phase.DONE }
        else phase.value = Phase.READY
    }

    private fun hasBigCover(ctx: Context, song: Song): Boolean = try {
        ctx.contentResolver.openInputStream(song.uri)?.use { ir.musictag.core.Id3Cover.inspect(it) }
            ?.let { ir.musictag.core.Id3Cover.needsShrink(it) } ?: false
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { false }

    private fun tagHasMarker(ctx: Context, song: Song, tagLen: Long): Boolean {
        val tmp = File(ctx.cacheDir, "work").apply { mkdirs() }.let { File(it, "scan-${song.id}.bin") }
        return try {
            ctx.contentResolver.openInputStream(song.uri)?.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var left = minOf(tagLen, 12L * 1024 * 1024)
                    while (left > 0) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        out.write(buf, 0, n); left -= n
                    }
                }
            }
            FileRepair.hasMarker(tmp, tagLen)
        } catch (_: Exception) { false } finally { tmp.delete() }
    }

    // ---- step 2: repair ----

    fun start(ctx: Context): Boolean {
        if (!wantsStart()) return false
        val targets = pending
        pending = emptyList()
        val app = ctx.applicationContext
        phase.value = Phase.REPAIRING
        progress.value = 0 to targets.size
        job = scope.launch { run(app, targets) }
        return true
    }

    private suspend fun run(ctx: Context, targets: List<Planned>) {
        val recovered = ArrayList<Item>(); val shrunk = ArrayList<Item>(); val failed = ArrayList<Item>()
        var stopped = false
        var unchanged = 0
        var notBackedUp = 0
        val keep = keepBackups
        val dir = File(backupRoot(ctx), java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())).apply { mkdirs() }
        runDir = dir
        try {
            // A half-written song left by a crash is put back before anything else is touched.
            withContext(Dispatchers.IO) { runCatching { WriteJournal.recover(ctx) } }
            for ((i, p) in targets.withIndex()) {
                coroutineContext.ensureActive()
                currentName.value = p.song.displayName
                progress.value = i to targets.size
                onProgress?.invoke(i, targets.size, p.song.displayName)
                val item = Item(p.song.id, p.song.displayName)
                try {
                    val outcome = withContext(Dispatchers.IO) { repairOne(ctx, p, if (keep) dir else null) { notBackedUp++ } }
                    when (outcome) {
                        Outcome.RECOVERED -> recovered.add(item)
                        Outcome.SHRUNK -> shrunk.add(item)
                        Outcome.NOTHING -> unchanged++
                    }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.w("MusicTagFixer", "repair ${p.song.displayName}: $e")
                    failed.add(item)
                }
                progress.value = (i + 1) to targets.size
                onProgress?.invoke(i + 1, targets.size, p.song.displayName)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            stopped = true
        } finally {
            withContext(NonCancellable) {
                RescanQueue.flushNow()
                val files = dir.walkTopDown().filter { it.isFile }.toList()
                if (files.isEmpty()) dir.delete()
                val all = backupInfo(ctx)
                val r = scanned.copy(healthy = scanned.healthy + unchanged, recovered = recovered, coverShrunk = shrunk, failed = failed, stopped = stopped,
                    backupFiles = all.first, backupBytes = all.second, notBackedUp = notBackedUp)
                report.value = r
                currentName.value = null
                phase.value = Phase.DONE
                job = null
                onFinished?.invoke(r)
            }
        }
    }

    private enum class Outcome { RECOVERED, SHRUNK, NOTHING }

    private fun repairOne(ctx: Context, p: Planned, dir: File?, onNotKept: () -> Unit): Outcome {
        val song = p.song
        val original = MusicRepository.copyToCache(ctx, song, "repair")
        val work = MusicRepository.workFor(original)
        try {
            // Re-check on the copy actually being worked on (the file may have changed since the scan).
            val plan = FileRepair.classify(original, song.extension)
            when (p.verdict) {
                FileRepair.Verdict.RECOVERABLE_ADTS -> {
                    if (plan.verdict != FileRepair.Verdict.RECOVERABLE_ADTS) return Outcome.NOTHING
                    FileRepair.rebuildAdts(original, work)
                    if (!keepOriginal(ctx, original, song, dir)) onNotKept()
                    MusicRepository.writeBack(ctx, song, work, original, allowFormatChange = true)
                    return Outcome.RECOVERED
                }
                FileRepair.Verdict.BIG_COVER -> {
                    original.copyTo(work, overwrite = true)
                    if (!Tagger.shrinkCover(work, AndroidCoverNormalizer)) return Outcome.NOTHING
                    if (!keepOriginal(ctx, original, song, dir)) onNotKept()
                    MusicRepository.writeBack(ctx, song, work, original)
                    return Outcome.SHRUNK
                }
                else -> return Outcome.NOTHING
            }
        } finally {
            work.delete(); original.delete()
        }
    }

    /** Keeps a copy of [original] in [dir] when wanted and there is room; false = not kept. */
    private fun keepOriginal(ctx: Context, original: File, song: Song, dir: File?): Boolean {
        if (dir == null) return false
        if (freeSpace(ctx).first - original.length() < RESERVE_BYTES) return false
        dir.mkdirs()
        val keep = File(dir, "${song.id}_${song.displayName.replace('/', '_')}")
        original.copyTo(keep, overwrite = true)
        if (keep.length() != original.length()) throw java.io.IOException("backup copy is incomplete")
        return true
    }
}
