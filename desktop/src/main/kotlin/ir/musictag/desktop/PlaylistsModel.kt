package ir.musictag.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ir.musictag.core.M3uWriter
import ir.musictag.core.Playlists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One playlist file and its entries matched to library songs. */
class PlaylistView(val file: File, val entries: List<Playlists.Entry>, val songIds: List<Long?>) {
    val name: String get() = file.nameWithoutExtension
    val editable: Boolean get() = Playlists.isM3u(file.name)
    val missing: Int get() = songIds.count { it == null }
}

/** A row of the playlist editor: a library song, or an entry that is not in the library (kept as written). */
data class PlRow(val key: Long, val song: SongItem?, val path: String, val title: String?, val durationSec: Int?)

/**
 * Reads .m3u / .m3u8 (and .pls / .wpl / .xspf) playlists from the music folders and the playlist folder, matches
 * their entries to the library ([Playlists.resolve]) and writes edited / new playlists as UTF-8 extended M3U with
 * paths relative to the playlist ([M3uWriter]).
 */
class PlaylistsModel(private val app: AppModel) {
    var lists by mutableStateOf<List<PlaylistView>>(emptyList())
    var loading by mutableStateOf(false)
    private var job: Job? = null

    fun folder(): File? = app.settings.playlistFolder.takeIf { it.isNotBlank() }?.let { File(it) }
        ?: app.folders.firstOrNull()?.let { File(it) }

    fun setFolder(dir: File) { app.settings.playlistFolder = dir.absolutePath; reload() }

    fun reload() {
        job?.cancel()
        loading = true
        val roots = (app.folders.map { File(it) } + listOfNotNull(folder())).distinctBy { it.absolutePath }
        val refs = app.songs.map { Playlists.SongRef(it.id, it.file.absolutePath, it.displayName, it.sizeBytes, it.durationMs) }
        job = app.scope.launch {
            try {
                lists = withContext(Dispatchers.IO) { load(roots, refs) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
                app.showError(S.playlistsFailed, e)
            } finally { loading = false }
        }
    }

    companion object {
        fun load(roots: List<File>, refs: List<Playlists.SongRef>): List<PlaylistView> {
            val files = linkedSetOf<File>()
            fun walk(f: File, depth: Int) {
                if (depth > 12 || f.name.startsWith(".")) return
                if (f.isDirectory) f.listFiles()?.forEach { walk(it, depth + 1) }
                else if (f.extension.lowercase() in Playlists.extensions) files.add(f.canonicalFile)
            }
            roots.forEach { walk(it, 0) }
            return files.mapNotNull { f ->
                runCatching {
                    val entries = Playlists.parse(f.readBytes(), f.name, f.parentFile.absolutePath)
                    val matches = Playlists.resolve(entries, refs)
                    PlaylistView(f, entries, matches.map { it.songId })
                }.getOrNull()
            }.sortedBy { it.name.lowercase() }
        }

        /** Playlist text for [rows], relative to [dir]. */
        fun render(rows: List<PlRow>, dir: File): ByteArray = M3uWriter.bytes(rows.map { r ->
            val s = r.song
            if (s != null) M3uWriter.Item(s.file.absolutePath, s.current.title ?: s.file.nameWithoutExtension, s.artist.ifBlank { null }, s.durationSec?.toInt())
            else M3uWriter.Item(r.path, r.title, null, r.durationSec)
        }, dir.absolutePath)
    }

    fun songIdsInPlaylists(): Set<Long> = lists.flatMap { it.songIds.filterNotNull() }.toSet()

    fun songsOf(view: PlaylistView): List<SongItem> = Playlists.playOrder(
        view.songIds.mapIndexed { i, id -> Playlists.Match(view.entries[i], id, Playlists.How.PATH) }
    ).mapNotNull { app.song(it) }

    fun rowsOf(view: PlaylistView): List<PlRow> = view.entries.mapIndexed { i, e ->
        PlRow(i.toLong(), app.song(view.songIds[i]), e.candidates.firstOrNull() ?: e.raw, e.title, e.durationSec)
    }

    private fun write(target: File, rows: List<PlRow>) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeBytes(render(rows, target.parentFile))
        if (!tmp.renameTo(target)) { target.writeBytes(tmp.readBytes()); tmp.delete() }
    }

    fun save(view: PlaylistView, rows: List<PlRow>, onDone: () -> Unit = {}) {
        app.scope.launch {
            try {
                val target = if (view.editable) view.file else File(view.file.parentFile, view.name + ".m3u8")
                withContext(Dispatchers.IO) { write(target, rows) }
                app.toast(S.playlistSaved)
                reload()
                onDone()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { app.showError(S.playlistsFailed, e) }
        }
    }

    fun create(name: String, songs: List<SongItem>) {
        val dir = folder() ?: run { app.toast(S.chooseFolderFirst); return }
        val target = File(dir, M3uWriter.fileNameFor(name))
        if (target.exists()) { app.toast(S.playlistExists); return }
        app.scope.launch {
            try {
                withContext(Dispatchers.IO) { write(target, songs.mapIndexed { i, s -> PlRow(i.toLong(), s, s.file.absolutePath, null, null) }) }
                app.toast(S.playlistCreated.format(target.nameWithoutExtension))
                reload()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { app.showError(S.playlistsFailed, e) }
        }
    }

    fun addTo(view: PlaylistView, songs: List<SongItem>) {
        val rows = rowsOf(view)
        val have = rows.mapNotNull { it.song?.id }.toSet()
        val add = songs.filter { it.id !in have }
        if (add.isEmpty()) { app.toast(S.alreadyInPlaylist); return }
        save(view, rows + add.mapIndexed { i, s -> PlRow((rows.size + i).toLong(), s, s.file.absolutePath, null, null) })
    }

    fun rename(view: PlaylistView, newName: String) {
        val target = File(view.file.parentFile, M3uWriter.fileNameFor(newName).let {
            if (view.editable) it.substringBeforeLast('.') + "." + view.file.extension else it
        })
        if (target.exists()) { app.toast(S.playlistExists); return }
        if (view.file.renameTo(target)) reload() else app.toast(S.renameFailed)
    }

    fun delete(view: PlaylistView) {
        val trashed = runCatching {
            java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.MOVE_TO_TRASH) &&
                java.awt.Desktop.getDesktop().moveToTrash(view.file)
        }.getOrDefault(false)
        if (!trashed && !view.file.delete()) { app.toast(S.trashFailed); return }
        app.toast(S.playlistDeleted)
        reload()
    }
}
