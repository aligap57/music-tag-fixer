package ir.musictag.app

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject

/**
 * Songs longer than 15 minutes that were skipped because full scan was off ("Check it").
 * Survives restarts (prefs "check_it_marks"). Keyed by MediaStore id, with path + size so the
 * mark can follow the file if the id changes. Cleared when tags are written or the user removes it.
 */
data class CheckItRec(val id: Long, val dateModified: Long, val path: String?, val sizeBytes: Long) {
    fun toJson(): String = JSONObject()
        .put("dateModified", dateModified)
        .put("path", path ?: "")
        .put("size", sizeBytes)
        .toString()

    companion object {
        fun parse(id: Long, raw: String): CheckItRec? = runCatching {
            val o = JSONObject(raw)
            CheckItRec(id, o.optLong("dateModified"), o.optString("path").ifBlank { null }, o.optLong("size"))
        }.getOrNull()
    }
}

/** Pure matching / prune logic, unit-tested without Android. */
object CheckItLogic {
    data class Item(val id: Long, val path: String?, val sizeBytes: Long, val dateModified: Long)

    fun fingerprint(path: String?, sizeBytes: Long): String? =
        path?.takeIf { it.isNotBlank() }?.let { "$it|$sizeBytes" }

    fun has(marks: Map<Long, CheckItRec>, id: Long, path: String? = null, sizeBytes: Long = 0L): Boolean {
        if (marks.containsKey(id)) return true
        val fp = fingerprint(path, sizeBytes) ?: return false
        return marks.values.any { fingerprint(it.path, it.sizeBytes) == fp }
    }

    fun prune(marks: Map<Long, CheckItRec>, songs: List<Item>): Map<Long, CheckItRec> {
        val byId = songs.associateBy { it.id }
        val byFp = LinkedHashMap<String, Item>()
        for (s in songs) fingerprint(s.path, s.sizeBytes)?.let { byFp.putIfAbsent(it, s) }
        val out = LinkedHashMap<Long, CheckItRec>()
        for (rec in marks.values) {
            val s = byId[rec.id] ?: fingerprint(rec.path, rec.sizeBytes)?.let { byFp[it] } ?: continue
            if (s.id in out) continue
            out[s.id] = CheckItRec(s.id, s.dateModified, s.path, s.sizeBytes)
        }
        return out
    }
}

object CheckItMarks {
    val marks = mutableStateMapOf<Long, CheckItRec>()
    private const val PREFS = "check_it_marks"
    @Volatile private var loaded = false
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context) = synchronized(this) {
        if (loaded) return@synchronized
        loaded = true
        for ((k, v) in prefs(ctx).all) {
            val id = k.toLongOrNull() ?: continue
            val rec = (v as? String)?.let { CheckItRec.parse(id, it) } ?: continue
            marks[id] = rec
        }
    }

    fun has(id: Long) = marks.containsKey(id)
    fun has(song: Song) = CheckItLogic.has(marks, song.id, song.path, song.sizeBytes)

    fun mark(ctx: Context, song: Song) {
        val rec = CheckItRec(song.id, song.dateModified, song.path, song.sizeBytes)
        val fp = CheckItLogic.fingerprint(song.path, song.sizeBytes)
        if (fp != null) {
            marks.entries.filter { it.key != song.id && CheckItLogic.fingerprint(it.value.path, it.value.sizeBytes) == fp }
                .forEach { stale -> marks.remove(stale.key); prefs(ctx).edit().remove(stale.key.toString()).apply() }
        }
        marks[song.id] = rec
        prefs(ctx).edit().putString(song.id.toString(), rec.toJson()).apply()
    }

    fun clear(ctx: Context, id: Long) {
        if (marks.remove(id) != null) prefs(ctx).edit().remove(id.toString()).apply()
    }

    fun prune(ctx: Context, songs: List<Song>) {
        val next = CheckItLogic.prune(marks.toMap(), songs.map { CheckItLogic.Item(it.id, it.path, it.sizeBytes, it.dateModified) })
        if (next == marks.toMap()) return
        marks.clear(); marks.putAll(next)
        val e = prefs(ctx).edit().clear()
        for ((id, rec) in marks) e.putString(id.toString(), rec.toJson())
        e.apply()
    }
}
