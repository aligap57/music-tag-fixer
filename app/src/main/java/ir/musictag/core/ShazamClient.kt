package ir.musictag.core

import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/** Same request shazamio 0.9 sends (discovery/v5 tag endpoint). */
class ShazamClient(
    private val language: String = "en-US",
    private val endpointCountry: String = "GB",
) {
    private val userAgents = listOf(
        "Dalvik/2.1.0 (Linux; U; Android 5.0.2; VS980 4G Build/LRX22G)",
        "Dalvik/2.1.0 (Linux; U; Android 5.1.1; SM-P905V Build/LMY47X)",
        "Dalvik/2.1.0 (Linux; U; Android 6.0.1; SM-G920F Build/MMB29K)",
        "Dalvik/2.1.0 (Linux; U; Android 7.0; SM-G930F Build/NRD90M)",
        "Dalvik/2.1.0 (Linux; U; Android 8.0.0; SM-G950F Build/R16NW)",
    )

    fun recognize(fp: ShazamSignature.Fingerprint): JSONObject {
        val url = "https://amp.shazam.com/discovery/v5/$language/$endpointCountry/iphone/-/tag/" +
            UUID.randomUUID().toString().uppercase(Locale.ROOT) + "/" + UUID.randomUUID().toString().uppercase(Locale.ROOT) +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&hubv5minorversion=v5.1&hidelb=true&video=v3"
        val payload = JSONObject()
            .put("timezone", "Europe/Paris")
            .put("signature", JSONObject().put("uri", fp.toDataUri()).put("samplems", fp.durationMs))
            .put("timestamp", System.currentTimeMillis())
            .put("context", JSONObject())
            .put("geolocation", JSONObject())
        val resp = Http.request(
            url, "POST",
            headers = mapOf(
                "X-Shazam-Platform" to "IPHONE",
                "X-Shazam-AppVersion" to "14.1.0",
                "Accept" to "*/*",
                "Accept-Language" to language,
                "Accept-Encoding" to "gzip",
                "Content-Type" to "application/json",
                "User-Agent" to userAgents.random(),
            ),
            body = payload.toString().toByteArray(Charsets.UTF_8),
        )
        if (resp.code != 200) throw ShazamException("Shazam HTTP ${resp.code}", resp.code)
        return JSONObject(resp.text)
    }

    companion object {
        fun parse(result: JSONObject?): TrackInfo? {
            if (result == null) return null
            val matches = result.optJSONArray("matches")
            if (matches != null && matches.length() == 0) return null
            val track = result.optJSONObject("track") ?: return null
            val title = track.optString("title", "").trim()
            var artist = track.optString("subtitle", "").trim()
            if (artist.isEmpty()) {
                val arr = track.optJSONArray("artists")
                if (arr != null) {
                    artist = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                        .map { it.optString("alias").ifEmpty { it.optString("name") } }
                        .filter { it.isNotEmpty() }.joinToString(", ")
                }
            }
            if (title.isEmpty() || artist.isEmpty()) return null
            val info = TrackInfo(title = title, artist = artist, source = "shazam")
            matches?.optJSONObject(0)?.let { m -> if (m.has("offset")) info.matchOffsetSec = m.optDouble("offset").takeIf { !it.isNaN() } }
            track.optString("key").takeIf { it.isNotBlank() }?.let { info.shazamKey = it }
            track.optJSONObject("genres")?.optString("primary")?.takeIf { it.isNotBlank() }?.let { info.genre = it.trim() }
            track.optJSONObject("images")?.let { img ->
                info.coverUrl = listOf("coverarthq", "coverart", "background")
                    .map { img.optString(it) }.firstOrNull { it.isNotBlank() }
            }
            val sections = track.optJSONArray("sections")
            if (sections != null) for (i in 0 until sections.length()) {
                val section = sections.optJSONObject(i) ?: continue
                if (section.optString("type").equals("LYRICS", true) && info.plainLyrics == null) {
                    val lines = section.optJSONArray("text")
                    if (lines != null && lines.length() > 0) {
                        info.plainLyrics = (0 until lines.length()).joinToString("\n") { lines.optString(it) }.trim().ifEmpty { null }
                        if (info.plainLyrics != null) info.lyricsSource = "shazam"
                    }
                }
                val meta = section.optJSONArray("metadata") ?: continue
                for (j in 0 until meta.length()) {
                    val item = meta.optJSONObject(j) ?: continue
                    val key = item.optString("title").trim().lowercase(Locale.ROOT)
                    val v = item.optString("text").trim()
                    if (v.isEmpty()) continue
                    when {
                        key == "album" && info.album == null -> info.album = v
                        key in setOf("released", "release", "year") && info.year == null -> info.year = Text.extractYear(v)
                        key in setOf("genre", "genres") && info.genre == null -> info.genre = v
                    }
                }
            }
            return info
        }
    }
}

class ShazamException(msg: String, val code: Int = 0) : Exception(msg)
