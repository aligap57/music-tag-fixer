package ir.musictag.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder

object Lyrics {
    private const val LRCLIB = "https://lrclib.net/api"
    private val lrcLine = Regex("^((?:\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?])+)(.*)$")
    private val stamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")

    /** HTTP GET used for LRCLIB (replaced in tests). */
    @Volatile var lrclibGet: (String) -> HttpResponse = { url ->
        Http.request(url, headers = mapOf("Lrclib-Client" to "MusicTagFixer/1.10"), timeoutMs = 15000)
    }
    /** At most this many LRCLIB requests per song. */
    const val MAX_LRCLIB_CALLS = 6
    /** Synced lyrics must be within this many seconds of the file. */
    const val SYNCED_DURATION_TOLERANCE = 8.0

    private fun hasSynced(o: JSONObject?) = o != null && o.opt("syncedLyrics") is String && o.optString("syncedLyrics").isNotBlank()
    private fun hasPlain(o: JSONObject?) = o != null && o.opt("plainLyrics") is String && o.optString("plainLyrics").isNotBlank()

    /** Title without version / bracket / feat. / bitrate / track number noise: "02 Asal (Live) [320]" -> "Asal". */
    fun cleanTitle(t: String): String {
        var s = t.replace('_', ' ')
        s = s.replace(Regex("[\\[({【][^\\])}】]*[\\])}】]"), " ")
        s = s.replace(Regex("(?i)\\s+[-–—]\\s+.*\\b(mix|edit|version|remaster(ed)?|remix|live|acoustic|instrumental|radio|extended|original)\\b.*$"), " ")
        s = s.replace(Regex("(?i)\\s(feat\\.?|ft\\.?|featuring)\\s.*$"), " ")
        s = s.replace(Regex("(?i)\\b(original mix|extended mix|radio edit|remastered|remaster|live|official( audio| video)?|\\d{3}\\s?kbps|320|128)\\b"), " ")
        s = s.replace(Regex("^\\s*\\d{1,3}\\s*[-.)_]?\\s+(?=\\S)"), "")
        return s.replace(Regex("\\s+"), " ").trim(' ', '-', '.', '|').ifEmpty { t.trim() }
    }

    /** Main artist only: "Ebi feat. X", "Ebi & Shohreh" -> "Ebi". */
    private fun mainArtist(a: String) = MatchCheck.artists(a).firstOrNull() ?: a

    /**
     * Name variants to search with, in order: final tags; Latin / English names (file name, catalog names,
     * alias table, transliteration of Persian); each also with a cleaned title. Deduplicated.
     */
    fun nameVariants(info: TrackInfo, fileName: String? = null): List<Pair<String, String>> {
        val out = LinkedHashMap<String, Pair<String, String>>()
        fun add(a: String?, t: String?) {
            val artist = a?.trim()?.takeIf { it.isNotEmpty() && it != "<unknown>" } ?: return
            val title = t?.trim()?.takeIf { it.isNotEmpty() } ?: return
            for ((x, y) in listOf(artist to title, mainArtist(artist) to cleanTitle(title))) {
                val k = Text.norm(x) + "\u0000" + Text.norm(y)
                if (x.isNotBlank() && y.isNotBlank() && k !in out) out[k] = x to y
            }
        }
        add(info.artist, info.title)
        fileName?.let { FileNameParser.parse(it) }?.let { (a, t) -> if (a != null && MatchCheck.meaningful(a) && MatchCheck.meaningful(t)) add(a, t) }
        info.altNames.forEach { add(it.first, it.second) }
        val a = info.artist; val t = info.title
        if (a != null && t != null && (Persian.isPersian(a) || Persian.isPersian(t))) {
            add(Persian.latinArtist(mainArtist(a)), Persian.romanize(cleanTitle(t)))
        }
        return out.values.toList()
    }

    /** Remembers a catalog's Latin spelling of the same track when the result itself is in Persian script. */
    fun noteAltName(info: TrackInfo, artist: String?, title: String?) {
        val a = artist?.trim().orEmpty(); val t = title?.trim().orEmpty()
        if (a.isEmpty() || t.isEmpty() || !isLatin(a) || !isLatin(t)) return
        if (!Persian.isPersian(info.artist.orEmpty()) && !Persian.isPersian(info.title.orEmpty())) return
        if (!MatchCheck.titleMatches(info.title, t) || !MatchCheck.artistMatches(info.artist, a)) return
        if (info.altNames.none { Text.norm(it.first) == Text.norm(a) && Text.norm(it.second) == Text.norm(t) } && info.altNames.size < 3)
            info.altNames.add(a to t)
    }

