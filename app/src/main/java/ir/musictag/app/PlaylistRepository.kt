package ir.musictag.app

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import ir.musictag.core.Playlists
import java.io.File

/** A playlist on the device and its entries matched to library songs. Playlist files are only read, never written. */
data class PlaylistView(
    val key: String,
    val name: String,
    val path: String?,
    val matches: List<Playlists.Match>,
    /** The file could not be read and MediaStore had no members for it. */
    val unreadable: Boolean = false,
) {
    val foundIds: List<Long> get() = matches.mapNotNull { it.songId }.distinct()
    val missing: Int get() = matches.count { it.songId == null }
}

object PlaylistRepository {
    private data class Source(val key: String, val name: String, val path: String?, val uri: Uri?, val playlistId: Long?)
    private const val MAX_BYTES = 8 * 1024 * 1024

    /** Finds playlist files (MediaStore.Files by extension / MIME) and MediaStore.Audio.Playlists, then matches them. */
    fun load(ctx: Context, songs: List<Song>): List<PlaylistView> {
        val refs = songs.map { Playlists.SongRef(it.id, it.path, it.displayName, it.sizeBytes, it.durationMs) }
        return discover(ctx).map { src -> read(ctx, src, refs) }.sortedBy { it.name.lowercase() }
    }

    /**
     * Player screen: only .m3u / .m3u8 files on storage (the user exports Samsung Music playlists to m3u), no
     * MediaStore playlist table. Same parser and matching as [load].
     */
    fun loadM3u(ctx: Context, songs: List<Song>, folder: Uri? = null): List<PlaylistView> {
        val refs = songs.map { Playlists.SongRef(it.id, it.path, it.displayName, it.sizeBytes, it.durationMs) }
        val found = LinkedHashMap<String, Source>()
        discover(ctx, Playlists.m3uExtensions, mediaStorePlaylists = false).forEach { found[it.key] = it }
        // A folder the user picked (Storage Access Framework): covers phones where MediaStore hides playlist files.
        if (folder != null) runCatching { treeM3u(ctx, folder) }.getOrDefault(emptyList()).forEach { if (it.key !in found) found[it.key] = it }
        return found.values.map { src -> read(ctx, src, refs) }.sortedBy { it.name.lowercase() }
    }

