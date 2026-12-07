package ir.musictag.core

/** Writes UTF-8 extended M3U (m3u8) playlists, with paths relative to the playlist's folder when possible. */
object M3uWriter {
    data class Item(val path: String, val title: String? = null, val artist: String? = null, val durationSec: Int? = null)

    fun write(items: List<Item>, playlistDir: String?): String {
        val sb = StringBuilder("#EXTM3U\n")
        for (it in items) {
            val name = listOfNotNull(it.artist?.takeIf { a -> a.isNotBlank() && a != "<unknown>" }, it.title?.takeIf { t -> t.isNotBlank() })
                .joinToString(" - ").replace('\n', ' ').replace('\r', ' ')
            val dur = it.durationSec?.takeIf { d -> d > 0 } ?: -1
            if (name.isNotEmpty() || dur > 0) sb.append("#EXTINF:").append(dur).append(',').append(name).append('\n')
            sb.append(relativePath(it.path, playlistDir)).append('\n')
        }
        return sb.toString()
    }

    fun bytes(items: List<Item>, playlistDir: String?): ByteArray = write(items, playlistDir).toByteArray(Charsets.UTF_8)

    /**
     * "/storage/emulated/0/Music/A/x.mp3" from "/storage/emulated/0/Music/Playlists" -> "../A/x.mp3".
     * Different storage volumes (internal vs SD card) or an unknown folder keep the absolute path.
     */
    fun relativePath(path: String, dir: String?): String {
        if (dir.isNullOrBlank() || !path.startsWith("/")) return path
        val p = path.split('/').filter { it.isNotEmpty() }
        val d = dir.trimEnd('/').split('/').filter { it.isNotEmpty() }
        if (p.isEmpty() || d.isEmpty()) return path
        val root = volumeRootDepth(p)
        if (root == 0 || d.size < root || p.take(root) != d.take(root)) return path
        var common = 0
        while (common < d.size && common < p.size - 1 && p[common] == d[common]) common++
        if (common < root) return path
        val ups = List(d.size - common) { ".." }
        return (ups + p.drop(common)).joinToString("/")
    }

    /** Number of path segments that make up the storage volume: /storage/emulated/0 = 3, /storage/XXXX-XXXX = 2, /sdcard = 1. */
    private fun volumeRootDepth(p: List<String>): Int = when {
        p.size >= 3 && p[0] == "storage" && p[1] == "emulated" -> 3
        p.size >= 2 && p[0] == "storage" -> 2
        p.size >= 1 && (p[0] == "sdcard" || p[0] == "mnt") -> 1
        else -> 1
    }

    /** Safe file name for a new playlist: no path separators or reserved characters; ".m3u8" added. */
    fun fileNameFor(name: String): String {
        val base = name.trim().replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim('.', ' ').ifEmpty { "Playlist" }.take(100)
        return if (base.lowercase().endsWith(".m3u8") || base.lowercase().endsWith(".m3u")) base else "$base.m3u8"
    }

    /** Moves [from] to [to] (drag to reorder). */
    fun <T> move(list: List<T>, from: Int, to: Int): List<T> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        val m = list.toMutableList(); val x = m.removeAt(from); m.add(to, x); return m
    }
}
