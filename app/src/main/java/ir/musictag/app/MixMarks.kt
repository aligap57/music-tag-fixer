package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf

/**
 * Long files that got no Shazam match in their 2 samples ("Probably podcast/mix"), kept across restarts
 * (prefs "mix_marks": id -> date_modified) until fixed / full-scanned or the file changes.
 */
object MixMarks {
    val marks = mutableStateMapOf<Long, Long>()
    private const val PREFS = "mix_marks"
    @Volatile private var loaded = false
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) = synchronized(this) {
        if (loaded) return@synchronized
        loaded = true
        for ((k, v) in prefs(ctx).all) { val id = k.toLongOrNull() ?: continue; marks[id] = (v as? Long) ?: 0L }
    }

    fun has(id: Long) = marks.containsKey(id)

    fun mark(ctx: Context, song: Song) { marks[song.id] = song.dateModified; prefs(ctx).edit().putLong(song.id.toString(), song.dateModified).apply() }

    fun clear(ctx: Context, id: Long) { if (marks.remove(id) != null) prefs(ctx).edit().remove(id.toString()).apply() }

    /** Drops marks of songs that are gone or changed since. */
    fun prune(ctx: Context, songs: List<Song>) {
        val byId = songs.associateBy { it.id }
        for ((id, dm) in marks.toMap()) { val s = byId[id]; if (s == null || (dm != 0L && s.dateModified != 0L && s.dateModified != dm)) clear(ctx, id) }
    }
}
