package ir.musictag.app

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import ir.musictag.core.M3uWriter
import ir.musictag.core.Playlists
import java.io.File

/**
 * 1.48 playlist editor storage. Writes UTF-8 .m3u8 (relative paths when the songs share the playlist's storage
 * volume). Only touches files the user created in the app or chose to edit.
 */
object PlaylistWriter {
    const val MIME = "audio/x-mpegurl"

    /** One entry of an edited playlist: a library song, or an unmatched line kept as it was. */
    sealed class Row {
        data class Track(val song: Song) : Row()
        data class Missing(val raw: String, val title: String?) : Row()
        val key: String get() = when (this) { is Track -> "s${song.id}"; is Missing -> "m$raw" }
    }

    fun rowsOf(view: PlaylistView, byId: Map<Long, Song>): List<Row> {
        val seen = HashSet<Long>()
        val out = ArrayList<Row>()
        for (m in view.matches) {
            val id = m.songId
            val s = id?.let { byId[it] }
            if (s != null) { if (seen.add(s.id)) out.add(Row.Track(s)) }
            else if (!m.entry.isStream || m.entry.raw.isNotBlank()) out.add(Row.Missing(m.entry.raw, m.entry.title))
        }
        return out
    }

    fun bytes(rows: List<Row>, playlistPath: String?): ByteArray {
        val dir = playlistPath?.substringBeforeLast('/', "")?.ifEmpty { null }
        val items = rows.map { r ->
            when (r) {
                is Row.Track -> M3uWriter.Item(r.song.path ?: r.song.displayName, r.song.title ?: r.song.displayName.substringBeforeLast('.'),
                    r.song.artist, (r.song.durationMs / 1000).toInt().takeIf { it > 0 })
                is Row.Missing -> M3uWriter.Item(r.raw, r.title, null, null)
            }
        }
        return M3uWriter.bytes(items, dir)
    }

    /** The picked playlist folder's document for [path], if the file is inside it (writable via SAF). */
    fun treeDocFor(ctx: Context, folder: String?, path: String?): Uri? {
        if (folder == null || path == null) return null
        val tree = Uri.parse(folder)
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return null
        val treePath = Playlists.pathOfDocumentId(treeId) ?: return null
        if (!path.startsWith("$treePath/")) return null
        if (!canWriteTree(ctx, tree)) return null
        val docId = treeId.trimEnd('/') + "/" + path.removePrefix("$treePath/")
        return DocumentsContract.buildDocumentUriUsingTree(tree, docId)
    }

    fun canWriteTree(ctx: Context, tree: Uri): Boolean =
        ctx.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }

    /** Writes [data] to [uri] (truncating), or to [legacyPath] on Android 10 and older. */
    fun write(ctx: Context, uri: Uri?, legacyPath: String?, data: ByteArray) {
        if (uri != null) {
            val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: error("no output stream")
            out.use { it.write(data); it.flush() }
            return
        }
        val f = File(legacyPath ?: error("no target"))
        f.writeBytes(data)
    }

    /** New playlist in the picked folder (SAF tree). Returns the document uri. */
    fun createInTree(ctx: Context, folder: String, fileName: String): Uri? {
        val tree = Uri.parse(folder)
        if (!canWriteTree(ctx, tree)) return null
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        return DocumentsContract.createDocument(ctx.contentResolver, root, MIME, fileName)
    }

    fun pathOfDocument(uri: Uri): String? = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()?.let { Playlists.pathOfDocumentId(it) }

    fun rescan(ctx: Context, path: String?) {
        if (path != null) runCatching { android.media.MediaScannerConnection.scanFile(ctx, arrayOf(path), arrayOf(MIME), null) }
    }

    fun renameDocument(ctx: Context, uri: Uri, newName: String): Uri? = DocumentsContract.renameDocument(ctx.contentResolver, uri, newName)

    fun deleteDocument(ctx: Context, uri: Uri): Boolean = DocumentsContract.deleteDocument(ctx.contentResolver, uri)

    /** MediaStore rename (Android 11+, after write consent for [uri]). */
    fun renameMediaStore(ctx: Context, uri: Uri, newName: String): Boolean {
        val v = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        return ctx.contentResolver.update(uri, v, null, null) > 0
    }

    fun isLegacyStorage() = Build.VERSION.SDK_INT < 30
}
