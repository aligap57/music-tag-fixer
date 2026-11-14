package ir.musictag.core

import org.json.JSONObject
import java.net.URLEncoder

object ITunes {
    fun search(term: String, limit: Int = 8): List<JSONObject> {
        val url = "https://itunes.apple.com/search?term=" + URLEncoder.encode(term, "UTF-8") +
            "&entity=song&limit=$limit"
        var resp = Http.request(url, timeoutMs = 15000)
        if (resp.code == 403 || resp.code == 429) {
            CancelToken.sleep(4000)
            resp = Http.request(url, timeoutMs = 15000)
        }
        if (resp.code != 200) return emptyList()
        val arr = JSONObject(resp.text).optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    fun bestMatch(info: TrackInfo, results: List<JSONObject>): JSONObject? {
        val t = info.title ?: return null
        val a = info.artist ?: return null
        return results.mapNotNull { item ->
            val title = item.optString("trackName").ifEmpty { item.optString("trackCensoredName") }
            if (title.isEmpty()) return@mapNotNull null
            val score = Text.tokenOverlap(t, title) * 0.6 + Text.tokenOverlap(a, item.optString("artistName")) * 0.4
            if (score >= 0.35) score to item else null
        }.maxByOrNull { it.first }?.second
    }

    fun enrich(info: TrackInfo) {
        val results = try { search("${info.artist} ${info.title}", 15) } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        val match = bestMatch(info, results) ?: return
        if (info.album == null) match.optString("collectionName").takeIf { it.isNotBlank() }?.let { info.album = it.trim() }
        if (info.year == null) info.year = Text.extractYear(match.optString("releaseDate"))
        if (info.genre == null) match.optString("primaryGenreName").takeIf { it.isNotBlank() }?.let { info.genre = it.trim() }
        // Length of the catalog version closest to the file (radio edit vs extended mix are both "the song").
        val durs = (results.filter { MatchCheck.titleMatches(info.title, it.optString("trackName")) &&
            MatchCheck.artistMatches(info.artist, it.optString("artistName")) } + match)
            .mapNotNull { (it.optLong("trackTimeMillis") / 1000).toInt().takeIf { d -> d > 0 } }
        MatchCheck.closest(durs + listOfNotNull(info.catalogDurationSec), info.durationSec)?.let { info.catalogDurationSec = it }
        val art = match.optString("artworkUrl100").ifEmpty { match.optString("artworkUrl60") }
        if (art.isNotEmpty()) info.itunesArtwork = art
        info.albumCandidates.addAll(albumCandidates(info, results))
        // Latin spellings of a Persian-script result (LRCLIB often only has "Ebi - Asal", not "ابی - عسل").
        results.forEach { Lyrics.noteAltName(info, it.optString("artistName"), it.optString("trackName")) }
    }

    /** Every album the catalog has this recording on (original album, single, compilations…). */
    fun albumCandidates(info: TrackInfo, results: List<JSONObject>): List<AlbumCandidate> = results.mapNotNull { item ->
        val title = item.optString("trackName").ifEmpty { item.optString("trackCensoredName") }
        val album = item.optString("collectionName").trim()
        if (album.isEmpty() || !MatchCheck.titleMatches(info.title, title) || !MatchCheck.artistMatches(info.artist, item.optString("artistName"))) return@mapNotNull null
        AlbumCandidate(album = album, year = Text.extractYear(item.optString("releaseDate")), source = "itunes",
            albumArtist = item.optString("collectionArtistName").takeIf { it.isNotBlank() } ?: item.optString("artistName").takeIf { it.isNotBlank() },
            recordType = if (item.optString("collectionArtistName").equals("Various Artists", true)) "compile" else null,
            coverUrl = item.optString("artworkUrl100").ifEmpty { item.optString("artworkUrl60") }.takeIf { it.isNotBlank() })
    }

    fun artworkSizes(url: String): List<String> {
        val urls = LinkedHashSet<String>()
        for (size in listOf(1200, 600, 100)) urls.add(Regex("/\\d+x\\d+[a-z-]*").replaceFirst(url, "/${size}x${size}bb"))
        urls.add(url)
        return urls.toList()
    }
}
