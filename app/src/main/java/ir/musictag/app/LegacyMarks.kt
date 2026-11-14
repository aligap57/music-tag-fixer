package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import ir.musictag.core.FixMarker
import ir.musictag.core.LegacyTrace
import ir.musictag.core.Tagger
import java.io.File

/**
 * Results of the Trace scan: songs that are *probably* fixed by an older version (1.0–1.5, no marker).
 * Only a badge until the user confirms; confirming writes a real marker (type legacy-detected) and from then on
 * the song counts as fixed ([FixedMarks]). Cached by MediaStore id + date_modified like [FixedMarks].
 */
object LegacyMarks {
    /** Probable, unconfirmed, not dismissed; for the UI. */
    val probable = mutableStateMapOf<Long, LegacyTrace.Result>()
    private const val PREFS = "legacy_cache"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(song: Song) = "${song.id}:${song.dateModified}"

    fun isProbable(id: Long) = probable.containsKey(id)

    fun firstInstallMs(ctx: Context): Long = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime
    }.getOrDefault(0L)

    /** Shows cached results only (no file access): called on every reload. */
    fun refresh(ctx: Context, songs: List<Song>) {
        val p = prefs(ctx)
        val ids = HashSet<Long>()
        for (s in songs) {
            if (FixedMarks.isFixed(s.id) || p.getBoolean("dismissed:" + key(s), false)) continue
            val r = LegacyTrace.Result.parse(p.getString(key(s), null)) ?: continue
            if (r.probable) { probable[s.id] = r; ids.add(s.id) }
        }
        probable.keys.filter { it !in ids }.forEach { probable.remove(it) }
    }

    /**
     * Scores every song that has no marker (local tag reads only, no network). [onProgress] gets (done, total);
     * [cancelled] is polled between files. Returns the number of probable songs.
     */
    fun scan(ctx: Context, songs: List<Song>, onProgress: (Int, Int) -> Unit, cancelled: () -> Boolean): Int {
        val installed = firstInstallMs(ctx)
        val p = prefs(ctx)
        val edit = p.edit()
        val todo = songs.filter { !FixedMarks.isFixed(it.id) }
        todo.forEachIndexed { i, s ->
            if (cancelled()) { edit.apply(); return probable.size }
            onProgress(i, todo.size)
            val path = s.path
            val r = if (path == null || !File(path).canRead()) null
                else runCatching { LegacyTrace.analyze(File(path), s.dateModified * 1000, installed) }.getOrNull()
            if (r != null) {
                edit.putString(key(s), r.format())
                // A file that already carries a marker: let FixedMarks pick it up.
                if (r.exclusion == LegacyTrace.Exclusion.HAS_MARKER) FixedMarks.lookup(ctx, s)?.let { FixedMarks.marks[s.id] = it }
            }
            if (r != null && r.probable && !p.getBoolean("dismissed:" + key(s), false)) probable[s.id] = r else probable.remove(s.id)
        }
        edit.apply()
        onProgress(todo.size, todo.size)
        return probable.size
    }

    fun dismiss(ctx: Context, song: Song) {
        prefs(ctx).edit().putBoolean("dismissed:" + key(song), true).apply()
        probable.remove(song.id)
    }

    /** Writes only the MUSICTAGFIXER marker (type legacy-detected) into the file; other tags are untouched. */
    fun confirm(ctx: Context, song: Song) {
        val marker = FixMarker.now(FixedMarks.appVersion(ctx), FixMarker.TYPE_LEGACY, "trace")
        val backup = MusicRepository.copyToCache(ctx, song, "legacy_backup")
        val work = File(backup.parentFile, "legacy_work.${song.extension}")
        try {
            backup.copyTo(work, overwrite = true)
            Tagger.addMarker(work, marker)
            MusicRepository.writeBack(ctx, song, work, backup)
        } finally {
            work.delete(); backup.delete()
        }
        FixedMarks.markWritten(ctx, song.id, marker)
        probable.remove(song.id)
    }
}
