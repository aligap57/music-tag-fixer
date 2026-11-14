package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import ir.musictag.core.FixMarker
import ir.musictag.core.Tagger
import java.io.File

/**
 * Which songs the app already fixed. The truth is the marker inside each file ([FixMarker]); this caches it keyed by
 * MediaStore id + date_modified (an edited file gets a new date and is read again), so the list is fast.
 */
object FixedMarks {
    /** Marker per MediaStore id, for the UI. Absent = not fixed (or not checked yet). */
    val marks = mutableStateMapOf<Long, FixMarker>()
    private const val PREFS = "fixed_cache"
    private const val NONE = "-"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(song: Song) = "${song.id}:${song.dateModified}"

    fun isFixed(id: Long) = marks.containsKey(id)

    fun appVersion(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
    }.getOrNull() ?: "?"

    /** Called right after we wrote a file. Its date_modified changes with the write, so keep it as "pending" by id. */
    fun markWritten(ctx: Context, id: Long, marker: FixMarker) {
        marks[id] = marker
        prefs(ctx).edit().putString("pending:$id", marker.format()).apply()
    }

    /** Cached answer only (no file access); null = unknown. */
    private fun cached(ctx: Context, song: Song): FixMarker?? {
        val p = prefs(ctx)
        p.getString(key(song), null)?.let { return if (it == NONE) null else FixMarker.parse(it) }
        p.getString("pending:${song.id}", null)?.let { v ->
            p.edit().putString(key(song), v).remove("pending:${song.id}").apply()
            return FixMarker.parse(v)
        }
        throw NoSuchElementException()
    }

    /** Marker of [song]: cache first, else reads the file's tags (slow; call off the main thread). */
    fun lookup(ctx: Context, song: Song): FixMarker? {
        try { return cached(ctx, song) } catch (_: NoSuchElementException) { }
        val m = song.path?.let { path -> runCatching { Tagger.readMarker(File(path)) }.getOrNull() }
        if (song.path != null) prefs(ctx).edit().putString(key(song), m?.format() ?: NONE).apply()
        return m
    }

    /** Fills [marks] for [songs] (cached ones first, then the rest from the files). */
    fun refresh(ctx: Context, songs: List<Song>) {
        val ids = songs.mapTo(HashSet()) { it.id }
        marks.keys.filter { it !in ids }.forEach { marks.remove(it) }
        val unknown = ArrayList<Song>()
        for (s in songs) {
            try { val m = cached(ctx, s); if (m != null) marks[s.id] = m else marks.remove(s.id) }
            catch (_: NoSuchElementException) { unknown.add(s) }
        }
        for (s in unknown) {
            val m = lookup(ctx, s)
            if (m != null) marks[s.id] = m else marks.remove(s.id)
        }
    }
}
