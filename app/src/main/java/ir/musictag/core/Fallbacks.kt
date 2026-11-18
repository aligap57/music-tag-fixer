package ir.musictag.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Locale
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

/** Multipart/form-data body builder. */
class Multipart {
    val boundary = "----MusicTagFixer" + UUID.randomUUID().toString().replace("-", "")
    private val out = ByteArrayOutputStream()
    fun field(name: String, value: String) = apply {
        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
    }
    fun file(name: String, filename: String, mime: String, data: ByteArray) = apply {
        out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$filename\"\r\nContent-Type: $mime\r\n\r\n".toByteArray())
        out.write(data); out.write("\r\n".toByteArray())
    }
    fun build(): ByteArray { out.write("--$boundary--\r\n".toByteArray()); return out.toByteArray() }
    val contentType get() = "multipart/form-data; boundary=$boundary"
}

object Wav {
    fun fromPcm16Mono(pcm: ShortArray, rate: Int): ByteArray {
        val data = pcm.size * 2
        val b = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        for (s in pcm) b.putShort(s)
        return b.array()
    }
}

/** AcoustID + MusicBrainz (needs the user's free AcoustID application key). */
object AcoustId {
    fun lookup(apiKey: String, fingerprint: String, durationSec: Int): TrackInfo? {
        val body = "client=${enc(apiKey)}&format=json&meta=${enc("recordings releases releasegroups")}" +
            "&duration=$durationSec&fingerprint=${enc(fingerprint)}"
        val r = Http.request("https://api.acoustid.org/v2/lookup", "POST",
            headers = mapOf("Content-Type" to "application/x-www-form-urlencoded"), body = body.toByteArray())
        return parse(JSONObject(r.text))
    }

    fun parse(data: JSONObject): TrackInfo? {
        if (data.optString("status") != "ok") {
            val msg = data.optJSONObject("error")?.optString("message") ?: "AcoustID error"
            throw RecognitionServiceException("AcoustID: $msg")
        }
        val results = data.optJSONArray("results") ?: return null
        val best = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
            .filter { it.optJSONArray("recordings")?.length() ?: 0 > 0 }
            .maxByOrNull { it.optDouble("score", 0.0) } ?: return null
        if (best.optDouble("score", 0.0) < 0.5) return null
        val rec = best.getJSONArray("recordings").getJSONObject(0)
        val title = rec.optString("title").trim()
        val artists = rec.optJSONArray("artists")
        val artist = if (artists == null) "" else (0 until artists.length()).mapNotNull { artists.optJSONObject(it)?.optString("name") }
            .filter { it.isNotBlank() }.joinToString(" & ")
        if (title.isEmpty() || artist.isEmpty()) return null
        val info = TrackInfo(title = title, artist = artist, source = "acoustid")
        if (rec.has("duration")) info.durationSec = rec.optInt("duration")
        val releases = rec.optJSONArray("releases")
        if (releases != null && releases.length() > 0) {
            val list = (0 until releases.length()).mapNotNull { releases.optJSONObject(it) }
            val rel = list.maxByOrNull {
                (if (it.optString("status").equals("official", true)) 4 else 0) + (if (it.has("date")) 1 else 0)
            }!!
            info.album = rel.optString("title").takeIf { it.isNotBlank() }
            info.year = Text.extractYear(rel.optJSONObject("date")?.optInt("year")?.takeIf { it > 0 }?.toString())
            rel.optString("id").takeIf { it.isNotBlank() }?.let { info.coverUrl = "https://coverartarchive.org/release/$it/front" }
        } else rec.optJSONArray("releasegroups")?.optJSONObject(0)?.let { rg ->
            info.album = rg.optString("title").takeIf { it.isNotBlank() }
        }
        return info
    }
}

/** AudD (needs the user's api_token). */
object AudD {
    fun recognize(apiToken: String, wav: ByteArray): TrackInfo? {
        val mp = Multipart().field("api_token", apiToken).field("return", "apple_music,deezer")
            .file("file", "sample.wav", "audio/wav", wav)
        val r = Http.request("https://api.audd.io/", "POST", headers = mapOf("Content-Type" to mp.contentType),
            body = mp.build(), timeoutMs = 30000)
        return parse(JSONObject(r.text))
    }