    private fun isLatin(s: String) = s.any { it in 'a'..'z' || it in 'A'..'Z' } && !Persian.isPersian(s)

    /**
     * Fills synced lyrics (and plain lyrics if Shazam had none) from LRCLIB, trying several name variants
     * (see [nameVariants]) with /get, /search (artist + track) and /search?q=, at most [MAX_LRCLIB_CALLS] requests.
     * Synced lyrics only from a result within [SYNCED_DURATION_TOLERANCE] s of the file; otherwise plain lyrics
     * of the best name match. Shazam lyrics are kept as the plain text when present.
     */
    fun fetchLrclib(info: TrackInfo, fileName: String? = null) {
        if (info.artist == null || info.title == null) return
        val variants = nameVariants(info, fileName)
        // Request plan: exact /get for the tags, then per variant a field search; a free-text search for Latin variants.
        val urls = LinkedHashSet<String>()
        variants.firstOrNull()?.let { (a, t) ->
            val q = StringBuilder("$LRCLIB/get?artist_name=").append(enc(a)).append("&track_name=").append(enc(t))
            info.album?.let { q.append("&album_name=").append(enc(it)) }
            info.durationSec?.let { q.append("&duration=").append(it) }
            urls.add(q.toString())
        }
        val latinFirst = variants.sortedBy { if (isLatin(it.first) && isLatin(it.second)) 0 else 1 }
        variants.firstOrNull()?.let { (a, t) -> urls.add("$LRCLIB/search?track_name=${enc(t)}&artist_name=${enc(a)}") }
        for ((a, t) in latinFirst) {
            urls.add("$LRCLIB/search?track_name=${enc(t)}&artist_name=${enc(a)}")
            if (isLatin(a) && isLatin(t)) urls.add("$LRCLIB/search?q=${enc("$a $t")}")
        }
        val dur = info.durationSec?.toDouble()
        val found = ArrayList<JSONObject>()
        fun nameScore(o: JSONObject): Double {
            val rt = o.optString("trackName"); val ra = o.optString("artistName")
            return variants.maxOf { (a, t) ->
                val ts = maxOf(MatchCheck.similarity(cleanTitle(t), cleanTitle(rt)), MatchCheck.similarity(t, rt))
                val asim = if (MatchCheck.artistMatches(a, ra)) 1.0 else MatchCheck.similarity(a, ra)
                if (ts < 0.7 || asim < 0.5) 0.0 else ts * 0.6 + asim * 0.4
            }
        }
        fun durOk(o: JSONObject): Boolean {
            val d = o.optDouble("duration", 0.0)
            return dur == null || (d > 0 && kotlin.math.abs(d - dur) <= SYNCED_DURATION_TOLERANCE)
        }
        fun goodSynced() = found.any { hasSynced(it) && !it.optBoolean("instrumental") && durOk(it) && nameScore(it) > 0 }
        var calls = 0
        for (url in urls) {
            if (calls >= MAX_LRCLIB_CALLS) break
            CancelToken.checkCurrent()
            calls++
            val r = try { lrclibGet(url) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (_: Exception) { continue }
            if (r.code != 200) continue
            val txt = r.text.trim()
            try {
                if (txt.startsWith("[")) { val arr = JSONArray(txt); for (k in 0 until arr.length()) arr.optJSONObject(k)?.let { found.add(it) } }
                else if (txt.startsWith("{")) found.add(JSONObject(txt))
            } catch (_: Exception) { continue }
            if (goodSynced()) break
        }
        val named = found.filter { nameScore(it) > 0 && !it.optBoolean("instrumental") }
        val syncedPick = named.filter { hasSynced(it) && durOk(it) }
            .maxWithOrNull(compareBy<JSONObject>({ nameScore(it) }, { -kotlin.math.abs(it.optDouble("duration", 0.0) - (dur ?: 0.0)) }))
        // No close-duration synced match: plain lyrics only, from the best name match (closest duration among equals).
        val plainPick = syncedPick ?: named.filter { hasPlain(it) }
            .maxWithOrNull(compareBy<JSONObject>({ nameScore(it) }, { if (durOk(it)) 1 else 0 }))
        val b = plainPick ?: return
        val synced = if (syncedPick != null) b.optString("syncedLyrics") else null
        val plain = if (hasPlain(b)) b.optString("plainLyrics") else null
        if (synced != null) info.syncedLyrics = synced.trim()
        if (info.plainLyrics == null && plain != null) {
            info.plainLyrics = plain.trim(); info.lyricsSource = "lrclib"
        } else if (info.lyricsSource == null && synced != null) info.lyricsSource = "lrclib"
        if (synced != null && info.lyricsSource == "shazam") info.lyricsSource = "shazam+lrclib"
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** (timeMs, text) pairs from LRC text, sorted by time. */
    fun parseLrc(lrc: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var groupStart = -1
        var groupCount = 0
        fun flush() { groupStart = -1; groupCount = 0 }
        fun stampMs(st: MatchResult): Int {
            val min = st.groupValues[1].toInt(); val sec = st.groupValues[2].toInt()
            val frac = st.groupValues[3]
            val extra = when (frac.length) { 0 -> 0; 1 -> frac.toInt() * 100; 2 -> frac.toInt() * 10; else -> frac.take(3).toInt() }
            return (min * 60 + sec) * 1000 + extra
        }
        for (raw in lrc.lines()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || lrcMetaLine(trimmed)) { flush(); continue }
            val m = lrcLine.find(trimmed)
            if (m != null) {
                val text = m.groupValues[2].trim()
                val before = out.size
                for (st in stamp.findAll(m.groupValues[1])) out.add(stampMs(st) to text)
                groupStart = before
                groupCount = out.size - before
                if (groupCount == 0) flush()
                continue
            }
            // Untimed non-meta line: attach as a continuation of the previous timed entry
            // (so a Persian translation under an English line shares one SYLT timestamp).
            if (groupCount > 0) {
                for (i in groupStart until groupStart + groupCount) {
                    val (ms, text) = out[i]
                    out[i] = ms to (text + "\n" + trimmed)
                }
            }
        }
        return out.sortedBy { it.first }
    }

    private val lrcTimed = Regex("^\\s*\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?]")
    private val lrcMeta = Regex("^\\s*\\[(ar|ti|al|au|by|re|ve|length|offset|la|id|#)\\s*:[^\\]]*]\\s*$", RegexOption.IGNORE_CASE)
    private val trMarker = Regex("^\\s*\\[tr\\s*:[^\\]]*]\\s*$", RegexOption.IGNORE_CASE)
    private fun lrcMetaLine(t: String) = lrcMeta.matches(t) || trMarker.matches(t)

    /**
     * LRC text: at least 2 timestamped lines, and most non-empty lines are timestamped,
     * LRC meta (including `[tr:fa]`), or untimed continuation lines under a timed line
     * (so a Persian translation under an English line still counts as LRC).
     */
    fun isLrc(text: String): Boolean {
        var timed = 0
        var structured = 0
        var nonempty = 0
        var prevTimedOrCont = false
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) { prevTimedOrCont = false; continue }
            nonempty++
            when {
                lrcTimed.containsMatchIn(line) -> { timed++; structured++; prevTimedOrCont = true }
                lrcMetaLine(line) -> { structured++; prevTimedOrCont = false }
                prevTimedOrCont -> structured++
                else -> prevTimedOrCont = false
            }
        }
        return timed >= 2 && structured >= (nonempty * 0.6)
    }

    /** "per" if the text is mostly Persian/Arabic script, else "eng" (USLT / SYLT language). */
    fun languageOf(text: String): String {
        var arabic = 0; var latin = 0
        for (c in text) {
            if (c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF') arabic++
            else if (c in 'a'..'z' || c in 'A'..'Z') latin++
        }
        return if (arabic > 0 && arabic >= latin) "per" else "eng"
    }

    /** Manual editor input -> (plain text without timestamps, LRC text or null). Blank = remove. */
    fun fromEditor(text: String): Pair<String, String?>? {
        val t = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (t.isEmpty()) return null
        if (isLrc(t)) {
            val plain = lrcToPlain(t)
            return plain.ifBlank { t } to t
        }
        return t to null
    }

    fun lrcToPlain(lrc: String): String = parseLrc(lrc).joinToString("\n") { it.second }.trim()

    /**
     * Drops LRC timestamps and metadata tags ([ar:], [ti:], …), leaving the lyric lines.
     * Multiple timestamps on one line become a single plain line.
     */
    fun toPlainLyrics(text: String): String {
        val out = ArrayList<String>()
        for (raw in text.replace("\r\n", "\n").replace('\r', '\n').lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            if (lrcMetaLine(t)) continue
            val s = wordStamp.replace(stampAll.replace(t, " "), " ").replace(Regex("\\s+"), " ").trim()
            if (s.isNotEmpty()) out.add(s)
        }
        return out.joinToString("\n")
    }

    private val stampAll = Regex("\\[\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?]")
    /** Enhanced-LRC word stamps such as `<00:12.34>`. */
    private val wordStamp = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")

    /** True when any line carries an LRC timestamp (line or word) or an LRC header like `[ar:...]`. */
    fun hasTimestamps(text: String): Boolean = text.lineSequence().any { raw ->
        val t = raw.trim()
        t.isNotEmpty() && (stampAll.containsMatchIn(t) || wordStamp.containsMatchIn(t) || lrcMetaLine(t))
    }

    /**
     * Text for a plain lyrics field (ID3 USLT, or the m4a / flac lyrics field when LRC is not wanted there):
     * never contains LRC timestamps or headers. Text without any is returned as it is (blank lines kept).
     */
    fun plainForField(text: String): String {
        val t = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        return if (hasTimestamps(t)) toPlainLyrics(t) else t
    }

    /** Formats (timeMs, text) lines as LRC, hundredths of a second. */
    fun formatLrc(lines: List<Pair<Int, String>>): String = lines.joinToString("\n") { (ms, text) ->
        val clamped = ms.coerceAtLeast(0)
        val m = clamped / 60000
        val s = (clamped % 60000) / 1000
        val cs = (clamped % 1000) / 10
        java.lang.String.format(java.util.Locale.ROOT, "[%02d:%02d.%02d] %s", m, s, cs, text)
    }

    /**
     * Moves every line and word timestamp by [deltaMs]. A negative delta makes the lyric
     * hit earlier, which is how a positive playback offset (lyrics ahead of the clock) is saved.
     * Meta headers and untimed continuation lines stay as they are.
     */
    fun shiftTimestamps(text: String, deltaMs: Int): String {
        if (deltaMs == 0) return text
        fun stamp(min: Int, sec: Int, frac: String): String {
            val extra = when (frac.length) { 0 -> 0; 1 -> frac.toInt() * 100; 2 -> frac.toInt() * 10; else -> frac.take(3).toInt() }
            val ms = ((min * 60 + sec) * 1000 + extra + deltaMs).coerceAtLeast(0)
            val m = ms / 60000
            val s = (ms % 60000) / 1000
            val cs = (ms % 1000) / 10
            return java.lang.String.format(java.util.Locale.ROOT, "%02d:%02d.%02d", m, s, cs)
        }
        val line = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
        val word = Regex("<(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?>")
        val shiftedLines = line.replace(text) { m -> "[${stamp(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3])}]" }
        return word.replace(shiftedLines) { m -> "<${stamp(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3])}>" }
    }

    /**
     * Parses a SYLT lyric payload (encoding 0=ISO-8859-1, 1=UTF-16 with BOM, 2=UTF-16BE, 3=UTF-8).
     * Each entry is a null-terminated string followed by a 4-byte big-endian timestamp (ms when format=2).
     */
    fun parseSylt(data: ByteArray, encoding: Int = 1): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var i = 0
        // jaudiotagger sometimes prefixes a leftover 0x00 from an empty description.
        if (data.isNotEmpty() && data[0] == 0.toByte() && encoding != 0 && encoding != 3) {
            if (data.size >= 2 && data[1] != 0.toByte() && data[1] != 0xFF.toByte() && data[1] != 0xFE.toByte()) {
                i = 1
            } else if (data.size >= 3 && data[1] == 0xFF.toByte() && data[2] == 0xFE.toByte()) {
                i = 1
            } else if (data.size >= 3 && data[1] == 0xFE.toByte() && data[2] == 0xFF.toByte()) {
                i = 1
            }
        }
        fun ts(): Int? {
            if (i + 4 > data.size) return null
            val v = ((data[i].toInt() and 0xFF) shl 24) or ((data[i + 1].toInt() and 0xFF) shl 16) or
                ((data[i + 2].toInt() and 0xFF) shl 8) or (data[i + 3].toInt() and 0xFF)
            i += 4
            return v
        }
        if (encoding == 1 || encoding == 2) {
            while (i < data.size) {
                var be = encoding == 2
                if (i + 1 < data.size) {
                    val b0 = data[i]; val b1 = data[i + 1]
                    if (b0 == 0xFF.toByte() && b1 == 0xFE.toByte()) { be = false; i += 2 }
                    else if (b0 == 0xFE.toByte() && b1 == 0xFF.toByte()) { be = true; i += 2 }
                }
                val start = i
                while (i + 1 < data.size && !(data[i] == 0.toByte() && data[i + 1] == 0.toByte())) i += 2
                if (i + 1 >= data.size && i < data.size) break
                val bytes = if (i >= start) data.copyOfRange(start, i) else ByteArray(0)
                val text = String(bytes, if (be) Charsets.UTF_16BE else Charsets.UTF_16LE).trim()
                i += 2
                val t = ts() ?: break
                if (text.isNotEmpty() || t >= 0) out.add(t to text)
            }
        } else {
            val cs = if (encoding == 3) Charsets.UTF_8 else Charsets.ISO_8859_1
            while (i < data.size) {
                val start = i
                while (i < data.size && data[i] != 0.toByte()) i++
                val text = String(data.copyOfRange(start, i), cs).trim()
                if (i < data.size) i++
                val t = ts() ?: break
                if (text.isNotEmpty() || t >= 0) out.add(t to text)
            }
        }
        return out
    }

    sealed class SyncedFetch {
        data class Found(val lrc: String) : SyncedFetch()
        data object NotFound : SyncedFetch()
        data object NetworkError : SyncedFetch()
    }

    /**
     * Looks up synced lyrics on LRCLIB only (no Shazam, no audio), using the same name variants
     * and [SYNCED_DURATION_TOLERANCE] as [fetchLrclib]. Returns [SyncedFetch.Found] only when a
     * close-duration synced result exists.
     */
    fun fetchSyncedLyrics(info: TrackInfo, fileName: String? = null): SyncedFetch {
        if (info.artist.isNullOrBlank() || info.title.isNullOrBlank()) return SyncedFetch.NotFound
        var ok = 0
        var err = 0
        val prev = lrclibGet
        lrclibGet = { url ->
            try {
                val r = prev(url)
                if (r.code > 0) ok++ else err++
                r
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                err++
                throw e
            }
        }
        try {
            val copy = info.copy(syncedLyrics = null)
            fetchLrclib(copy, fileName)
            val lrc = copy.syncedLyrics?.trim()?.takeIf { it.isNotEmpty() }
            if (lrc != null) return SyncedFetch.Found(lrc)
            return if (ok == 0 && err > 0) SyncedFetch.NetworkError else SyncedFetch.NotFound
        } finally {
            lrclibGet = prev
        }
    }

    /** SYLT content: UTF-16 (BOM) null-terminated text + 32-bit big-endian ms timestamp per line. */
    fun syltBytes(lines: List<Pair<Int, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((ms, text) in lines) {
            out.write(0xFF); out.write(0xFE)
            out.write(text.toByteArray(Charsets.UTF_16LE))
            out.write(0); out.write(0)
            out.write((ms ushr 24) and 0xFF); out.write((ms ushr 16) and 0xFF)
            out.write((ms ushr 8) and 0xFF); out.write(ms and 0xFF)
        }
        return out.toByteArray()
    }
}

