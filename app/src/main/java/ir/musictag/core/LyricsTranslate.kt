package ir.musictag.core

/**
 * Line-by-line lyrics translation (plain or LRC). Pure text helpers; the network client is [Translator].
 *
 * Three LRC layouts (see [TranslationLayout]): an untimed continuation line under the original
 * (default), both texts on the same timed line with a separator, or the 1.24 style of a second
 * timed line with the same timestamp. Detection and [remove] recognize all three, including files
 * already translated in 1.24. [relayout] switches between them without calling the translator.
 *
 * A `[tr:fa]` meta tag is also written; it is not required for detection.
 */
enum class TranslationLayout {
    /** `[mm:ss] English` then Persian on the next line with no timestamp. */
    CONTINUATION,
    /** `[mm:ss] English / فارسی`. */
    INLINE,
    /** 1.24: `[mm:ss] English` then `[mm:ss] فارسی` with the same stamp. */
    DUPLICATE_STAMP,
    ;

    val pref: String get() = when (this) {
        CONTINUATION -> "continuation"
        INLINE -> "inline"
        DUPLICATE_STAMP -> "duplicate"
    }

    companion object {
        fun fromPref(value: String?): TranslationLayout = when (value) {
            "inline" -> INLINE
            "duplicate" -> DUPLICATE_STAMP
            else -> CONTINUATION
        }
    }
}

object LyricsTranslate {
    const val MARKER = "[tr:fa]"
    const val TARGET = "fa"
    const val INLINE_SEP = " / "

