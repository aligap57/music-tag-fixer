package ir.musictag.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Downsampled, off-main-thread cover thumbnails for the song list.
 * Keyed by path (or uri) + dateModified + size so a tag write refreshes the art.
 */
object CoverThumbs {
    const val SIZE = 256
    private const val MAX_BYTES = 8 * 1024 * 1024

    sealed class Slot {
        data class Image(val bitmap: Bitmap) : Slot()
        data object None : Slot()
    }

    /** Bounded IO so a fast fling does not open dozens of files at once. */
    val io = Dispatchers.IO.limitedParallelism(2)

    private val cache = object : LruCache<String, Slot>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Slot): Int = when (value) {
            is Slot.Image -> value.bitmap.byteCount.coerceAtLeast(1)
            Slot.None -> 1
        }
    }

    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    fun key(song: Song): String {
        val id = song.path?.takeIf { it.isNotBlank() } ?: song.uri.toString()
        return "$id|${song.dateModified}|${song.sizeBytes}"
    }

    fun peek(song: Song): Slot? = synchronized(cache) { cache.get(key(song)) }

    fun put(song: Song, slot: Slot) {
        synchronized(cache) { cache.put(key(song), slot) }
    }

    fun invalidate(song: Song) {
        synchronized(cache) { cache.remove(key(song)) }
        bump()
    }

    fun putImage(song: Song, bitmap: Bitmap) {
        put(song, Slot.Image(bitmap))
        bump()
    }

    /** Blocking; call from [io]. */
    fun load(context: Context, song: Song): Slot {
        peek(song)?.let { return it }
        val slot = runCatching { decode(context, song) }.getOrDefault(Slot.None)
        put(song, slot)
        return slot
    }

    private fun decode(context: Context, song: Song): Slot {
        val bytes = extract(context, song) ?: return Slot.None
        if (bytes.isEmpty()) return Slot.None
        val bmp = AndroidCoverNormalizer.thumbnail(bytes, SIZE) ?: return Slot.None
        return Slot.Image(bmp)
    }

    private fun extract(context: Context, song: Song): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, song.uri)
            retriever.embeddedPicture
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun bump() { _changes.value = _changes.value + 1 }
}