/** Persian -> Latin for lyrics search: alias table of well-known artists, and a rough romanization otherwise. */
object Persian {
    private val script = Regex("[\\u0600-\\u06FF]")
    fun isPersian(s: String) = script.containsMatchIn(s)

    /** Normalized Persian name -> usual Latin spelling. */
    private val aliases: Map<String, String> = listOf(
        "ابی" to "Ebi", "گوگوش" to "Googoosh", "داریوش" to "Dariush", "هایده" to "Hayedeh", "مهستی" to "Mahasti",
        "معین" to "Moein", "شادمهر عقیلی" to "Shadmehr Aghili", "شادمهر" to "Shadmehr Aghili", "محسن یگانه" to "Mohsen Yeganeh",
        "محسن چاوشی" to "Mohsen Chavoshi", "سیاوش قمیشی" to "Siavash Ghomayshi", "فرامرز اصلانی" to "Faramarz Aslani",
        "ستار" to "Sattar", "حمید هیراد" to "Hamid Hiraad", "بنیامین بهادری" to "Benyamin Bahadori", "بنیامین" to "Benyamin Bahadori",
        "رضا صادقی" to "Reza Sadeghi", "احسان خواجه امیری" to "Ehsan Khajeh Amiri", "علیرضا افتخاری" to "Alireza Eftekhari",
        "محمدرضا شجریان" to "Mohammad Reza Shajarian", "همایون شجریان" to "Homayoun Shajarian", "شهرام ناظری" to "Shahram Nazeri",
        "اندی" to "Andy", "لیلا فروهر" to "Leila Forouhar", "شهره" to "Shohreh", "حبیب" to "Habib", "ویگن" to "Viguen",
        "مرتضی پاشایی" to "Morteza Pashaei", "بهنام بانی" to "Behnam Bani", "سیروان خسروی" to "Sirvan Khosravi",
        "یاس" to "Yas", "حامد همایون" to "Hamed Homayoun", "محسن ابراهیم زاده" to "Mohsen Ebrahimzadeh", "مازیار فلاحی" to "Maziar Fallahi",
        "شهیار قنبری" to "Shahyar Ghanbari", "فریدون فرخزاد" to "Fereydoun Farrokhzad", "عارف" to "Aref", "فرهاد" to "Farhad",
        "پویا بیاتی" to "Pouya Bayati", "امید" to "Omid", "مارتیک" to "Martik", "سیاوش" to "Siavash", "کامران و هومن" to "Kamran & Hooman",
        "سامی بیگی" to "Sami Beigi", "رضا بهرام" to "Reza Bahram", "میثم ابراهیمی" to "Meysam Ebrahimi", "ماکان بند" to "Macan Band",
        "تتلو" to "Amir Tataloo", "امیر تتلو" to "Amir Tataloo", "شجریان" to "Mohammad Reza Shajarian", "هوروش بند" to "Hoorosh Band",
        "ناصر عبداللهی" to "Naser Abdollahi", "مهراد جم" to "Mehrad Hidden", "علی لهراسبی" to "Ali Lohrasbi", "قمیشی" to "Siavash Ghomayshi",
    ).associate { Text.norm(it.first) to it.second }

