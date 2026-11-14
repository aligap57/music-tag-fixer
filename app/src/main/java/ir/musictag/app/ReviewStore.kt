package ir.musictag.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.mutableStateMapOf
import ir.musictag.core.TrackInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Songs held back by the sanity check ("Needs review"): the file's current tags and up to 3 proposals, kept until
 * the user accepts or rejects (survives rotation and app restarts). Covers are stored as files under
 * filesDir/review; the rest in SharedPreferences "review_store" (one JSON per MediaStore id).
 */
object ReviewStore {
    data class Entry(
        val songId: Long,
        /** File's DATE_MODIFIED when the proposal was made: a file changed since then drops the entry. */
        val dateModified: Long,
        val reason: String,
        val current: TrackInfo,
        val candidates: List<TrackInfo>,
    )

    val entries = mutableStateMapOf<Long, Entry>()
    private const val PREFS = "review_store"
    @Volatile private var loaded = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "review").apply { mkdirs() }
    private fun coverFile(ctx: Context, id: Long, which: String) = File(dir(ctx), "${id}_$which.img")

    fun has(id: Long) = entries.containsKey(id)

    fun load(ctx: Context) = synchronized(this) {
        if (loaded) return@synchronized
        loaded = true
        for ((k, v) in prefs(ctx).all) {
            val id = k.toLongOrNull() ?: continue
            runCatching {
                val o = JSONObject(v as String)
                val arr = o.getJSONArray("candidates")
                entries[id] = Entry(id, o.optLong("dateModified"), o.optString("reason"),
                    TrackInfo.fromJson(o.getJSONObject("current")), (0 until arr.length()).map { TrackInfo.fromJson(arr.getJSONObject(it)) })
            }
        }
    }

    /** Drops entries of songs that no longer exist or were changed by something else since. */
    fun prune(ctx: Context, songs: List<Song>) {
        val byId = songs.associateBy { it.id }
        for (e in entries.values.toList()) {
            val s = byId[e.songId]
            if (s == null || (e.dateModified != 0L && s.dateModified != 0L && s.dateModified != e.dateModified)) remove(ctx, e.songId)
        }
    }

    /** Saves a proposal; candidates' cover bytes go to files (and are released from memory). */
    fun put(ctx: Context, song: Song, reason: String, current: TrackInfo, candidates: List<TrackInfo>) {
        remove(ctx, song.id)
        current.coverData?.let { runCatching { coverFile(ctx, song.id, "cur").writeBytes(it) } }
        candidates.forEachIndexed { i, c -> c.coverData?.let { runCatching { coverFile(ctx, song.id, "$i").writeBytes(it) } } }
        val o = JSONObject().put("dateModified", song.dateModified).put("reason", reason).put("current", current.toJson())
            .put("candidates", JSONArray().apply { candidates.forEach { put(it.toJson()) } })
        prefs(ctx).edit().putString(song.id.toString(), o.toString()).apply()
        val light = candidates.map { it.copy(coverData = null) }
        entries[song.id] = Entry(song.id, song.dateModified, reason, current.copy(coverData = null), light)
    }

    fun remove(ctx: Context, id: Long) {
        entries.remove(id)
        prefs(ctx).edit().remove(id.toString()).apply()
        dir(ctx).listFiles()?.filter { it.name.startsWith("${id}_") }?.forEach { it.delete() }
    }

    /** Cover bytes of candidate [index] ("cur" for the current one) or null. */
    fun cover(ctx: Context, id: Long, index: Int?): ByteArray? =
        coverFile(ctx, id, index?.toString() ?: "cur").takeIf { it.exists() }?.let { runCatching { it.readBytes() }.getOrNull() }

    fun thumb(ctx: Context, id: Long, index: Int?): Bitmap? = cover(ctx, id, index)?.let {
        runCatching { AndroidCoverNormalizer.thumbnail(it) ?: BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
    }
}
