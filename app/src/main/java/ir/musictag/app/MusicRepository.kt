package ir.musictag.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import ir.musictag.core.CoverNormalizer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

data class Song(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val sizeBytes: Long,
    val path: String?,
    val mime: String?,
    /** MediaStore DATE_MODIFIED (seconds); changes when the file is edited. */
    val dateModified: Long = 0,
) {
    val extension: String get() = displayName.substringAfterLast('.', "").lowercase()
    val missingInfo: Boolean
        get() = artist.isNullOrBlank() || artist == "<unknown>" || title.isNullOrBlank() ||
            title == displayName.substringBeforeLast('.')
}

object MusicRepository {
    private val supported = setOf("mp3", "m4a", "mp4", "flac")

    private val soundDirs = listOf("/ringtones/", "/notifications/", "/alarms/", "/recordings/", "/call/", "/podcasts/", "/audiobooks/")
    const val MIN_SONG_MS = 45_000L

    /** True for system sounds and recordings by path: Ringtones/, Notifications/, Alarms/ … */
    fun isSoundPath(path: String?): Boolean {
        val p = path?.lowercase()?.replace('\\', '/') ?: return false
        return soundDirs.any { p.contains(it) }
    }

    /**
     * Lists music files. Unless [includeSounds], ringtones, notification sounds, alarms, podcasts, audiobooks,
     * recordings and files shorter than 45 s are left out (MediaStore flags + folder names + duration).
     */
    fun load(context: Context, includeSounds: Boolean = Settings(context).showSounds): List<Song> {
        val collection = if (Build.VERSION.SDK_INT >= 29)
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val songs = ArrayList<Song>()
        var selection: String? = null
        if (!includeSounds) {
            val parts = mutableListOf(
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                "${MediaStore.Audio.Media.IS_RINGTONE} = 0",
                "${MediaStore.Audio.Media.IS_NOTIFICATION} = 0",
                "${MediaStore.Audio.Media.IS_ALARM} = 0",
                "${MediaStore.Audio.Media.IS_PODCAST} = 0",
            )
            if (Build.VERSION.SDK_INT >= 29) parts.add("${MediaStore.Audio.Media.IS_AUDIOBOOK} = 0")
            if (Build.VERSION.SDK_INT >= 31) parts.add("${MediaStore.Audio.Media.IS_RECORDING} = 0")
            selection = parts.joinToString(" AND ")
        }
        context.contentResolver.query(collection, projection, selection, null,
            MediaStore.Audio.Media.DATE_ADDED + " DESC")?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val iTitle = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val iArtist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val iAlbum = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val iDur = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val iSize = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val iData = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            val iMime = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val iMod = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext !in supported) continue
                val id = c.getLong(iId)
                if (!includeSounds) {
                    if (isSoundPath(c.getString(iData))) continue
                    val d = c.getLong(iDur)
                    if (d in 1 until MIN_SONG_MS) continue
                }
                songs.add(Song(
                    id, ContentUris.withAppendedId(collection, id), name, c.getString(iTitle), c.getString(iArtist),
                    c.getString(iAlbum), c.getLong(iDur), c.getLong(iSize), c.getString(iData), c.getString(iMime), c.getLong(iMod),
                ))
            }
        }
        return songs
    }

    private val nonce = java.util.concurrent.atomic.AtomicLong()

    /** Copies the song into a private working file with a name nobody else uses (song id + counter). */
    fun copyToCache(context: Context, requested: Song, name: String): File {
        val song = FixRename.latest(requested)
        val dir = File(context.cacheDir, "work").apply { mkdirs() }
        val f = File(dir, "$name-${song.id}-${nonce.incrementAndGet()}.${song.extension}")
        context.contentResolver.openInputStream(song.uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    /**
     * Copies just the start of the song, enough to read its tags: for an mp3 the ID3 tag plus some audio, for
     * other formats the whole file. Saves reading and copying whole songs only to look at their tags.
     */
    fun copyHeadToCache(context: Context, song: Song, name: String): File {
        if (song.extension != "mp3") return copyToCache(context, song, name)
        val dir = File(context.cacheDir, "work").apply { mkdirs() }
        val f = File(dir, "$name-${song.id}-${nonce.incrementAndGet()}.${song.extension}")
        val tagLen = context.contentResolver.openInputStream(song.uri)!!.use { ir.musictag.core.AudioFormat.detect(it, song.sizeBytes).tagLen }
        val want = tagLen + 192 * 1024
        context.contentResolver.openInputStream(song.uri)!!.use { input ->
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var left = want
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    out.write(buf, 0, n)
                    left -= n
                }
            }
        }
        return f
    }

    /** The tagged-copy name that belongs to [backup] (same song, same extension, never shared with another job). */
    fun workFor(backup: File): File = File(backup.parentFile, "w-" + backup.name)

    /**
     * Refuses a song whose real content does not match its extension, before any network or copy work is spent
     * on it: tag writers choose their code from the extension and would cut the start off an M4A/AAC named ".mp3".
     */
    fun checkWritable(context: Context, song: Song) {
        val kind = context.contentResolver.openInputStream(song.uri)!!.use { ir.musictag.core.AudioFormat.detect(it, song.sizeBytes) }
        val expected = ir.musictag.core.AudioFormat.expectedKind(song.extension)
        if (expected == null || kind.kind != expected) throw ir.musictag.core.FormatMismatchException(song.extension, kind.kind, expected)
    }

    /** Writes [src] over the song, cut to size first; flushed to storage before returning. */
    fun overwrite(context: Context, uri: Uri, legacyFile: File?, src: File) {
        if (legacyFile != null && Build.VERSION.SDK_INT <= 29 && legacyFile.canWrite()) {
            java.io.FileOutputStream(legacyFile).use { out ->
                src.inputStream().use { it.copyTo(out) }
                out.flush()
                try { out.fd.sync() } catch (_: Exception) { }
            }
            return
        }
        val pfd = context.contentResolver.openFileDescriptor(uri, "wt") ?: throw IllegalStateException("cannot open output")
        pfd.use {
            java.io.FileOutputStream(it.fileDescriptor).use { out ->
                src.inputStream().use { input -> input.copyTo(out) }
                out.flush()
                try { out.fd.sync() } catch (_: Exception) { } // not every provider can sync
            }
        }
    }

    private fun readBack(context: Context, uri: Uri) =
        context.contentResolver.openInputStream(uri)?.use { ir.musictag.core.AudioPayload.whole(it) }

    /**
     * Overwrites the original with [tagged]. Everything that can go wrong is checked: before touching the song
     * ([tagged] must have the same format and the same audio bytes as [backup]) and after (the song is read back
     * and must equal [tagged]). On any failure the original is put back from [backup] and read back again; if even
     * that fails the backup is kept in private storage and a record remains so the next start can finish the job.
     * [allowFormatChange]: repair of a damaged file, which keeps its format but may not match its extension.
     */
    fun writeBack(context: Context, requested: Song, tagged: File, backup: File, allowFormatChange: Boolean = false) {
        WriteLock.hold {
            val song = FixRename.latest(requested)
            if (allowFormatChange) {
                val a = ir.musictag.core.AudioFormat.detect(backup)
                val b = ir.musictag.core.AudioFormat.detect(tagged)
                if (a.kind != b.kind) throw ir.musictag.core.AudioChangedException("format changed ${a.kind} -> ${b.kind}")
                val pa = ir.musictag.core.AudioPayload.of(backup, a)
                if (pa == null || pa != ir.musictag.core.AudioPayload.of(tagged, b)) throw ir.musictag.core.AudioChangedException("audio bytes differ")
            } else {
                ir.musictag.core.WriteGuard.checkWritten(backup, tagged, song.extension)
            }
            val newFp = ir.musictag.core.AudioPayload.whole(tagged)
            val oldFp = ir.musictag.core.AudioPayload.whole(backup)
            val legacyFile = song.path?.let { File(it) }
            // If this song is playing, switch the player to a cache snapshot first so
            // truncating the original ("wt") cannot cut off the decoder mid-track.
            Playback.prepareWrite(context, song)
            try {
                val journal = WriteJournal.begin(context, song, backup, newFp, oldFp)
                try {
                    overwrite(context, song.uri, legacyFile, tagged)
                    val check = readBack(context, song.uri)
                    if (check != newFp) throw IOException("the written song did not read back as written ($check)")
                } catch (e: Exception) {
                    if (e is SecurityException) { WriteJournal.finish(context, journal); throw e } // nothing was opened or cut
                    restore(context, song, legacyFile, backup, oldFp, journal, e) // throws RestoreFailedException if it cannot
                    WriteJournal.finish(context, journal)
                    throw e
                }
                WriteJournal.finish(context, journal)
                rescan(context, song)
                CoverThumbs.invalidate(song)
            } finally {
                Playback.afterWrite(context, song)
            }
        }
    }

    private fun restore(context: Context, song: Song, legacyFile: File?, backup: File, oldFp: ir.musictag.core.AudioPayload.Fp,
                        journal: WriteJournal.Entry, cause: Throwable) {
        var lastError: Throwable? = null
        repeat(3) { attempt ->
            try {
                overwrite(context, song.uri, legacyFile, backup)
                if (readBack(context, song.uri) == oldFp) return
                lastError = IOException("restored file does not read back")
            } catch (e: Exception) { lastError = e }
            try { Thread.sleep(300L * (attempt + 1)) } catch (_: InterruptedException) { }
        }
        val rescue = WriteJournal.keepRescue(context, journal, backup)
        throw RestoreFailedException(rescue, lastError ?: cause)
    }

    /** MediaStore is told about the change now; the file scan is batched (see [RescanQueue]). */
    fun rescan(context: Context, song: Song) {
        val path = song.path
        if (path != null) RescanQueue.add(context, path, song.mime)
        context.contentResolver.notifyChange(song.uri, null)
    }
}