    fun parse(o: JSONObject): TrackInfo? {
        if (o.optString("status") != "success") {
            val msg = o.optJSONObject("error")?.optString("error_message") ?: "AudD error"
            throw RecognitionServiceException("AudD: $msg")
        }
        val res = o.optJSONObject("result") ?: return null
        val title = res.optString("title").trim(); val artist = res.optString("artist").trim()
        if (title.isEmpty() || artist.isEmpty()) return null
        val info = TrackInfo(title = title, artist = artist, source = "audd")
        info.album = res.optString("album").takeIf { it.isNotBlank() }
        info.year = Text.extractYear(res.optString("release_date"))
        res.optJSONObject("apple_music")?.let { am ->
            am.optJSONArray("genreNames")?.optString(0)?.takeIf { it.isNotBlank() && it != "Music" }?.let { info.genre = it }
            am.optJSONObject("artwork")?.optString("url")?.takeIf { it.isNotBlank() }?.let {
                info.coverUrl = it.replace("{w}", "1200").replace("{h}", "1200")
            }
        }
        if (info.coverUrl == null) res.optJSONObject("deezer")?.optJSONObject("album")?.optString("cover_xl")
            ?.takeIf { it.isNotBlank() }?.let { info.coverUrl = it }
        return info
    }
}

/** ACRCloud (needs the user's project host, access key and secret). */
object AcrCloud {
    fun signature(accessKey: String, secret: String, timestamp: String): String {
        val toSign = "POST\n/v1/identify\n$accessKey\naudio\n1\n$timestamp"
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        return Base64.getEncoder().encodeToString(mac.doFinal(toSign.toByteArray(Charsets.UTF_8)))
    }

    fun recognize(host: String, accessKey: String, secret: String, wav: ByteArray): TrackInfo? {
        val ts = (System.currentTimeMillis() / 1000).toString()
        val mp = Multipart().field("access_key", accessKey).field("sample_bytes", wav.size.toString())
            .field("timestamp", ts).field("signature", signature(accessKey, secret, ts))
            .field("data_type", "audio").field("signature_version", "1")
            .file("sample", "sample.wav", "audio/wav", wav)
        val h = host.trim().removePrefix("https://").removePrefix("http://").trimEnd('/')
        val r = Http.request("https://$h/v1/identify", "POST", headers = mapOf("Content-Type" to mp.contentType),
            body = mp.build(), timeoutMs = 30000)
        return parse(JSONObject(r.text))
    }

    fun parse(o: JSONObject): TrackInfo? {
        val status = o.optJSONObject("status")
        val code = status?.optInt("code", -1) ?: -1
        if (code == 1001) return null // no result
        if (code != 0) throw RecognitionServiceException("ACRCloud: ${status?.optString("msg") ?: "error"}")
        val m = o.optJSONObject("metadata")?.optJSONArray("music")?.optJSONObject(0) ?: return null
        val title = m.optString("title").trim()
        val artists = m.optJSONArray("artists")
        val artist = if (artists == null) "" else (0 until artists.length()).mapNotNull { artists.optJSONObject(it)?.optString("name") }
            .filter { it.isNotBlank() }.joinToString(", ")
        if (title.isEmpty() || artist.isEmpty()) return null
        val info = TrackInfo(title = title, artist = artist, source = "acrcloud")
        info.album = m.optJSONObject("album")?.optString("name")?.takeIf { it.isNotBlank() }
        info.year = Text.extractYear(m.optString("release_date"))
        info.genre = m.optJSONArray("genres")?.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
        if (m.has("duration_ms")) info.durationSec = m.optInt("duration_ms") / 1000
        return info
    }
}

class RecognitionServiceException(msg: String) : Exception(msg)

/** What we know about a file before recognition: existing tags and the file name. */
data class SongHints(val fileName: String, val title: String?, val artist: String?, val durationSec: Int?)

object FileNameParser {
    private val junkWords = listOf(
        "official music video", "official video", "official audio", "music video", "lyric video", "lyrics video",
        "original mix", "extended mix", "radio edit", "club mix", "original version",
        "official", "lyrics", "lyric", "audio", "video", "hd", "hq", "4k", "full song", "new",
        "320", "128", "256", "192", "kbps", "mp3", "remastered", "remaster", "free download",
        "آهنگ جدید", "دانلود آهنگ", "دانلود", "آهنگ", "جدید", "کیفیت عالی", "با کیفیت", "کیفیت", "بالا",
        "اورجینال", "متن", "ریمیکس نشده",
    )

