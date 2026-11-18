package ir.musictag.core

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Read-only playlist parsing (.m3u, .m3u8, .pls, .wpl, .xspf) and matching of entries to library songs.
 * Playlist files are never written.
 */
object Playlists {
    val extensions = setOf("m3u", "m3u8", "pls", "wpl", "xspf")
    /** The Player screen lists only these. */
    val m3uExtensions = setOf("m3u", "m3u8")
    fun isM3u(fileName: String) = fileName.substringAfterLast('.', "").lowercase() in m3uExtensions

    /**
     * Library song ids of a playlist in play order, each song once (the player queue is keyed by song id), and
     * the total duration of those songs.
     */
    fun playOrder(matches: List<Match>): List<Long> = matches.mapNotNull { it.songId }.distinct()
    fun totalDurationMs(ids: List<Long>, durationOf: (Long) -> Long?): Long = ids.sumOf { (durationOf(it) ?: 0L).coerceAtLeast(0L) }
    val mimeTypes = setOf("audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl",
        "audio/x-scpls", "audio/scpls", "application/vnd.ms-wpl", "application/xspf+xml")

    data class Entry(
        /** The text as written in the playlist. */
        val raw: String,
        /** Absolute, normalised local paths to try (empty for streams / unusable entries). */
        val candidates: List<String>,
        /** File name (last path component), for the fallback match. */
        val fileName: String?,
        val title: String? = null,
        val durationSec: Int? = null,
        /** http(s)/rtsp/... stream: never matches a local song. */
        val isStream: Boolean = false,
    )

    /** A library song as far as matching is concerned. */
    data class SongRef(val id: Long, val path: String?, val displayName: String, val sizeBytes: Long, val durationMs: Long)

    /** "primary:Music/a.m3u" -> /storage/emulated/0/Music/a.m3u; "1234-ABCD:x" -> /storage/1234-ABCD/x. */
    fun pathOfDocumentId(docId: String): String? {
        val colon = docId.indexOf(':')
        if (colon <= 0) return null
        val vol = docId.substring(0, colon); val rel = docId.substring(colon + 1).trim('/')
        val root = if (vol.equals("primary", true)) "/storage/emulated/0" else "/storage/$vol"
        return if (rel.isEmpty()) root else "$root/$rel"
    }


    // ---------- text decoding ----------

    /**
     * BOM first (UTF-8, UTF-16 LE/BE), then the XML declaration's encoding, then strict UTF-8; if the bytes are not
     * valid UTF-8 (old Windows players), [fallback] (windows-1256 by default: Persian/Arabic Windows, also covers ASCII).
     */
    fun decode(bytes: ByteArray, fallback: Charset = runCatching { Charset.forName("windows-1256") }.getOrDefault(Charsets.ISO_8859_1)): String {
        fun b(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        if (b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (b(0) == 0xFF && b(1) == 0xFE) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (b(0) == 0xFE && b(1) == 0xFF) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        // UTF-16 without BOM (Windows Media Player .wpl): every other byte is 0 in the ASCII part.
        if (bytes.size >= 4 && b(0) == '<'.code && b(1) == 0) return String(bytes, Charsets.UTF_16LE)
        if (bytes.size >= 4 && b(0) == 0 && b(1) == '<'.code) return String(bytes, Charsets.UTF_16BE)
        val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
        Regex("<\\?xml[^>]*encoding=[\"']([A-Za-z0-9._-]+)[\"']").find(head)?.groupValues?.get(1)?.let { enc ->
            runCatching { Charset.forName(enc) }.getOrNull()?.let { cs -> if (cs != Charsets.UTF_8) return String(bytes, cs) }
        }
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, fallback)
        }
    }

    // ---------- parsing ----------

