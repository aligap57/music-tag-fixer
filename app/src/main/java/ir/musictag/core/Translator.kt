package ir.musictag.core

import org.json.JSONArray
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException

/**
 * Free, no-key translation via Google's public `translate_a/single?client=gtx` endpoint.
 * HTTP is injectable so unit tests can supply a fixture. Batches lines (joined by newlines)
 * and retries transient errors with backoff.
 */
object Translator {
    const val TARGET_FA = "fa"
    const val MAX_BATCH_CHARS = 1500
    const val MAX_BATCH_LINES = 25
    const val GAP_MS = 800L
    const val RETRIES = 3

    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    /** Browser-like UA; this unofficial endpoint often refuses a custom app UA. */
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

    /** HTTP GET used for the translate endpoint (replaced in tests). */
    @Volatile var httpGet: (String) -> HttpResponse = { url ->
        Http.request(url, headers = mapOf("User-Agent" to UA, "Accept" to "*/*"), timeoutMs = 20000)
    }

    /** Optional sleep between batches / retries (replaced in tests). */
    @Volatile var sleeper: (Long) -> Unit = { ms -> Thread.sleep(ms) }

    sealed class Result {
        data class Ok(val map: Map<String, String>) : Result()
        data object NetworkError : Result()
        data object RateLimited : Result()
        data object Blocked : Result()
        data object Failed : Result()
    }

    fun translate(lines: List<String>, target: String = TARGET_FA): Result {
        val unique = lines.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (unique.isEmpty()) return Result.Ok(emptyMap())
        val out = LinkedHashMap<String, String>()
        val batches = batchesOf(unique)
        for ((index, batch) in batches.withIndex()) {
            if (index > 0) sleeper(GAP_MS)
            when (val one = translateBatchWithRetry(batch, target)) {
                is Result.Ok -> out.putAll(one.map)
                else -> return one
            }
        }
        return Result.Ok(out)
    }

    internal fun batchesOf(lines: List<String>, maxChars: Int = MAX_BATCH_CHARS, maxLines: Int = MAX_BATCH_LINES): List<List<String>> {
        val batches = ArrayList<List<String>>()
        var cur = ArrayList<String>()
        var chars = 0
        for (line in lines) {
            val extra = line.length + if (cur.isEmpty()) 0 else 1
            if (cur.isNotEmpty() && (cur.size >= maxLines || chars + extra > maxChars)) {
                batches.add(cur)
                cur = ArrayList()
                chars = 0
            }
            cur.add(line)
            chars += extra
        }
        if (cur.isNotEmpty()) batches.add(cur)
        return batches
    }

    /** Concatenates the translated segments of a `client=gtx` `dt=t` JSON body. */
    fun parseGtx(body: String): String {
        val root = JSONArray(body)
        val sentences = root.optJSONArray(0) ?: return ""
        val sb = StringBuilder()
        for (i in 0 until sentences.length()) {
            val s = sentences.optJSONArray(i) ?: continue
            sb.append(s.optString(0, ""))
        }
        return sb.toString()
    }

    private fun translateBatchWithRetry(batch: List<String>, target: String): Result {
        var last: Result = Result.Failed
        for (attempt in 0 until RETRIES) {
            CancelToken.checkCurrent()
            last = try {
                translateBatch(batch, target)
            } catch (e: Exception) {
                CancelToken.checkCurrent()
                when (e) {
                    is UnknownHostException, is SocketTimeoutException, is IOException -> Result.NetworkError
                    else -> Result.Failed
                }
            }
            when (last) {
                is Result.Ok, Result.Blocked, Result.Failed -> return last
                Result.NetworkError, Result.RateLimited -> {
                    if (attempt < RETRIES - 1) sleeper(500L * (attempt + 1) * 2)
                }
            }
        }
        return last
    }

    private fun translateBatch(batch: List<String>, target: String): Result {
        val q = batch.joinToString("\n")
        val url = ENDPOINT +
            "?client=gtx&sl=auto&tl=${URLEncoder.encode(target, "UTF-8")}&dt=t&ie=UTF-8&oe=UTF-8" +
            "&q=${URLEncoder.encode(q, "UTF-8")}"
        val resp = httpGet(url)
        return when (resp.code) {
            200 -> align(batch, resp.text) ?: fallbackLineByLine(batch, target)
            429, 503 -> Result.RateLimited
            401, 403, 404 -> Result.Blocked
            in 500..599 -> Result.RateLimited
            else -> if (resp.code == 0) Result.NetworkError else Result.Failed
        }
    }

    /** When a newline-joined batch does not come back with the same number of lines, translate one by one. */
    private fun fallbackLineByLine(batch: List<String>, target: String): Result {
        if (batch.size == 1) {
            val url = ENDPOINT +
                "?client=gtx&sl=auto&tl=${URLEncoder.encode(target, "UTF-8")}&dt=t&ie=UTF-8&oe=UTF-8" +
                "&q=${URLEncoder.encode(batch[0], "UTF-8")}"
            val resp = try { httpGet(url) } catch (e: IOException) { return Result.NetworkError }
            if (resp.code != 200) {
                return when (resp.code) {
                    429, 503, in 500..599 -> Result.RateLimited
                    401, 403, 404 -> Result.Blocked
                    else -> Result.Failed
                }
            }
            val tr = runCatching { parseGtx(resp.text).trim() }.getOrNull() ?: return Result.Failed
            return Result.Ok(mapOf(batch[0] to tr.ifEmpty { batch[0] }))
        }
        val out = LinkedHashMap<String, String>()
        for ((i, line) in batch.withIndex()) {
            if (i > 0) sleeper(GAP_MS)
            when (val one = translateBatchWithRetry(listOf(line), target)) {
                is Result.Ok -> out.putAll(one.map)
                else -> return one
            }
        }
        return Result.Ok(out)
    }

    private fun align(batch: List<String>, body: String): Result.Ok? {
        val translated = runCatching { parseGtx(body) }.getOrNull() ?: return null
        val parts = translated.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        if (parts.size != batch.size) return null
        val map = LinkedHashMap<String, String>()
        for (i in batch.indices) {
            val tr = parts[i].trim()
            if (tr.isNotEmpty()) map[batch[i]] = tr
        }
        return Result.Ok(map)
    }
}