    private fun treeM3u(ctx: Context, tree: Uri): List<Source> {
        val out = ArrayList<Source>()
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE)
        var budget = 5000
        fun walk(docId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
                while (c.moveToNext() && budget-- > 0) {
                    val id = c.getString(0) ?: continue; val name = c.getString(1) ?: continue; val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { if (depth < 4 && !name.startsWith(".")) walk(id, depth + 1) }
                    else if (Playlists.isM3u(name)) {
                        val path = Playlists.pathOfDocumentId(id)
                        out.add(Source(path ?: "tree:$id", name, path, DocumentsContract.buildDocumentUriUsingTree(tree, id), null))
                    }
                }
            }
        }
        walk(DocumentsContract.getTreeDocumentId(tree), 0)
        return out
    }

    private fun discover(ctx: Context, exts: Set<String> = Playlists.extensions, mediaStorePlaylists: Boolean = true): List<Source> {
        val out = LinkedHashMap<String, Source>()
        val files = MediaStore.Files.getContentUri("external")
        val nameCol = MediaStore.Files.FileColumns.DISPLAY_NAME
        val sel = (exts.map { "$nameCol LIKE ?" } + listOf("${MediaStore.Files.FileColumns.MIME_TYPE} IN (" +
            Playlists.mimeTypes.joinToString(",") { "?" } + ")")).joinToString(" OR ")
        val args = (exts.map { "%.$it" } + Playlists.mimeTypes).toTypedArray()
        runCatching {
            ctx.contentResolver.query(files, arrayOf(MediaStore.Files.FileColumns._ID, nameCol,
                @Suppress("DEPRECATION") MediaStore.Files.FileColumns.DATA), sel, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0); val name = c.getString(1) ?: continue; val path = c.getString(2)
                    if (name.substringAfterLast('.', "").lowercase() !in exts) continue
                    val key = path ?: "files:$id"
                    out[key] = Source(key, name, path, ContentUris.withAppendedId(files, id), null)
                }
            }
        }
        if (!mediaStorePlaylists) return out.values.toList()
        // MediaStore's own playlist table (deprecated on Android 12+, still filled by the scanner on many phones).
        @Suppress("DEPRECATION")
        runCatching {
            val pl = MediaStore.Audio.Playlists.EXTERNAL_CONTENT_URI
            ctx.contentResolver.query(pl, arrayOf(MediaStore.Audio.Playlists._ID, MediaStore.Audio.Playlists.NAME,
                MediaStore.Audio.Playlists.DATA), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0); val name = c.getString(1) ?: "Playlist $id"; val path = c.getString(2)
                    val key = path ?: "playlist:$id"
                    val prev = out[key]
                    out[key] = prev?.copy(playlistId = id) ?: Source(key, path?.substringAfterLast('/') ?: name, path,
                        ContentUris.withAppendedId(pl, id), id)
                }
            }
        }
        return out.values.toList()
    }

    private fun bytes(ctx: Context, src: Source): ByteArray? {
        fun ok(b: ByteArray?) = b?.takeIf { it.isNotEmpty() }
        if (src.playlistId == null || src.path == null) src.uri?.let { u ->
            runCatching { ctx.contentResolver.openInputStream(u)?.use { it.readNBytesCompat(MAX_BYTES) } }.getOrNull()?.let { ok(it) }?.let { return it }
        }
        src.path?.let { p -> runCatching { File(p).takeIf { it.length() in 1..MAX_BYTES }?.readBytes() }.getOrNull()?.let { ok(it) }?.let { return it } }
        src.uri?.takeIf { src.playlistId == null }?.let { u ->
            runCatching { ctx.contentResolver.openInputStream(u)?.use { it.readNBytesCompat(MAX_BYTES) } }.getOrNull()?.let { ok(it) }?.let { return it }
        }
        return null
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0
        while (true) { val n = read(buf); if (n < 0) break; total += n; if (total > max) break; out.write(buf, 0, n) }
        return out.toByteArray()
    }

    private fun read(ctx: Context, src: Source, refs: List<Playlists.SongRef>): PlaylistView {
        val data = bytes(ctx, src)
        if (data != null) {
            val entries = Playlists.parse(data, src.name, src.path?.substringBeforeLast('/', ""))
            return PlaylistView(src.key, src.name.substringBeforeLast('.'), src.path, Playlists.resolve(entries, refs))
        }
        // File not readable (permissions): use MediaStore's members if it has them.
        val pid = src.playlistId ?: return PlaylistView(src.key, src.name.substringBeforeLast('.'), src.path, emptyList(), unreadable = true)
        val byId = refs.associateBy { it.id }
        val matches = ArrayList<Playlists.Match>()
        @Suppress("DEPRECATION")
        runCatching {
            ctx.contentResolver.query(MediaStore.Audio.Playlists.Members.getContentUri("external", pid),
                arrayOf(MediaStore.Audio.Playlists.Members.AUDIO_ID, MediaStore.Audio.Playlists.Members.DISPLAY_NAME), null, null,
                MediaStore.Audio.Playlists.Members.PLAY_ORDER)?.use { c ->
                while (c.moveToNext()) {
                    val aid = c.getLong(0); val name = c.getString(1) ?: "#$aid"
                    val e = Playlists.Entry(name, emptyList(), name)
                    matches.add(Playlists.Match(e, aid.takeIf { it in byId }, if (aid in byId) Playlists.How.PATH else Playlists.How.NONE))
                }
            }
        }
        return PlaylistView(src.key, src.name.substringBeforeLast('.'), src.path, matches, unreadable = matches.isEmpty())
    }
}
