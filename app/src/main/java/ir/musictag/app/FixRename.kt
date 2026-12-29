package ir.musictag.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import ir.musictag.core.FileRename
import ir.musictag.core.Tagger
import ir.musictag.core.TrackInfo
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/** 1.55: rename a song after Fix succeeded and keep playlists, playback and the library in sync. */
object FixRename {
    private const val TAG = "MusicTagFixer"
    private val main = Handler(Looper.getMainLooper())

    data class Change(val old: Song, val updated: Song)
    private val changes = HashMap<Long, Change>()

    /** Listener runs on the main thread. */
    val listeners = CopyOnWriteArrayList<(Change) -> Unit>()
    /** Number of playlists whose entries still need the user's write permission. */
    val pendingCount = mutableStateOf(0)

    /** Resolves a Song object captured before a rename (another job may still hold it). */
    @Synchronized fun latest(song: Song): Song {
        val c = changes[song.id] ?: return song
        return if (song.id == c.updated.id && (song.path == c.old.path || renamedFrom[song.id]?.contains(song.path) == true) &&
            song.path != c.updated.path) {
            song.copy(displayName = c.updated.displayName, path = c.updated.path, uri = c.updated.uri,
                sizeBytes = c.updated.sizeBytes, dateModified = c.updated.dateModified)
        } else song
    }
    private val renamedFrom = HashMap<Long, MutableSet<String?>>()

    /** The fixed tags are kept if renaming fails. */
    fun afterFix(ctx: Context, original: Song, written: File, info: TrackInfo): Song {
        val app = ctx.applicationContext
        try {
            if (!Settings(app).renameOnFix) return original
            return WriteLock.hold {
                val song = latest(original)
                val tags = Tagger.readCurrent(written)
                val title = tags.title ?: info.title
                val artist = if (tags.title != null) tags.artist else info.artist
                val location = query(app, song.uri)
                val oldPath = location?.second ?: song.path ?: throw IOException("unknown file location")
                val result = applyRename(app, song, oldPath, title, artist)
                return@hold if (result.outcome == Outcome.RENAMED || result.outcome == Outcome.PARTIAL) result.song else song
            }
        } catch (e: Exception) {
            Log.w(TAG, "fixed ${original.displayName}, but could not rename it", e)
            report(app, NotificationsText.renameFailed(app, original.displayName))
            return original
        }
    }

    internal enum class Outcome { RENAMED, UNCHANGED, MISSING, PARTIAL }
    private class Result(val outcome: Outcome, val song: Song)

    data class Summary(
        val renamed: Int = 0,
        val alreadyMatching: Int = 0,
        val skipped: Int = 0,
        val failed: Int = 0,
    )

    private fun applyRename(app: Context, song: Song, oldPath: String, title: String?, artist: String?): Result {
        val oldFile = File(oldPath)
        val dir = oldFile.parentFile ?: throw IOException("unknown folder")
        val wanted = FileRename.fileName(artist, title, oldFile.name) ?: return Result(Outcome.MISSING, song)
        if (wanted == oldFile.name) return Result(Outcome.UNCHANGED, song)
        val existing = LinkedHashSet<String>()
        dir.list()?.let { existing.addAll(it) }
        // Scoped storage can hide other files from a directory listing; MediaStore still lists other audio.
        runCatching {
            @Suppress("DEPRECATION")
            val data = MediaStore.Files.FileColumns.DATA
            app.contentResolver.query(MediaStore.Files.getContentUri("external"),
                arrayOf(MediaStore.Files.FileColumns._ID, data), "$data LIKE ?", arrayOf(dir.path + "/%"), null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val p = c.getString(1) ?: continue
                    val f = File(p)
                    if (f.parent == dir.path && id != song.id) existing.add(f.name)
                }
            }
        }
        // targetName removes one occurrence of the current name; use a list where self occurs once.
        val list = ArrayList<String>()
        list.add(oldFile.name)
        for (n in existing) if (n != oldFile.name) list.add(n)

