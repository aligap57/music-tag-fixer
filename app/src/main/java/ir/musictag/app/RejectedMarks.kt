package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject

/**
 * A song the user rejected in "Needs review". Survives restarts (prefs "rejected_marks").
 * Keyed by MediaStore id, with path + size so the mark can follow the file if the id changes.
 * Cleared when tags are written, a new review proposal is stored, or the user removes the mark.
 */
data class RejectedRec(val id: Long, val dateModified: Long, val path: String?, val sizeBytes: Long) {
    fun toJson(): String = JSONObject()
        .put("dateModified", dateModified)
        .put("path", path ?: "")
        .put("size", sizeBytes)
        .toString()

    companion object {
        fun parse(id: Long, raw: String): RejectedRec? = runCatching {
            val o = JSONObject(raw)
            RejectedRec(id, o.optLong("dateModified"), o.optString("path").ifBlank { null }, o.optLong("size"))
        }.getOrNull()
    }
}

/** Pure matching / prune logic, unit-tested without Android. */
object RejectedLogic {
    data class Item(val id: Long, val path: String?, val sizeBytes: Long, val dateModified: Long)

    fun fingerprint(path: String?, sizeBytes: Long): String? =
        path?.takeIf { it.isNotBlank() }?.let { "$it|$sizeBytes" }

    fun has(marks: Map<Long, RejectedRec>, id: Long, path: String? = null, sizeBytes: Long = 0L): Boolean {
        if (marks.containsKey(id)) return true
        val fp = fingerprint(path, sizeBytes) ?: return false
        return marks.values.any { fingerprint(it.path, it.sizeBytes) == fp }
    }

    /**
     * Drops marks of songs that are gone. If the MediaStore id changed but the same path+size is still
     * in the library, the mark moves to the new id (and current metadata is stored).
     */
    fun prune(marks: Map<Long, RejectedRec>, songs: List<Item>): Map<Long, RejectedRec> {
        val byId = songs.associateBy { it.id }
        val byFp = LinkedHashMap<String, Item>()
        for (s in songs) fingerprint(s.path, s.sizeBytes)?.let { byFp.putIfAbsent(it, s) }
        val out = LinkedHashMap<Long, RejectedRec>()
        for (rec in marks.values) {
            val s = byId[rec.id] ?: fingerprint(rec.path, rec.sizeBytes)?.let { byFp[it] } ?: continue
            if (s.id in out) continue
            out[s.id] = RejectedRec(s.id, s.dateModified, s.path, s.sizeBytes)
        }
        return out
    }
}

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