    /** Parses [bytes] of a playlist named [fileName] located in directory [baseDir] (for relative entries). */
    fun parse(bytes: ByteArray, fileName: String, baseDir: String?): List<Entry> {
        val text = decode(bytes).replace("\u0000", "")
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "pls" -> parsePls(text, baseDir)
            "wpl" -> parseWpl(text, baseDir)
            "xspf" -> parseXspf(text, baseDir)
            else -> if (text.trimStart().startsWith("[playlist]", ignoreCase = true)) parsePls(text, baseDir) else parseM3u(text, baseDir)
        }
    }

    fun parseM3u(text: String, baseDir: String?): List<Entry> {
        val out = ArrayList<Entry>()
        var title: String? = null; var dur: Int? = null
        for (line0 in text.lines()) {
            val line = line0.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                    val body = line.substring(8)
                    // #EXTINF:<seconds> [attr="..."]*,<title>
                    val comma = findTitleComma(body)
                    dur = body.substring(0, if (comma < 0) body.length else comma).trim().split(' ').firstOrNull()?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
                    title = if (comma >= 0) body.substring(comma + 1).trim().ifEmpty { null } else null
                }
                continue
            }
            out.add(entry(line, baseDir, title, dur, uri = false))
            title = null; dur = null
        }
        return out
    }

    /** Comma that separates the EXTINF duration/attributes from the title (commas inside quoted attributes skipped). */
    private fun findTitleComma(s: String): Int {
        var q = false
        for (i in s.indices) { if (s[i] == '"') q = !q else if (s[i] == ',' && !q) return i }
        return -1
    }

    fun parsePls(text: String, baseDir: String?): List<Entry> {
        val files = sortedMapOf<Int, String>(); val titles = HashMap<Int, String>(); val lengths = HashMap<Int, Int>()
        val re = Regex("^(File|Title|Length)(\\d+)\\s*=\\s*(.*)$", RegexOption.IGNORE_CASE)
        for (l in text.lines()) {
            val m = re.find(l.trim().trimStart('\uFEFF')) ?: continue
            val n = m.groupValues[2].toInt(); val v = m.groupValues[3].trim()
            when (m.groupValues[1].lowercase()) {
                "file" -> files[n] = v
                "title" -> titles[n] = v
                "length" -> v.toIntOrNull()?.takeIf { it > 0 }?.let { lengths[n] = it }
            }
        }
        return files.map { (n, f) -> entry(f, baseDir, titles[n], lengths[n], uri = false) }
    }

    fun parseWpl(text: String, baseDir: String?): List<Entry> =
        Regex("<media\\b[^>]*?\\bsrc\\s*=\\s*(\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE).findAll(text).map {
            val v = it.groupValues[2].ifEmpty { it.groupValues[3] }
            entry(xmlUnescape(v), baseDir, null, null, uri = false)
        }.toList()

    fun parseXspf(text: String, baseDir: String?): List<Entry> =
        Regex("<track\\b[^>]*>(.*?)</track>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(text).mapNotNull { t ->
            val body = t.groupValues[1]
            fun tag(n: String) = Regex("<$n\\b[^>]*>(.*?)</$n>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(body)?.groupValues?.get(1)?.let { xmlUnescape(it.trim()) }?.ifEmpty { null }
            val loc = tag("location") ?: return@mapNotNull null
            // XSPF locations are URIs (relative ones too): always percent-decoded.
            entry(loc, baseDir, tag("title"), tag("duration")?.toLongOrNull()?.let { (it / 1000).toInt() }?.takeIf { it > 0 }, uri = true)
        }.toList()

    fun xmlUnescape(s: String): String {
        val cdata = Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL).find(s)
        if (cdata != null) return cdata.groupValues[1]
        return Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos);").replace(s) { m ->
            when (val e = m.groupValues[1]) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
                else -> {
                    val cp = if (e.startsWith("#x")) e.substring(2).toInt(16) else e.substring(1).toInt()
                    String(Character.toChars(cp))
                }
            }
        }
    }

    // ---------- paths ----------

    private val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]+)://")
    private val percent = Regex("%[0-9a-fA-F]{2}")

    fun percentDecode(s: String): String {
        if (!percent.containsMatchIn(s)) return s
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length && s.substring(i + 1, i + 3).all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                out.write(s.substring(i + 1, i + 3).toInt(16)); i += 3
            } else { out.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun entry(raw0: String, baseDir: String?, title: String?, dur: Int?, uri: Boolean): Entry {
        val raw = raw0.trim().trimStart('\uFEFF')
        val sm = scheme.find(raw)
        if (sm != null && !sm.groupValues[1].equals("file", true)) return Entry(raw, emptyList(), null, title, dur, isStream = true)
        val forms = LinkedHashSet<String>()
        if (sm != null) {
            // file:///storage/..., file://localhost/storage/..., file:/x (rare)
            var p = raw.substring(sm.value.length)
            if (p.startsWith("localhost/", true)) p = p.substring(9)
            if (!p.startsWith("/")) p = "/$p"
            forms.add(percentDecode(p))
        } else if (raw.startsWith("file:", true)) {
            forms.add(percentDecode(raw.substring(5)))
        } else {
            if (uri) forms.add(percentDecode(raw)) else { forms.add(raw); if (percent.containsMatchIn(raw)) forms.add(percentDecode(raw)) }
        }
        val candidates = LinkedHashSet<String>()
        for (f in forms) {
            val p = f.replace('\\', '/')
            val abs = when {
                Regex("^[A-Za-z]:/").containsMatchIn(p) -> p.substring(2)           // Windows drive: keep for name match only
                p.startsWith("/") -> p
                baseDir != null -> baseDir.trimEnd('/') + "/" + p
                else -> p
            }
            candidates.add(normalize(abs))
        }
        val name = candidates.firstOrNull()?.substringAfterLast('/')?.ifEmpty { null }
        return Entry(raw, candidates.toList(), name, title, dur)
    }

    /** Resolves "." and "..", collapses "//". */
    fun normalize(path: String): String {
        val abs = path.startsWith("/")
        val parts = ArrayList<String>()
        for (seg in path.split('/')) {
            when (seg) { "", "." -> {}; ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1); else -> parts.add(seg) }
        }
        return (if (abs) "/" else "") + parts.joinToString("/")
    }

    /** The same file under its usual Android aliases (/sdcard, /mnt/sdcard, /storage/self/primary, /storage/emulated/0). */
    fun aliasKey(path: String): String {
        val p = fold(path.replace('\\', '/'))
        val lower = p.lowercase()
        for (prefix in listOf("/storage/emulated/0/", "/storage/self/primary/", "/mnt/sdcard/", "/sdcard/", "/mnt/user/0/primary/"))
            if (lower.startsWith(prefix)) return "/primary/" + p.substring(prefix.length).lowercase()
        return lower
    }

    /**
     * Same letter, different code point: Windows-1256 (old Persian Windows) has only the Arabic yeh / kaf, so a playlist
     * written there says "دريا" for the file "دریا". Also drops zero-width non-joiners some tools strip from names.
     */
    fun fold(s: String): String {
        if (s.none { it in "\u064A\u0649\u0643\u200C" }) return s
        val b = StringBuilder(s.length)
        for (c in s) when (c) { '\u064A', '\u0649' -> b.append('\u06CC'); '\u0643' -> b.append('\u06A9'); '\u200C' -> {}; else -> b.append(c) }
        return b.toString()
    }

    // ---------- matching ----------

    data class Match(val entry: Entry, val songId: Long?, val how: How)
    enum class How { PATH, NAME, NAME_DURATION, NONE }

    /**
     * Matches entries to songs: by path (exact, then the same file under another storage alias / case), else by
     * file name — a unique name, or among several with that name the one whose duration is within 3 s of the
     * playlist's (#EXTINF / Length / XSPF duration), then the one sharing the most trailing folders.
     */
    fun resolve(entries: List<Entry>, songs: List<SongRef>): List<Match> {
        val byPath = HashMap<String, SongRef>(); val byAlias = HashMap<String, SongRef>(); val byName = HashMap<String, MutableList<SongRef>>()
        for (s in songs) {
            s.path?.let { byPath[it] = s; byAlias[aliasKey(it)] = s }
            byName.getOrPut(fold((s.path?.substringAfterLast('/') ?: s.displayName).lowercase())) { ArrayList() }.add(s)
            if (s.path != null && s.displayName.lowercase() != s.path.substringAfterLast('/').lowercase())
                byName.getOrPut(fold(s.displayName.lowercase())) { ArrayList() }.add(s)
        }
        return entries.map { e ->
            if (e.isStream) return@map Match(e, null, How.NONE)
            e.candidates.firstNotNullOfOrNull { byPath[it] }?.let { return@map Match(e, it.id, How.PATH) }
            e.candidates.firstNotNullOfOrNull { byAlias[aliasKey(it)] }?.let { return@map Match(e, it.id, How.PATH) }
            val name = e.fileName?.lowercase()?.let { fold(it) } ?: return@map Match(e, null, How.NONE)
            val same = byName[name]?.distinctBy { it.id }.orEmpty()
            when {
                same.isEmpty() -> Match(e, null, How.NONE)
                same.size == 1 -> {
                    val s = same[0]
                    val d = e.durationSec
                    if (d != null && s.durationMs > 0 && kotlin.math.abs(s.durationMs / 1000 - d) > 10) Match(e, s.id, How.NAME)
                    else Match(e, s.id, if (d != null) How.NAME_DURATION else How.NAME)
                }
                else -> {
                    val d = e.durationSec
                    val byDur = if (d != null) same.filter { it.durationMs > 0 && kotlin.math.abs(it.durationMs / 1000.0 - d) <= 3 } else same
                    val pool = byDur.ifEmpty { same }
                    val target = e.candidates.firstOrNull().orEmpty().lowercase().split('/').reversed()
                    val best = pool.maxBy { s -> s.path.orEmpty().lowercase().split('/').reversed().zip(target).takeWhile { (a, b) -> a == b }.count() }
                    Match(e, best.id, if (d != null && byDur.isNotEmpty()) How.NAME_DURATION else How.NAME)
                }
            }
        }
    }
}