        val target = FileRename.targetName(oldFile.name, artist, title, list) ?: return Result(Outcome.UNCHANGED, song)
        var failure: Exception? = null
        val moved: File = try {
            FileRename.perform(oldFile, target) { from, name -> move(app, song.uri, from, name) }
        } catch (e: FileRename.PartialRenameException) {
            failure = e
            e.actual
        }
        val actual = query(app, song.uri)
        val newPath = actual?.second ?: moved.path
        val newName = actual?.first ?: moved.name
        val f = File(newPath)
        val updated = song.copy(
            displayName = newName,
            path = newPath,
            title = title ?: song.title,
            artist = artist ?: song.artist,
            sizeBytes = f.length().takeIf { it > 0 } ?: song.sizeBytes,
            dateModified = (f.lastModified() / 1000).takeIf { it > 0 } ?: song.dateModified,
        )
        val change = Change(song, updated)
        synchronized(this) {
            changes[song.id] = change
            renamedFrom.getOrPut(song.id) { HashSet() }.add(song.path)
            renamedFrom[song.id]!!.add(oldPath)
            // If this song later returns to an earlier name, that current name must not be treated as stale.
            renamedFrom[song.id]!!.remove(newPath)
        }

        runCatching { Playback.onRenamed(song, updated) }.onFailure { Log.w(TAG, "queue update after rename", it) }
        runCatching { updatePlaylists(app, oldPath, newPath) }.onFailure { Log.w(TAG, "playlist update after rename", it) }
        runCatching {
            MediaScannerConnection.scanFile(app, arrayOf(oldPath, newPath), null, null)
            app.contentResolver.notifyChange(song.uri, null)
        }
        runCatching { CoverThumbs.invalidate(song) }
        main.post { listeners.forEach { l -> runCatching { l(change) } } }
        if (failure != null) Log.w(TAG, "rename incomplete", failure)
        if (failure != null) return Result(Outcome.PARTIAL, updated)
        return Result(Outcome.RENAMED, updated)
    }

    private fun existingTags(app: Context, song: Song, path: String): Pair<String?, String?> {
        val file = File(path)
        var names: Pair<String?, String?> = null to null
        if (file.isFile && file.canRead()) {
            names = Tagger.readNames(file)
        } else {
            runCatching {
                val copy = MusicRepository.copyHeadToCache(app, song, "rename")
                try { names = Tagger.readNames(copy) } finally { copy.delete() }
            }.onFailure { Log.w(TAG, "read tags for rename", it) }
        }
        fun validTitle(v: String?) = v?.trim()?.takeIf { FileRename.clean(it).isNotEmpty() }
        fun validArtist(v: String?) = v?.trim()?.takeIf {
            it != MediaStore.UNKNOWN_STRING && FileRename.clean(it).isNotEmpty()
        }
        var title = validTitle(names.first)
        var artist = validArtist(names.second)
        if (title == null || artist == null) {
            val stored = runCatching {
                app.contentResolver.query(song.uri,
                    arrayOf(MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) to c.getString(1) else null
                }
            }.getOrNull()
            val storedArtist = validArtist(stored?.second) ?: validArtist(song.artist)
            if (artist == null) artist = storedArtist
            if (title == null) {
                val storedTitle = validTitle(stored?.first) ?: validTitle(song.title)
                // Android reports the file name as the title when an audio file has no tags.
                val generated = storedTitle == file.name.substringBeforeLast('.') && artist == null
                if (!generated) title = storedTitle
            }
        }
        return title to artist
    }

    /**
     * Renames songs from their existing tags without network access.
     * This is an explicit action, so it also works when Settings.renameOnFix is off.
     */
    suspend fun renameFromTags(
        ctx: Context,
        songs: List<Song>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Summary = renameFromTagsWithRetry(ctx, songs, onProgress, null)

    internal suspend fun renameFromTagsWithRetry(
        ctx: Context,
        songs: List<Song>,
        onProgress: (done: Int, total: Int) -> Unit,
        requestRetry: (suspend (List<Song>) -> Boolean)?,
    ): Summary = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        val list = songs.distinctBy { it.id }
        var renamed = 0; var matching = 0; var skipped = 0; var failed = 0
        val retryable = ArrayList<Song>()
        resetDiscovery()

        fun process(original: Song, firstPass: Boolean): Outcome {
            return try {
                WriteLock.hold {
                    val song = latest(original)
                    val location = query(app, song.uri)
                    val path = location?.second ?: song.path ?: throw IOException("unknown file location")
                    if (!File(path).exists()) {
                        // Scoped storage may hide a file from direct access while still allowing its URI.
                        val accessible = runCatching {
                            app.contentResolver.openInputStream(song.uri)?.use { true } ?: false
                        }.getOrDefault(false)
                        if (!accessible) throw IOException("file does not exist: $path")
                    }
                    val (title, artist) = existingTags(app, song, path)
                    if (title == null) Outcome.MISSING else applyRename(app, song, path, title, artist).outcome
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "could not rename ${original.displayName} from tags", e)
                if (firstPass) retryable.add(original)
                Outcome.PARTIAL
            }
        }
        fun count(o: Outcome) {
            when (o) {
                Outcome.RENAMED -> renamed++
                Outcome.UNCHANGED -> matching++
                Outcome.MISSING -> skipped++
                Outcome.PARTIAL -> failed++
            }
        }
        try {
            onProgress(0, list.size)
            for ((i, original) in list.withIndex()) {
                ensureActive()
                count(process(original, requestRetry != null))
                onProgress(i + 1, list.size)
            }
            if (retryable.isNotEmpty() && requestRetry != null) {
                ensureActive()
                val granted = withContext(Dispatchers.Main) { requestRetry(retryable.toList()) }
                if (granted) {
                    for (song in retryable) {
                        ensureActive()
                        failed--
                        count(process(song, false))
                    }
                }
            }
        } finally {
            refreshPending(app)
        }
        Summary(renamed, matching, skipped, failed)
    }

    private object NotificationsText {
        fun renameFailed(ctx: Context, name: String): String {
            val res = Notifications.localized(ctx)
            return res.getString(R.string.rename_on_fix_failed, name)
        }
    }

    private fun report(ctx: Context, text: String) {
        main.post { runCatching { android.widget.Toast.makeText(ctx, text, android.widget.Toast.LENGTH_LONG).show() } }
    }

    /** (display name, path) currently stored for this media item. */
    private fun query(ctx: Context, uri: Uri): Pair<String, String?>? = runCatching {
        @Suppress("DEPRECATION")
        ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) (c.getString(0) ?: return@use null) to c.getString(1) else null
        }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun move(ctx: Context, uri: Uri, from: File, name: String): File {
        val to = File(from.parentFile, name)
        if (Build.VERSION.SDK_INT < 29) {
            val moved = FileRename.moveFile(from, name)
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, moved.path)
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            }
            runCatching { ctx.contentResolver.update(uri, v, null, null) }
                .onFailure { Log.w(TAG, "media index update", it) }
            return moved
        }

        var error: Exception? = null
        try {
            val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
            if (ctx.contentResolver.update(uri, v, null, null) > 0) {
                val now = query(ctx, uri)
                if (now?.second != null) return File(now.second)
                if (now?.first != null) return File(from.parentFile, now.first)
                return to
            }
        } catch (e: Exception) {
            error = e
        }
        // The provider may have renamed the file and still reported an error.
        val now = query(ctx, uri)
        if (now?.second != null && now.second != from.path) return File(now.second)

        // Fallback: a playlist/music folder the user granted through SAF.
        val tree = Settings(ctx).playlistFolder
        val doc = PlaylistWriter.treeDocFor(ctx, tree, from.path)
        if (doc != null) {
            try {
                val renamed = android.provider.DocumentsContract.renameDocument(ctx.contentResolver, doc, name)
                if (renamed != null) {
                    val p = PlaylistWriter.pathOfDocument(renamed)
                    if (p != null) return File(p)
                }
            } catch (e: Exception) { if (error == null) error = e }
        }
        if (Build.VERSION.SDK_INT == 29 && from.canWrite()) {
            try {
                val moved = FileRename.moveFile(from, name)
                return moved
            } catch (e: Exception) { if (error == null) error = e }
        }
        throw error ?: IOException("could not rename ${from.name} to $name")
    }

    // ---------- playlists ----------

    private data class Pending(val key: String, val uri: String?, val path: String?, val name: String,
                               val oldPath: String, val newPath: String)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("rename_playlists", Context.MODE_PRIVATE)

    private fun pending(ctx: Context): MutableList<Pending> {
        val out = ArrayList<Pending>()
        runCatching {
            val a = JSONArray(prefs(ctx).getString("pending", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Pending(o.getString("key"), o.optString("uri").ifEmpty { null }, o.optString("path").ifEmpty { null },
                    o.getString("name"), o.getString("old"), o.getString("new")))
            }
        }
        return out
    }

    private fun savePending(ctx: Context, list: List<Pending>) {
        val a = JSONArray()
        list.forEach {
            a.put(JSONObject().put("key", it.key).put("uri", it.uri ?: "").put("path", it.path ?: "")
                .put("name", it.name).put("old", it.oldPath).put("new", it.newPath))
        }
        prefs(ctx).edit().putString("pending", a.toString()).commit()
        val count = list.map { it.key }.distinct().size
        main.post { pendingCount.value = count }
    }

    private var cache: List<PlaylistRepository.Editable> = emptyList()
    private var cachedAt = 0L
    private var cachedSettings = ""

    /** Each batch starts with a fresh playlist discovery. */
    @Synchronized fun resetDiscovery() { cachedAt = 0L; cache = emptyList() }

    @Synchronized private fun discover(ctx: Context, dir: String): List<PlaylistRepository.Editable> {
        val s = Settings(ctx)
        val key = (s.playlistFolder ?: "") + "|" + s.ownPlaylistDocs.sorted().joinToString(",")
        val now = android.os.SystemClock.elapsedRealtime()
        if (cachedAt == 0L || now - cachedAt > 30_000 || key != cachedSettings) {
            cache = PlaylistRepository.forRenaming(ctx, emptyList())
            cachedAt = now.coerceAtLeast(1L)
            cachedSettings = key
        }
        val out = LinkedHashMap<String, PlaylistRepository.Editable>()
        cache.forEach { out[it.key] = it }
        runCatching {
            File(dir).listFiles()?.filter { it.isFile && it.extension.lowercase() in ir.musictag.core.Playlists.extensions }?.forEach { f ->
                if (f.path !in out) out[f.path] = PlaylistRepository.Editable(f.path, f.name, f.path, null,
                    listOfNotNull(PlaylistWriter.treeDocFor(ctx, s.playlistFolder, f.path)))
            }
        }
        return out.values.toList()
    }

    @Synchronized private fun updatePlaylists(ctx: Context, oldPath: String, newPath: String) {
        val failed = ArrayList<Pending>()
        // Carry a still-pending change forward if the same song is renamed again before permission is granted.
        val initial = pending(ctx)
        var carried = false
        for (i in initial.indices) {
            val e = initial[i]
            if (e.newPath == oldPath) {
                initial[i] = e.copy(newPath = newPath)
                carried = true
            }
        }
        if (carried) savePending(ctx, initial.filter { it.oldPath != it.newPath })
        for (p in discover(ctx, File(oldPath).parent ?: "")) {
            val item = Pending(p.key, (p.uri ?: p.documents.firstOrNull())?.toString(), p.path, p.name, oldPath, newPath)
            try {
                val data = PlaylistRepository.readForRenaming(ctx, p) ?: continue
                val base = p.path?.substringBeforeLast('/', "")?.ifEmpty { "/" }
                val next = FileRename.updatePlaylist(data, p.name, base, oldPath, newPath)
                if (next.contentEquals(data)) continue
                if (!write(ctx, p, data, next)) failed.add(item)
            } catch (e: Exception) {
                Log.w(TAG, "could not update playlist ${p.name}", e)
                failed.add(item)
            }
        }
        if (failed.isNotEmpty()) {
            val all = pending(ctx)
            all.addAll(failed)
            savePending(ctx, all)
        }
    }

    /** Writes through the first location that accepts it; restores the previous content if a write fails partway. */
    private fun write(ctx: Context, p: PlaylistRepository.Editable, before: ByteArray, data: ByteArray): Boolean {
        val attempts = ArrayList<() -> Unit>()
        p.documents.forEach { d -> attempts.add { writeUri(ctx, d, before, data) } }
        if (Build.VERSION.SDK_INT < 30 && p.path != null) {
            attempts.add { writeDirect(File(p.path), before, data) }
        }
        p.uri?.let { u -> attempts.add { writeUri(ctx, u, before, data) } }
        if (Build.VERSION.SDK_INT >= 30 && p.path != null && File(p.path).canWrite()) {
            attempts.add { writeDirect(File(p.path), before, data) }
        }
        for (attempt in attempts) {
            try {
                attempt()
                PlaylistWriter.rescan(ctx, p.path)
                return true
            } catch (e: Exception) {
                Log.w(TAG, "playlist write ${p.name}: $e")
            }
        }
        return false
    }

    private fun writeUri(ctx: Context, uri: Uri, before: ByteArray, data: ByteArray) {
        val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no output stream")
        try {
            out.use { it.write(data); it.flush() }
        } catch (e: Exception) {
            runCatching { ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(before) } }
            throw e
        }
    }

    private fun writeDirect(f: File, before: ByteArray, data: ByteArray) {
        if (!f.canWrite()) throw IOException("not writable")
        val tmp = File(f.parentFile, ".mtf-${java.util.UUID.randomUUID()}.tmp")
        try {
            tmp.writeBytes(data)
            if (!tmp.renameTo(f)) {
                try { f.writeBytes(data) }
                catch (e: Exception) { runCatching { f.writeBytes(before) }; throw e }
            }
        } finally { tmp.delete() }
    }

    @Synchronized fun refreshPending(ctx: Context) {
        val count = pending(ctx).map { it.key }.distinct().size
        main.post { pendingCount.value = count }
    }

    @Synchronized fun hasPending(ctx: Context): Boolean = pending(ctx).isNotEmpty()
    @Synchronized fun firstPendingPath(ctx: Context): String? = pending(ctx).firstNotNullOfOrNull { it.path }

    @Synchronized fun pendingMediaUris(ctx: Context): List<Uri> =
        pending(ctx).mapNotNull { it.uri?.let(Uri::parse) }.filter { it.authority == MediaStore.AUTHORITY }.distinct()

    /** Retries playlists that previously could not be written. */
    @Synchronized fun retryPending(ctx: Context) {
        val app = ctx.applicationContext
        val list = pending(app)
        if (list.isEmpty()) return
        val remaining = ArrayList<Pending>()
        val available = runCatching { PlaylistRepository.forRenaming(app, list.mapNotNull { it.path?.let { p -> File(p).parent } }) }
            .getOrDefault(emptyList())
        for ((key, items) in list.groupBy { it.key }) {
            val first = items.first()
            val p = available.firstOrNull { it.key == key }
                ?: PlaylistRepository.Editable(key, first.name, first.path, first.uri?.let(Uri::parse), emptyList())
            try {
                val data = PlaylistRepository.readForRenaming(app, p)
                if (data == null) {
                    if (p.path != null && !File(p.path).exists() && Build.VERSION.SDK_INT < 30) continue
                    remaining.addAll(items); continue
                }
                var next: ByteArray = data!!
                val base = p.path?.substringBeforeLast('/', "")?.ifEmpty { "/" }
                for (i in items) next = FileRename.updatePlaylist(next, p.name, base, i.oldPath, i.newPath)
                if (!next.contentEquals(data) && !write(app, p, data, next)) remaining.addAll(items)
            } catch (e: Exception) {
                Log.w(TAG, "retry playlist ${p.name}", e)
                remaining.addAll(items)
            }
        }
        savePending(app, remaining)
    }
}