    private val markerLine = Regex("""^\s*\[tr\s*:[^\]]*]\s*$""", RegexOption.IGNORE_CASE)
    private val lrcLine = Regex("""^((?:\[\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?])+)(.*)$""")
    private val lrcMeta = Regex(
        """^\s*\[(ar|ti|al|au|by|re|ve|length|offset|la|id|#)\s*:[^\]]*]\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val musicSymbols = Regex("""[♪♫♩♬\u2669\u266A\u266B\u266C\u266D\u266E\u266F]""")
    private val sectionWord = Regex(
        "(?i)^(instrumentals?|inst|intro|outro|chorus(?:es)?|verses?|bridges?|hooks?|solos?|spoken|music|breaks?|interludes?|repeats?|pause)$"
    )
    /** Space-slash or space-pipe between an original line and its translation. */
    private val inlineSep = Regex("""\s+[/|／]\s+""")

    fun isArabicScript(text: String): Boolean {
        var arabic = 0
        var latin = 0
        for (c in text) {
            if (c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\uFB50'..'\uFDFF' || c in '\uFE70'..'\uFEFF') arabic++
            else if (c in 'a'..'z' || c in 'A'..'Z') latin++
        }
        return arabic > 0 && arabic >= latin
    }

    /** Empty, already Persian/Arabic, LRC meta, or a non-lyric cue such as [instrumental] / ♪. */
    fun shouldSkip(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return true
        if (markerLine.matches(t) || lrcMeta.matches(t)) return true
        if (isArabicScript(t)) return true
        val stripped = musicSymbols.replace(t, " ").replace(Regex("""\s+"""), " ").trim()
        if (stripped.isEmpty()) return true
        val core = stripped
            .removeSurrounding("[", "]")
            .removeSurrounding("(", ")")
            .removeSurrounding("{", "}")
            .trim()
            .trim('.', '-', '*')
        return core.isEmpty() || sectionWord.matches(core)
    }

    data class TimedBits(val stamps: String, val text: String)

    fun splitTimed(raw: String): TimedBits? {
        val m = lrcLine.find(raw.trim()) ?: return null
        return TimedBits(m.groupValues[1], m.groupValues[2].trim())
    }

    fun isMarker(raw: String) = markerLine.matches(raw.trim())

    /**
     * If [text] is "English / فارسی" (or `|` / fullwidth slash), returns the two sides;
     * otherwise null. A bare slash without spaces (e.g. AC/DC) is not treated as a separator.
     */
    fun splitInline(text: String): Pair<String, String>? {
        val matches = inlineSep.findAll(text).toList()
        if (matches.isEmpty()) return null
        for (m in matches.reversed()) {
            val left = text.substring(0, m.range.first).trim()
            val right = text.substring(m.range.last + 1).trim()
            if (left.isNotEmpty() && right.isNotEmpty() && !isArabicScript(left) && isArabicScript(right))
                return left to right
        }
        return null
    }

    private fun normalize(text: String) = text.replace("\r\n", "\n").replace('\r', '\n')

    private fun nextNonBlank(lines: List<String>, after: Int): Int? =
        (after + 1 until lines.size).firstOrNull { lines[it].isNotBlank() }

    internal sealed class Seg {
        data class Keep(val raw: String) : Seg()
        data class Line(
            val stamps: String?,
            val original: String,
            val translation: String?,
        ) : Seg()
    }

    /** Walk the lyrics and group each original line with its translation, if any. */
    internal fun extract(text: String): List<Seg> {
        val lines = normalize(text).lines()
        val lrc = Lyrics.isLrc(text) || lines.any { splitTimed(it) != null }
        val out = ArrayList<Seg>(lines.size)
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            if (isMarker(raw)) { i++; continue }
            if (lrc) {
                val a = splitTimed(raw)
                if (a != null) {
                    val inline = splitInline(a.text)
                    if (inline != null) {
                        out.add(Seg.Line(a.stamps, inline.first, inline.second))
                        i++
                        continue
                    }
                    val next = nextNonBlank(lines, i)
                    val bTimed = next?.let { splitTimed(lines[it]) }
                    val nextText = next?.let { (bTimed?.text ?: lines[it].trim()) }.orEmpty()
                    val paired = next != null && !isArabicScript(a.text) && isArabicScript(nextText) &&
                        (bTimed == null || bTimed.stamps == a.stamps)
                    if (paired) {
                        out.add(Seg.Line(a.stamps, a.text, nextText))
                        i = next!! + 1
                    } else {
                        out.add(Seg.Line(a.stamps, a.text, null))
                        i++
                    }
                    continue
                }
                if (raw.isBlank() || lrcMeta.matches(raw.trim())) {
                    out.add(Seg.Keep(raw))
                    i++
                    continue
                }
            }
            val t = raw.trim()
            if (t.isEmpty() || (lrc && (lrcMeta.matches(t) || isMarker(t)))) {
                out.add(Seg.Keep(raw))
                i++
                continue
            }
            val inline = splitInline(t)
            if (inline != null) {
                out.add(Seg.Line(null, inline.first, inline.second))
                i++
                continue
            }
            val next = nextNonBlank(lines, i)
            val already = next != null && !isArabicScript(t) && !shouldSkip(t) && isArabicScript(lines[next].trim()) &&
                splitTimed(lines[next]) == null
            if (already) {
                out.add(Seg.Line(null, t, lines[next!!].trim()))
                i = next + 1
            } else {
                out.add(Seg.Line(null, t, null))
                i++
            }
        }
        return out
    }

    private fun emit(segs: List<Seg>, layout: TranslationLayout, addMarker: Boolean, asLrc: Boolean): String {
        val hasTr = segs.any { it is Seg.Line && it.translation != null }
        val out = ArrayList<String>(segs.size * 2)
        var pendingMarker = asLrc && addMarker && hasTr
        fun flushMarker() {
            if (pendingMarker) {
                out.add(MARKER)
                pendingMarker = false
            }
        }
        for (seg in segs) {
            when (seg) {
                is Seg.Keep -> out.add(seg.raw)
                is Seg.Line -> {
                    val tr = seg.translation?.trim()?.takeIf { it.isNotEmpty() && it != seg.original }
                    if (asLrc && seg.stamps != null) {
                        flushMarker()
                        when {
                            tr == null -> out.add("${seg.stamps} ${seg.original}")
                            layout == TranslationLayout.INLINE -> out.add("${seg.stamps} ${seg.original}$INLINE_SEP$tr")
                            layout == TranslationLayout.DUPLICATE_STAMP -> {
                                out.add("${seg.stamps} ${seg.original}")
                                out.add("${seg.stamps} $tr")
                            }
                            else -> {
                                out.add("${seg.stamps} ${seg.original}")
                                out.add(tr)
                            }
                        }
                    } else {
                        when {
                            tr == null -> out.add(seg.original)
                            layout == TranslationLayout.INLINE -> out.add("${seg.original}$INLINE_SEP$tr")
                            else -> {
                                out.add(seg.original)
                                out.add(tr)
                            }
                        }
                    }
                }
            }
        }
        if (pendingMarker) out.add(0, MARKER)
        return out.joinToString("\n").trimEnd()
    }

    /** True when the lyrics already have a line-by-line translation (any layout, or the marker). */
    fun hasTranslation(text: String): Boolean {
        val lines = normalize(text).lines()
        if (lines.any { isMarker(it) }) return true
        val segs = extract(text)
        val content = segs.filterIsInstance<Seg.Line>()
        if (content.isEmpty()) return false
        val pairs = content.count { it.translation != null }
        return pairs >= 1 && pairs * 2 >= content.size * 0.5
    }

    /**
     * Unique translatable lines, in file order. Lines already followed by a translation (in any
     * layout), and lines that [shouldSkip], are omitted.
     */
    fun linesToTranslate(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (seg in extract(text)) {
            if (seg is Seg.Line && seg.translation == null && !shouldSkip(seg.original)) out.add(seg.original)
        }
        return out.toList()
    }

    /**
     * Insert each translation using [layout]. Returns the original text unchanged when nothing
     * was inserted. Already-translated lines (any layout) are left alone.
     */
    fun apply(
        text: String,
        translations: Map<String, String>,
        layout: TranslationLayout = TranslationLayout.CONTINUATION,
        addMarker: Boolean = true,
    ): String {
        if (translations.isEmpty()) return text
        val segs = extract(text)
        var inserted = 0
        val filled = segs.map { seg ->
            if (seg is Seg.Line && seg.translation == null && !shouldSkip(seg.original)) {
                val tr = translations[seg.original]?.trim()?.takeIf { it.isNotEmpty() && it != seg.original }
                if (tr != null) {
                    inserted++
                    seg.copy(translation = tr)
                } else seg
            } else seg
        }
        if (inserted == 0) return text
        val asLrc = Lyrics.isLrc(text) || segs.any { it is Seg.Line && it.stamps != null }
        return emit(filled, layout, addMarker, asLrc)
    }

    /** Drops translation (any layout) and the `[tr:…]` marker, leaving the original lyrics. */
    fun remove(text: String): String {
        val segs = extract(text)
        val asLrc = Lyrics.isLrc(text) || segs.any { it is Seg.Line && it.stamps != null }
        val stripped = segs.map { seg ->
            if (seg is Seg.Line && seg.translation != null) seg.copy(translation = null) else seg
        }
        return emit(stripped, TranslationLayout.CONTINUATION, addMarker = false, asLrc = asLrc)
    }

    /**
     * Rebuilds existing translations in [layout] without calling the translator.
     * Returns the original text if there is no translation, or if the emitted text is unchanged.
     */
    fun relayout(text: String, layout: TranslationLayout): String {
        if (!hasTranslation(text)) return text
        val segs = extract(text)
        val asLrc = Lyrics.isLrc(text) || segs.any { it is Seg.Line && it.stamps != null }
        return emit(segs, layout, addMarker = true, asLrc = asLrc)
    }
}
