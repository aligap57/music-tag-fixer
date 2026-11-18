package ir.musictag.app

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Handler
import android.os.Looper
import ir.musictag.core.AudioPayload
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock

/** One tag write at a time, whoever asks: the batch, a manual edit, a lyrics job or the repair tool. */
object WriteLock {
    val lock = ReentrantLock(true)
    inline fun <T> hold(block: () -> T): T { lock.lock(); try { return block() } finally { lock.unlock() } }
}

/** The song file could not be written and could not be put back either; the original is kept in [rescuePath]. */
class RestoreFailedException(val rescuePath: String?, cause: Throwable?) :
    IOException("نوشتن فایل نیمه‌کاره ماند و بازگرداندنش هم نشد؛ نسخه‌ی اصلی در برنامه نگه داشته شد.", cause)

/**
 * A small record on disk while a song file is being overwritten. If the process dies in the middle (the file is cut
 * to zero before the new bytes go in), the next start finds the record and puts the original back.
 */
object WriteJournal {
    data class Entry(
        val id: String, val songId: Long, val uri: String, val name: String, val backup: String,
        val newSize: Long, val newCrc: Long, val oldSize: Long, val oldCrc: Long,
    )

    private fun dir(ctx: Context) = File(ctx.filesDir, "journal").apply { mkdirs() }
    private fun rescueDir(ctx: Context) = File(ctx.filesDir, "rescue").apply { mkdirs() }

    fun begin(ctx: Context, song: Song, backup: File, newFp: AudioPayload.Fp, oldFp: AudioPayload.Fp): Entry {
        val e = Entry("${song.id}-${System.currentTimeMillis()}", song.id, song.uri.toString(), song.displayName,
            backup.absolutePath, newFp.size, newFp.crc, oldFp.size, oldFp.crc)
        save(ctx, e)
        return e
    }

    private fun save(ctx: Context, e: Entry) {
        val o = JSONObject().put("songId", e.songId).put("uri", e.uri).put("name", e.name).put("backup", e.backup)
            .put("newSize", e.newSize).put("newCrc", e.newCrc).put("oldSize", e.oldSize).put("oldCrc", e.oldCrc)
        val f = File(dir(ctx), e.id + ".json")
        val tmp = File(dir(ctx), e.id + ".tmp")
        FileOutputStream(tmp).use { it.write(o.toString().toByteArray()); it.fd.sync() }
        tmp.renameTo(f)
    }

    fun finish(ctx: Context, e: Entry) { File(dir(ctx), e.id + ".json").delete() }

    /** Keeps [backup] for good (the restore failed): copies it to private storage and points the record at it. */
    fun keepRescue(ctx: Context, e: Entry, backup: File): String? = try {
        val dst = File(rescueDir(ctx), e.id + "-" + e.name.replace('/', '_'))
        backup.copyTo(dst, overwrite = true)
        save(ctx, e.copy(backup = dst.absolutePath))
        dst.absolutePath
    } catch (_: Exception) { null }

    fun entries(ctx: Context): List<Entry> = dir(ctx).listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f ->
        try {
            val o = JSONObject(f.readText())
            Entry(f.nameWithoutExtension, o.getLong("songId"), o.getString("uri"), o.optString("name"), o.getString("backup"),
                o.getLong("newSize"), o.getLong("newCrc"), o.getLong("oldSize"), o.getLong("oldCrc"))
        } catch (_: Exception) { f.delete(); null }
    }

    /** Backup files that records still point to (the work-folder cleanup must keep them). */
    fun protectedPaths(ctx: Context): Set<String> = entries(ctx).map { it.backup }.toSet()

    data class Recovery(val restored: Int, val completed: Int, val needsConsent: List<Entry>, val lost: Int)

    /** Resolves every leftover record: complete write, untouched file, or a half-written file that is put back. */
    fun recover(ctx: Context): Recovery {
        var restored = 0; var completed = 0; var lost = 0
        val consent = ArrayList<Entry>()
        for (e in entries(ctx)) {
            val uri = Uri.parse(e.uri)
            val current = try { ctx.contentResolver.openInputStream(uri)?.use { AudioPayload.whole(it) } } catch (_: Exception) { null }
            if (current == null) { finish(ctx, e); File(e.backup).delete(); lost++; continue } // the song is gone
            val now = current.size to current.crc
            if (now == (e.newSize to e.newCrc)) { finish(ctx, e); File(e.backup).delete(); completed++; continue }
            if (now == (e.oldSize to e.oldCrc)) { finish(ctx, e); File(e.backup).delete(); continue }
            val backup = File(e.backup)
            if (!backup.exists() || AudioPayload.whole(backup).let { it.size != e.oldSize || it.crc != e.oldCrc }) { lost++; finish(ctx, e); continue }
            try {
                val check = WriteLock.hold {
                    MusicRepository.overwrite(ctx, uri, null, backup)
                    ctx.contentResolver.openInputStream(uri)?.use { AudioPayload.whole(it) }
                }
                if (check != null && check.size == e.oldSize && check.crc == e.oldCrc) {
                    finish(ctx, e); backup.delete(); restored++
                } else consent.add(e)
            } catch (_: SecurityException) { consent.add(e) } catch (_: Exception) { consent.add(e) }
        }
        return Recovery(restored, completed, consent, lost)
    }

    /** Removes work files nobody uses: older than two hours and not needed by a record. */
    fun cleanWorkDir(ctx: Context) {
        val keep = protectedPaths(ctx)
        val cutoff = System.currentTimeMillis() - 2 * 60 * 60 * 1000
        File(ctx.cacheDir, "work").listFiles().orEmpty().forEach {
            if (it.absolutePath !in keep && it.lastModified() < cutoff) it.delete()
        }
    }
}

/**
 * MediaStore rescans are collected and sent as one call a moment after the last write: a batch of hundreds of
 * songs no longer fires hundreds of separate scans at the media provider.
 */
object RescanQueue {
    private val handler = Handler(Looper.getMainLooper())
    private val pending = LinkedHashMap<String, String?>()
    private var first = 0L
    private var appCtx: Context? = null
    private const val QUIET_MS = 2500L
    private const val MAX_WAIT_MS = 15_000L
    private val flushRunnable = Runnable { flushNow() }

    fun add(ctx: Context, path: String, mime: String?) {
        synchronized(pending) {
            appCtx = ctx.applicationContext
            if (pending.isEmpty()) first = System.currentTimeMillis()
            pending[path] = mime
        }
        val waited = System.currentTimeMillis() - first
        handler.removeCallbacks(flushRunnable)
        handler.postDelayed(flushRunnable, if (waited >= MAX_WAIT_MS) 0 else minOf(QUIET_MS, MAX_WAIT_MS - waited))
    }

    fun flushNow() {
        val (ctx, items) = synchronized(pending) {
            val c = appCtx ?: return
            val copy = LinkedHashMap(pending)
            pending.clear()
            c to copy
        }
        handler.removeCallbacks(flushRunnable)
        for (chunk in items.entries.chunked(100)) {
            try {
                MediaScannerConnection.scanFile(ctx, chunk.map { it.key }.toTypedArray(), chunk.map { it.value }.toTypedArray(), null)
            } catch (_: Exception) { }
        }
    }
}
