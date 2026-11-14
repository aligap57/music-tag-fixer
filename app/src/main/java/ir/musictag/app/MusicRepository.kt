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

    /** Copies the song into a private working file. */
    fun copyToCache(context: Context, song: Song, name: String): File {
        val dir = File(context.cacheDir, "work").apply { mkdirs() }
        val f = File(dir, "$name.${song.extension}")
        context.contentResolver.openInputStream(song.uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        return f
    }

    /** Overwrites the original with [tagged]; restores [backup] if that fails part-way. */
    fun writeBack(context: Context, song: Song, tagged: File, backup: File) {
        // If this song is playing, switch the player to a cache snapshot first so
        // truncating the original ("wt") cannot cut off the decoder mid-track.
        Playback.prepareWrite(context, song)
        try {
        fun writeFrom(src: File) {
            val legacyFile = song.path?.let { File(it) }
            if (Build.VERSION.SDK_INT <= 29 && legacyFile != null && legacyFile.canWrite()) {
                src.inputStream().use { input -> legacyFile.outputStream().use { input.copyTo(it) } }
            } else {
                val out = context.contentResolver.openOutputStream(song.uri, "wt")
                    ?: throw IllegalStateException("cannot open output")
                out.use { o -> src.inputStream().use { it.copyTo(o) } }
            }
        }
        try {
            writeFrom(tagged)
        } catch (e: Exception) {
            if (e is SecurityException) throw e
            try { writeFrom(backup) } catch (_: Exception) {}
            throw e
        }
        rescan(context, song)
        CoverThumbs.invalidate(song)
        } finally {
            Playback.afterWrite(context, song)
        }
    }

    fun rescan(context: Context, song: Song) {
        val path = song.path
        if (path != null) {
            MediaScannerConnection.scanFile(context, arrayOf(path), song.mime?.let { arrayOf(it) }, null)
        }
        context.contentResolver.notifyChange(song.uri, null)
    }
}

/** Keeps covers as JPEG/PNG under 2 MB, re-encoding larger or other images (like pipeline.py). */
object AndroidCoverNormalizer : CoverNormalizer {
    private const val MAX = 2 * 1024 * 1024
    override fun normalize(data: ByteArray): Pair<ByteArray, String>? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, opts)
        if (opts.outWidth <= 0) return null
        val mime = opts.outMimeType
        if (data.size <= MAX && (mime == "image/jpeg" || mime == "image/png")) return data to mime
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / sample > 1200) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        var q = 90
        while (q >= 50) {
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, q, bos)
            if (bos.size() <= MAX) return bos.toByteArray() to "image/jpeg"
            q -= 10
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