    fun latinArtist(name: String): String = aliases[Text.norm(name)] ?: romanize(name)

    private val consonants = mapOf(
        'ب' to "b", 'پ' to "p", 'ت' to "t", 'ث' to "s", 'ج' to "j", 'چ' to "ch", 'ح' to "h", 'خ' to "kh", 'د' to "d", 'ذ' to "z",
        'ر' to "r", 'ز' to "z", 'ژ' to "zh", 'س' to "s", 'ش' to "sh", 'ص' to "s", 'ض' to "z", 'ط' to "t", 'ظ' to "z", 'غ' to "gh",
        'ف' to "f", 'ق' to "gh", 'ک' to "k", 'ك' to "k", 'گ' to "g", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ه' to "h", 'ة' to "h",
    )

    /**
     * Rough romanization (short vowels are not written in Persian, "a" is assumed between consonants):
     * عسل -> Asal, دریا -> Darya, گوگوش -> Googoosh, ستاره -> Setare? (gets "Satare"; fine for fuzzy search / matching).
     */
    fun romanize(s: String): String {
        val words = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return words.joinToString(" ") { w -> if (!isPersian(w)) w else word(Text.norm(w).replace(" ", "")).replaceFirstChar { it.uppercase() } }
    }

    private fun word(w: String): String {
        val b = StringBuilder()
        var prevConsonant = false
        val n = w.length
        for ((i, c) in w.withIndex()) {
            val last = i == n - 1
            when {
                c == 'ا' || c == 'آ' || c == 'أ' -> { b.append(if (i == 0 && c == 'ا' && n > 1 && w[1] in "یي") "e" else "a"); prevConsonant = false }
                c == 'ع' -> { if (i == 0) b.append("a") else if (prevConsonant && !last) b.append("a"); prevConsonant = false }
                c == 'و' -> {
                    if (i == 0) { b.append("v"); prevConsonant = true }
                    else if (i + 1 < n && w[i + 1] == 'ا') { b.append("v"); prevConsonant = true }
                    else { b.append("oo"); prevConsonant = false }
                }
                c == 'ی' || c == 'ي' || c == 'ى' || c == 'ئ' -> {
                    if (i == 0 || (i + 1 < n && w[i + 1] == 'ا')) { b.append("y"); prevConsonant = true }
                    else { b.append("i"); prevConsonant = false }
                }
                c == 'ه' && last && i > 0 -> { b.append(if (prevConsonant) "eh" else "h"); prevConsonant = false }
                consonants.containsKey(c) -> {
                    if (prevConsonant) b.append("a")
                    b.append(consonants.getValue(c)); prevConsonant = true
                }
                c.isLetterOrDigit() && !isPersian(c.toString()) -> { b.append(c); prevConsonant = false }
                else -> {}
            }
        }
        return b.toString()
    }
}