    /** Strips extension, site tags, bracketed info, bitrates, track numbers; underscores (and dots in dotted names) -> spaces. */
    fun clean(fileName: String): String {
        var s = fileName.substringBeforeLast('.')
        s = s.replace(Regex("(?i)\\b(www\\.)?[a-z0-9-]+\\.(com|ir|net|org|info|me|co|io|fm|biz|to|cc|ws|xyz)\\b"), " ")
        s = s.replace('_', ' ')
        // "Artist.Name.-.Title" (no spaces, dots as separators)
        if (!s.contains(' ') && s.count { it == '.' } >= 2) s = s.replace('.', ' ')
        s = s.replace(Regex("\\s+"), " ")
        s = s.replace(Regex("@[\\w.]+"), " ")
        // drop bracketed junk, keep (feat. X)/(Remix) style info out too for searching
        s = s.replace(Regex("[\\[({【][^\\])}】]*[\\])}】]"), " ")
        s = s.replace(Regex("(?i)\\b\\d{2,3}\\s?k(bps)?\\b"), " ")
        s = s.replace(Regex("^\\s*([a-dA-D]?\\d{1,3})\\s*[-.)_ ]\\s*(?=\\D)"), "") // leading track number (01, 1., A1)
        for (w in junkWords.sortedByDescending { it.length }) {
            s = s.replace(Regex("(?i)(^|[\\s\\-])" + Regex.escape(w) + "(?=$|[\\s\\-])"), " ")
        }
        return s.replace(Regex("\\s+"), " ").trim(' ', '-', '.', '|')
    }

    /** Returns (artist, title) guesses from a file name such as "01. Hayedeh - Soghati (Official) [320].mp3". */
    fun parse(fileName: String): Pair<String?, String> {
        val s = clean(fileName)
        var parts = s.split(Regex("\\s+[-–—|]\\s+|\\s*[–—]\\s*|\\s-\\s*|\\s*-\\s")).map { it.trim(' ', '-', '.') }.filter { it.isNotEmpty() }
        // "Hayedeh-Soghati": a single bare hyphen between two words.
        if (parts.size == 1 && s.count { it == '-' } == 1) {
            val p = s.split('-').map { it.trim() }
            if (p.size == 2 && p.all { it.length >= 2 && it.any(Char::isLetter) }) parts = p
        }
        // A track number left between artist and title: "Artist - 03 - Title".
        if (parts.size >= 3 && parts[1].all { it.isDigit() }) parts = listOf(parts[0]) + parts.drop(2)
        return if (parts.size >= 2) parts[0] to parts.drop(1).joinToString(" ") else null to s
    }

    /**
     * Loose guesses for names without an " - " separator, e.g. "Ebi-Shab-Geryeh-320.mp3" or "Ebi Shab Geryeh.mp3":
     * every split of the words into (artist, title), plus the whole name as a title (artist null).
     * Empty when [parse] already found "Artist - Title" or the name has fewer than 2 real words
     * ("track01", "AUD-20230101-WA0001", "Retrida").
     */
    fun looseSplits(fileName: String): List<Pair<String?, String>> {
        if (parse(fileName).first != null) return emptyList()
        val words = clean(fileName).split(Regex("[\\s\\-–—_.|]+")).map { it.trim() }
            .filter { it.isNotEmpty() && it.none(Char::isDigit) && it.count(Char::isLetter) >= 2 }
        if (words.size < 2 || words.size > 7) return emptyList()
        val out = ArrayList<Pair<String?, String>>()
        out.add(null to words.joinToString(" "))
        for (k in 1 until words.size) out.add(words.take(k).joinToString(" ") to words.drop(k).joinToString(" "))
        return out
    }

    /**
     * Title guess for the tag editor and mix-title review: strips extension, bitrates ("-320"),
     * junk, and a leading artist name. "Amir-Tataloo-Didi-320.mp3" -> "Didi".
     */
    fun titleFromFileName(fileName: String, knownArtist: String? = null): String {
        val cleaned = clean(fileName)
        if (cleaned.isBlank()) return cleaned
        val (parsedArtist, parsedTitle) = parse(fileName)
        val parts = cleaned.split(Regex("\\s*[-–—|]\\s*")).map { it.trim(' ', '-', '.') }.filter { it.isNotEmpty() }

        fun afterArtist(artist: String): String? {
            val a = artist.split(Regex("[\\s\\-–—_]+")).filter { it.isNotEmpty() }
            if (a.isEmpty() || parts.size <= a.size) {
                if (parts.size >= 2 && parts[0].equals(artist, ignoreCase = true)) return parts.drop(1).joinToString(" ")
                return null
            }
            val prefix = a.indices.all { i -> parts[i].equals(a[i], ignoreCase = true) }
            return if (prefix) parts.drop(a.size).joinToString(" ") else null
        }

        knownArtist?.takeIf { MatchCheck.meaningful(it) }?.let { afterArtist(it) }?.let { return it }
        if (parsedArtist != null && MatchCheck.meaningful(parsedTitle)) return parsedTitle
        // ArtistFirst-ArtistLast-Title (no spaces): last segment is the title.
        if (parts.size >= 3) return parts.last()
        return parsedTitle.ifBlank { cleaned }
    }
}

