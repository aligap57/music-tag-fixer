package ir.musictag.core

/** Library tools: duplicate detection by normalized title + artist and a duration within ±2 s (optional exact hash). */
object Duplicates {
    data class Item(val id: Long, val title: String?, val artist: String?, val durationMs: Long, val fileName: String, val sizeBytes: Long = -1)

    const val TOLERANCE_MS = 2_000L
    private val noise = Regex("\\s*[\\[\\(](?:official|lyrics?|audio|hq|hd|320|128|mp3|kbps|video|clip|music video)[^\\]\\)]*[\\]\\)]", RegexOption.IGNORE_CASE)
    private val featRe = Regex("\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*$", RegexOption.IGNORE_CASE)

    /** Title + artist key; falls back to the file name (without extension / track number) when tags are missing. */
    fun key(item: Item, cleaner: AdStripper? = null): String? {
        val t0 = item.title?.takeIf { it.isNotBlank() } ?: item.fileName.substringBeforeLast('.').replace(Regex("^\\d{1,3}[ ._-]+"), "")
        val a0 = item.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }.orEmpty()
        val t = cleaner?.clean(t0)?.takeIf { it.isNotBlank() } ?: t0
        val a = cleaner?.clean(a0) ?: a0
        val nt = Text.norm(featRe.replace(noise.replace(t, ""), ""))
        val na = Text.norm(featRe.replace(a, ""))
        if (nt.isBlank()) return null
        return "$na|$nt"
    }

    /** Groups of 2+ songs that are probably the same recording. Within a key, songs chain while durations are ≤ ±2 s apart. */
    fun find(items: List<Item>, cleaner: AdStripper? = null, toleranceMs: Long = TOLERANCE_MS): List<List<Item>> {
        val out = ArrayList<List<Item>>()
        items.groupBy { key(it, cleaner) }.forEach { (k, group) ->
            if (k == null || group.size < 2) return@forEach
            val sorted = group.sortedBy { it.durationMs }
            var cur = arrayListOf(sorted[0])
            for (i in 1 until sorted.size) {
                val prev = cur.last(); val x = sorted[i]
                val ok = prev.durationMs <= 0 || x.durationMs <= 0 || x.durationMs - prev.durationMs <= toleranceMs
                if (ok) cur.add(x) else { if (cur.size > 1) out.add(cur); cur = arrayListOf(x) }
            }
            if (cur.size > 1) out.add(cur)
        }
        return out.sortedBy { (it.first().title ?: it.first().fileName).lowercase() }
    }

    /** Exact duplicates: same size and same content hash ([hashOf] is only called for files whose size is shared). */
    fun exact(items: List<Item>, hashOf: (Item) -> String?): List<List<Item>> {
        val out = ArrayList<List<Item>>()
        items.filter { it.sizeBytes > 0 }.groupBy { it.sizeBytes }.values.filter { it.size > 1 }.forEach { same ->
            same.mapNotNull { i -> hashOf(i)?.let { h -> h to i } }.groupBy({ it.first }, { it.second }).values
                .filter { it.size > 1 }.forEach { out.add(it) }
        }
        return out
    }
}
