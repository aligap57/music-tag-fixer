package ir.musictag.core

/**
 * Removes download-site / promo junk from tag text ("[ PapilMusic.ir ]", "(www.site.com)", "@channel",
 * "Download from ...", "دانلود از ...", known site names). Real text is kept: band names with dots
 * ("Mr. Mister", "will.i.am", "t.A.T.u."), and brackets such as "(Live)" or "[Remix]".
 *
 * Rules are editable: one per line. A plain line is a site / channel name matched as a whole word
 * (with an optional domain ending, e.g. "MusicFa" also removes "MusicFa.com"). A line starting with
 * "re:" is a regular expression (case-insensitive). Empty lines and lines starting with "#" are ignored.
 */
class AdStripper(rules: List<String> = DEFAULT_RULES) {
    private val names: List<String>
    private val regexes: List<Regex>

    init {
        val n = ArrayList<String>(); val r = ArrayList<Regex>()
        for (raw in rules) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("re:", ignoreCase = true)) {
                runCatching { Regex(line.substring(3).trim(), setOf(RegexOption.IGNORE_CASE)) }.getOrNull()?.let { r.add(it) }
            } else n.add(line)
        }
        names = n; regexes = r
    }

    private val nameRe: Regex? = names.takeIf { it.isNotEmpty() }?.let { list ->
        val alts = list.sortedByDescending { it.length }.joinToString("|") { nameToPattern(it) }
        runCatching { Regex("(?<![\\p{L}\\p{N}])(?:www\\.)?(?:$alts)(?:\\.(?:$TLD))?(?![\\p{L}\\p{N}])", setOf(RegexOption.IGNORE_CASE)) }.getOrNull()
    }

    /** Cleans one tag value; returns the original when nothing looked like junk. Blank result = the whole value was junk. */
    fun clean(value: String?): String? {
        if (value == null) return null
        if (value.isBlank()) return value
        // Multi-line values (comments, tracklists): clean each line, drop lines that were only junk.
        if (value.contains('\n')) {
            val lines = value.split("\n")
            val out = lines.mapNotNull { l ->
                val c = cleanLine(l.trimEnd('\r'))
                if (c.isBlank() && l.isNotBlank()) null else c
            }
            val joined = out.joinToString("\n").trim('\n')
            return if (joined == value) value else joined
        }
        val c = cleanLine(value)
        return if (c == value.trim()) value else c
    }

    /** True when [clean] would change [value]. */
    fun hasJunk(value: String?): Boolean = value != null && clean(value) != value

    private fun cleanLine(line: String): String {
        var s = line
        // 1. Bracket groups whose content is junk: [ PapilMusic.ir ], (www.x.com), {@channel}, 【MusicFa】, «...».
        s = BRACKETS.replace(s) { m ->
            val inner = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: ""
            if (isJunk(inner)) " " else m.value
        }
        // 2. Promo phrases up to the end of the line (or the next separator / bracket).
        for (p in PROMO) s = p.replace(s, " ")
        // 3. User / custom regexes.
        for (r in regexes) s = r.replace(s, " ")
        // 4. Bare domains, URLs, e-mails, @handles, t.me links.
        s = URL.replace(s, " ")
        s = EMAIL.replace(s, " ")
        s = DOMAIN.replace(s, " ")
        s = HANDLE.replace(s, " ")
        // 5. Known site names as whole words.
        nameRe?.let { s = it.replace(s, " ") }
        if (s == line) return line.trim()
        return tidy(s, line)
    }

    private fun isJunk(inner: String): Boolean {
        val t = inner.trim()
        if (t.isEmpty()) return false
        if (URL.containsMatchIn(t) || EMAIL.containsMatchIn(t) || DOMAIN.containsMatchIn(t) || HANDLE.containsMatchIn(t)) return true
        if (PROMO.any { it.containsMatchIn(t) }) return true
        if (regexes.any { it.containsMatchIn(t) }) return true
        nameRe?.let { if (it.containsMatchIn(t)) return true }
        return false
    }

    private fun tidy(s0: String, original: String): String {
        var s = s0
        // Empty brackets left behind, then repeated separators.
        repeat(2) { s = EMPTY_BRACKETS.replace(s, " ") }
        s = SPACES.replace(s, " ")
        s = REPEATED_SEP.replace(s) { m -> " " + m.value.trim().first() + " " }
        s = SPACES.replace(s, " ").trim()
        s = s.trim { it in EDGE }.trim()
        if (s.isEmpty()) return ""
        // Nothing removed: keep the exact original spacing.
        return if (SPACES.replace(original, " ").trim() == s) original.trim() else s
    }

    companion object {
        /** Domain endings treated as websites. Kept short on purpose ("am", "is", "it"... appear in real names). */
        const val TLD = "com|net|org|ir|info|biz|xyz|top|site|online|website|io|me|cc|ws|tv|fm|club|pro|link|app|co|live|music|ru|eu|in"

        val DEFAULT_RULES: List<String> = listOf(
            "# Site / channel names (one per line). Lines starting with re: are regular expressions.",
            "PapilMusic", "MusicFa", "Music-Fa", "Mp3Lyrics", "RozMusic", "MusicDel", "UpMusics", "UpMusic", "NicMusic",
            "Ganja2Music", "IranSongs", "BiaMusic", "MahanMusic", "Musicema", "Avang Music", "TehranMelody", "Melodyfa",
            "WikiSeda", "Mp3Pars", "AhangeMan", "Ahangestan", "ParsMusic", "Bia2", "Bia2Music", "Radio Javan", "RadioJavan",
            "Nex1Music", "Nex1", "MusicBaran", "SarzaminDownload", "Downloadha", "Mihanmusic", "Funmusic", "Mp3Skull",
            "Mp3Juices", "Zippyshare", "Mp3Clan", "MyFreeMp3", "SongsPK", "DjPunjab", "Mr-Jatt", "MrJatt", "Ganool",
            "پاپیل موزیک", "موزیک فا", "رز موزیک", "نیک موزیک", "آهنگستان", "بیا موزیک",
        )

        /** Android's regex engine (ICU) is stricter than the JVM's: a built-in pattern that fails must never crash the app. */
        private fun rx(p: String, vararg o: RegexOption): Regex =
            runCatching { Regex(p, o.toSet()) }.getOrElse { Regex("(?!)") }

        private const val OPEN = "\\[\\(\\{【«<"
        private val BRACKETS = rx("\\[([^\\[\\]]*)\\]|\\(([^\\(\\)]*)\\)|\\{([^\\{\\}]*)\\}|【([^【】]*)】|«([^«»]*)»|<([^<>]*)>")
        private val EMPTY_BRACKETS = rx("\\[\\s*[\\-_|:.,~]*\\s*\\]|\\(\\s*[\\-_|:.,~]*\\s*\\)|\\{\\s*\\}|【\\s*】|«\\s*»|<\\s*>")
        private val URL = rx("(?:https?://|www\\.)\\S+|\\bt\\.me/\\S+", RegexOption.IGNORE_CASE)
        private val EMAIL = rx("[\\w.+\\-]+@[\\w\\-]+(?:\\.[\\w\\-]+)+")
        /** label(.label).tld, label at least 2 chars and containing a letter; not "Mr. X" (space) or "will.i.am" (tld list). */
        private val DOMAIN = rx("(?<![\\p{L}\\p{N}@.])(?:[\\p{L}\\p{N}][\\p{L}\\p{N}\\-]*\\.)*[\\p{L}\\p{N}][\\p{L}\\p{N}\\-]+\\.(?:$TLD)(?:/\\S*)?(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE)
        private val HANDLE = rx("(?<![\\p{L}\\p{N}_])@[A-Za-z][A-Za-z0-9_]{2,}")
        private const val TAIL = "[^\\[\\]\\(\\)\\{\\}【】«»\\n|]*"
        private val PROMO = listOf(
            rx("\\b(?:free\\s+)?download(?:ed)?\\s+(?:from|at|on|by|in)\\b$TAIL", RegexOption.IGNORE_CASE),
            rx("\\b(?:free|direct)\\s+download\\b$TAIL", RegexOption.IGNORE_CASE),
            rx("\\b(?:uploaded|ripped|encoded)\\s+by\\b$TAIL", RegexOption.IGNORE_CASE),
            rx("\\b(?:join|follow)\\s+(?:us|our\\s+channel)\\b$TAIL", RegexOption.IGNORE_CASE),
            rx("\\btelegram\\s*(?:channel|:)$TAIL", RegexOption.IGNORE_CASE),
            rx("\\b(?:visit|www)\\s*:$TAIL", RegexOption.IGNORE_CASE),
            rx("(?:دانلود|دریافت)\\s+(?:از|در|رایگان|آهنگ\\s+از|مستقیم)$TAIL"),
            rx("(?:کانال|تلگرام|اینستاگرام|سایت|وبسایت|وب‌سایت)(?:\\s+(?:تلگرام|اینستاگرام|ما|رسمی))*\\s*[:：]$TAIL"),
            rx("(?:عضو|جوین)\\s+(?:کانال|شوید)$TAIL"),
            rx("منتشر\\s+شده\\s+(?:در|توسط)$TAIL"),
        )
        private val SPACES = rx("[ \\t\\u00A0]+")
        private val REPEATED_SEP = rx("(?:\\s*[\\-|–—~:_/]\\s*){2,}")
        private val EDGE = charArrayOf('-', '|', '–', '—', '~', ':', '_', '/', ',', '،', '.', '•', '*', '+', ' ', '\u200c', '\u200f', '\u200e')

        private fun nameToPattern(name: String): String {
            // Letters/digits literal; spaces, dashes and dots between words are optional / interchangeable.
            val parts = name.trim().split(Regex("[\\s\\-_.]+")).filter { it.isNotEmpty() }.map { Regex.escape(it) }
            return parts.joinToString("[\\s\\-_.]?")
        }

        fun parseRules(text: String): List<String> = text.split("\n").map { it.trimEnd('\r') }
    }
}