object TextMatch {
    private val arabicScript = Regex("[\\u0600-\\u06FF]")

    fun differentScripts(a: String, b: String) = arabicScript.containsMatchIn(a) != arabicScript.containsMatchIn(b)

    /**
     * Score in 0..1 for a candidate vs the wanted title/artist, or null when it must be rejected.
     * Duration must match within 10 s when both are known; unknown duration requires a higher score.
     */
    fun score(wantTitle: String, wantArtist: String?, candTitle: String, candArtist: String,
              wantDur: Int?, candDur: Int?): Double? {
        val cleanCand = candTitle.replace(Regex("\\s*[(\\[].*?[)\\]]"), "").ifBlank { candTitle }
        val t = maxOf(Text.tokenOverlap(wantTitle, candTitle), Text.tokenOverlap(wantTitle, cleanCand))
        if (t < 0.5) return null
        val sameScript = wantArtist == null || !differentScripts(wantArtist, candArtist)
        val a = when {
            wantArtist == null -> Text.tokenOverlap(wantTitle, "$candArtist $candTitle").coerceAtLeast(0.0)
            !sameScript -> 0.5 // e.g. "Hayedeh" vs "هایده": can't compare, rely on title + duration
            else -> Text.tokenOverlap(wantArtist, candArtist)
        }
        if (wantArtist != null && sameScript && a < 0.3) return null
        val durKnown = wantDur != null && candDur != null && candDur > 0
        if (durKnown && abs(wantDur!! - candDur!!) > 10) return null
        if (!sameScript && !durKnown) return null
        val s = 0.6 * t + 0.4 * a
        val min = if (durKnown) 0.6 else 0.8
        return if (s >= min) s else null
    }
}

