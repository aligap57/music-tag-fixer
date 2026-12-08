package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import ir.musictag.core.RejectedLogic
import ir.musictag.core.RejectedRec

object RejectedMarks {
    val marks = mutableStateMapOf<Long, RejectedRec>()
    private const val PREFS = "rejected_marks"
    @Volatile private var loaded = false
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) = synchronized(this) {
        if (loaded) return@synchronized
        loaded = true
        for ((k, v) in prefs(ctx).all) {
            val id = k.toLongOrNull() ?: continue
            val rec = (v as? String)?.let { RejectedRec.parse(id, it) } ?: continue
            marks[id] = rec
        }
    }

    fun has(id: Long) = marks.containsKey(id)
    fun has(song: Song) = RejectedLogic.has(marks, song.id, song.path, song.sizeBytes)

    fun mark(ctx: Context, song: Song) {
        val rec = RejectedRec(song.id, song.dateModified, song.path, song.sizeBytes)
        // Drop a stale record that pointed at this file under an old MediaStore id.
        val fp = RejectedLogic.fingerprint(song.path, song.sizeBytes)
        if (fp != null) {
            marks.entries.filter { it.key != song.id && RejectedLogic.fingerprint(it.value.path, it.value.sizeBytes) == fp }
                .forEach { stale -> marks.remove(stale.key); prefs(ctx).edit().remove(stale.key.toString()).apply() }
        }
        marks[song.id] = rec
        prefs(ctx).edit().putString(song.id.toString(), rec.toJson()).apply()
    }

    fun clear(ctx: Context, id: Long) {
        if (marks.remove(id) != null) prefs(ctx).edit().remove(id.toString()).apply()
    }

    /** Drops marks of songs that are gone; rematches path+size onto a new MediaStore id. */
    fun prune(ctx: Context, songs: List<Song>) {
        val next = RejectedLogic.prune(marks.toMap(), songs.map { RejectedLogic.Item(it.id, it.path, it.sizeBytes, it.dateModified) })
        if (next == marks.toMap()) return
        marks.clear(); marks.putAll(next)
        val e = prefs(ctx).edit().clear()
        for ((id, rec) in marks) e.putString(id.toString(), rec.toJson())
        e.apply()
    }
}