/**
 * Keeps an embedded cover small: a JPEG/PNG of at most [ir.musictag.core.CoverPolicy.MAX_SIDE] px and
 * [ir.musictag.core.CoverPolicy.MAX_BYTES] stays as it is, anything else is re-encoded as a JPEG within those limits.
 * Huge covers made some players run out of memory while decoding the tag.
 */
object AndroidCoverNormalizer : CoverNormalizer {
    override fun normalize(data: ByteArray): Pair<ByteArray, String>? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        if (opts.outWidth <= 0) return null
        val mime = opts.outMimeType
        if (ir.musictag.core.CoverPolicy.fits(data)) return data to ir.musictag.core.ImageInfo.of(data).mime!!
        var sample = 1
        val target = ir.musictag.core.CoverPolicy.MAX_SIDE
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= target) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        var side = minOf(target, maxOf(decoded.width, decoded.height))
        while (side >= 300) {
            val scale = side.toFloat() / maxOf(decoded.width, decoded.height)
            val w = maxOf(1, (decoded.width * scale).toInt())
            val h = maxOf(1, (decoded.height * scale).toInt())
            // JPEG has no transparency: paint on white so transparent PNG covers do not turn black.
            val flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(flat).apply {
                drawColor(android.graphics.Color.WHITE)
                drawBitmap(decoded, null, android.graphics.Rect(0, 0, w, h), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            }
            var q = 88
            while (q >= 50) {
                val bos = ByteArrayOutputStream()
                flat.compress(Bitmap.CompressFormat.JPEG, q, bos)
                if (bos.size() <= ir.musictag.core.CoverPolicy.MAX_BYTES) { flat.recycle(); return bos.toByteArray() to "image/jpeg" }
                q -= 8
            }
            flat.recycle()
            side = side * 3 / 4
        }
        return null
    }

    /** A JPEG of at most [maxSide] px and about [maxBytes] bytes, for places that must not carry the full picture (media session metadata). */
    fun small(data: ByteArray, maxSide: Int = 512, maxBytes: Int = 150 * 1024): ByteArray? {
        val bmp = thumbnail(data, maxSide) ?: return null
        var q = 85
        while (q >= 40) {
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, q, bos)
            if (bos.size() <= maxBytes) return bos.toByteArray()
            q -= 15
        }
        return null
    }

    fun thumbnail(data: ByteArray, size: Int = 256): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= size) sample *= 2
        return BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