object Deezer {
    private fun get(url: String): JSONObject? {
        repeat(3) { attempt ->
            val r = try { Http.request(url, timeoutMs = 15000) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { if (attempt == 2) throw e else null }
            if (r != null && r.code == 200 && r.text.trimStart().startsWith("{")) {
                val o = JSONObject(r.text)
                if (o.has("error")) return null
                return o
            }
            CancelToken.sleep(1500L * (attempt + 1))
        }
        return null
    }

    fun search(query: String, limit: Int = 10): List<JSONObject> {
        val o = get("https://api.deezer.com/search?q=${enc(query)}&limit=$limit") ?: return emptyList()
        val arr = o.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun toInfo(item: JSONObject, source: String): TrackInfo {
        val info = TrackInfo(title = item.optString("title"), artist = item.optJSONObject("artist")?.optString("name"), source = source)
        val album = item.optJSONObject("album")
        info.album = album?.optString("title")?.takeIf { it.isNotBlank() }
        album?.optString("cover_xl")?.takeIf { it.isNotBlank() }?.let { info.deezerCover = it }
        info.deezerAlbumId = album?.optLong("id")?.takeIf { it > 0 }
        info.durationSec = item.optInt("duration").takeIf { it > 0 }
        info.catalogDurationSec = info.durationSec
        return info
    }

    /** Fills album / year / genre / cover from Deezer for an already identified track; collects album candidates. */
    fun enrich(info: TrackInfo) {
        val title = info.title ?: return
        val artist = info.artist ?: return
        val albumIds = ArrayList<Long>()
        if (info.deezerAlbumId == null) {
            val scored = search("artist:\"$artist\" track:\"$title\"", 10).ifEmpty { search("$artist $title", 10) }
                .mapNotNull { c -> TextMatch.score(title, artist, c.optString("title"), c.optJSONObject("artist")?.optString("name") ?: "",
                    info.durationSec, c.optInt("duration").takeIf { it > 0 })?.let { it to c } }
                .sortedByDescending { it.first }
            val best = scored.firstOrNull()?.second ?: return
            val d = toInfo(best, "deezer")
            if (info.album == null) info.album = d.album
            MatchCheck.closest(scored.filter { MatchCheck.titleMatches(title, it.second.optString("title")) }
                .mapNotNull { it.second.optInt("duration").takeIf { d -> d > 0 } } + listOfNotNull(d.durationSec, info.catalogDurationSec),
                info.durationSec)?.let { info.catalogDurationSec = it }
            info.deezerCover = d.deezerCover
            info.deezerAlbumId = d.deezerAlbumId
            // Other releases of the same recording (album, single, compilations), up to 3 album lookups in total.
            for ((_, c) in scored) Lyrics.noteAltName(info, c.optJSONObject("artist")?.optString("name"), c.optString("title"))
            for ((_, c) in scored) {
                val id = c.optJSONObject("album")?.optLong("id")?.takeIf { it > 0 } ?: continue
                if (id !in albumIds && MatchCheck.titleMatches(title, c.optString("title")) &&
                    MatchCheck.artistMatches(artist, c.optJSONObject("artist")?.optString("name"))) albumIds.add(id)
            }
        }
        val id = info.deezerAlbumId ?: return
        if (id !in albumIds) albumIds.add(0, id)
        for (aid in albumIds.take(3)) {
            CancelToken.checkCurrent()
            val alb = (try { get("https://api.deezer.com/album/$aid") } catch (e: java.util.concurrent.CancellationException) { throw e } catch (_: Exception) { null }) ?: continue
            if (aid == id) {
                if (info.year == null) info.year = Text.extractYear(alb.optString("release_date"))
                if (info.genre == null) info.genre = alb.optJSONObject("genres")?.optJSONArray("data")?.optJSONObject(0)
                    ?.optString("name")?.takeIf { it.isNotBlank() }
                if (info.deezerCover == null) info.deezerCover = alb.optString("cover_xl").takeIf { it.isNotBlank() }
            }
            val name = alb.optString("title").trim()
            if (name.isNotEmpty()) info.albumCandidates.add(AlbumCandidate(name, Text.extractYear(alb.optString("release_date")), "deezer",
                albumArtist = alb.optJSONObject("artist")?.optString("name")?.takeIf { it.isNotBlank() },
                recordType = alb.optString("record_type").takeIf { it.isNotBlank() },
                coverUrl = alb.optString("cover_xl").takeIf { it.isNotBlank() }))
        }
    }
}

/** Last resort: find the song by existing tags / file name on Deezer, then iTunes. */
object TextSearch {
    fun queries(h: SongHints): List<Pair<String?, String>> {
        val out = ArrayList<Pair<String?, String>>()
        val tagTitle = h.title?.takeIf { it.isNotBlank() && it != h.fileName.substringBeforeLast('.') }
        val tagArtist = h.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
        if (tagTitle != null && tagArtist != null) out.add(tagArtist to tagTitle)
        val parsed = FileNameParser.parse(h.fileName)
        if (parsed.second.isNotBlank()) out.add(parsed)
        if (tagTitle != null && tagArtist == null) out.add(parsed.first to FileNameParser.parse("$tagTitle.x").second)
        // "Ebi-Shab-Geryeh": the first word(s) as the artist (at most 2 guesses, so few requests).
        FileNameParser.looseSplits(h.fileName).filter { it.first != null }.take(2).forEach { out.add(it) }
        return out.distinct()
    }

    fun find(h: SongHints): TrackInfo? {
        val qs = queries(h)
        for ((artist, title) in qs) {
            val q = listOfNotNull(artist, title).joinToString(" ")
            val best = try {
                Deezer.search(q).mapNotNull { c ->
                    TextMatch.score(title, artist, c.optString("title"), c.optJSONObject("artist")?.optString("name") ?: "",
                        h.durationSec, c.optInt("duration").takeIf { it > 0 })?.let { it to c }
                }.maxByOrNull { it.first }
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { null }
            if (best != null) return Deezer.toInfo(best.second, "deezer-text")
        }
        for ((artist, title) in qs) {
            val q = listOfNotNull(artist, title).joinToString(" ")
            val best = try {
                ITunes.search(q, 10).mapNotNull { c ->
                    TextMatch.score(title, artist, c.optString("trackName"), c.optString("artistName"),
                        h.durationSec, (c.optLong("trackTimeMillis") / 1000).toInt().takeIf { it > 0 })?.let { it to c }
                }.maxByOrNull { it.first }
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { null }
            if (best != null) {
                val c = best.second
                return TrackInfo(title = c.optString("trackName"), artist = c.optString("artistName"), source = "itunes-text",
                    album = c.optString("collectionName").takeIf { it.isNotBlank() },
                    year = Text.extractYear(c.optString("releaseDate")),
                    genre = c.optString("primaryGenreName").takeIf { it.isNotBlank() },
                    itunesArtwork = c.optString("artworkUrl100").takeIf { it.isNotBlank() },
                    durationSec = (c.optLong("trackTimeMillis") / 1000).toInt().takeIf { it > 0 },
                    catalogDurationSec = (c.optLong("trackTimeMillis") / 1000).toInt().takeIf { it > 0 })
            }
        }
        return null
    }
}
