package ir.musictag.core

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.Normalizer
import java.util.UUID

/** Shared Android / desktop filename generation and safe renaming after a successful Fix. */
object FileRename {
    data class Summary(val renamed: Int = 0, val alreadyMatching: Int = 0, val skipped: Int = 0, val failed: Int = 0)


    const val MAX_CHARS = 180
    // Leave room under the usual 255-byte limit for collision suffixes, the extension and desktop working copies.
    private const val MAX_BYTES = 200
    private const val EDGE = ". \t\n\r"

    fun clean(s: String?): String {
        if (s == null) return ""
        val out = StringBuilder()
        for (c in s) {
            when {
                c.isWhitespace() || Character.isSpaceChar(c) -> out.append(' ')
                c in "/\\:*?\"<>|" || Character.isISOControl(c) -> out.append(' ')
                else -> out.append(c)
            }
        }
        return out.toString().replace(Regex(" +"), " ").trim { it in EDGE || it.isWhitespace() }
    }

    private fun limit(s: String, maxChars: Int = MAX_CHARS, maxBytes: Int = MAX_BYTES): String {
        var end = 0
        var bytes = 0
        while (end < s.length) {
            val cp = s.codePointAt(end)
            val text = String(Character.toChars(cp))
            val n = text.toByteArray(Charsets.UTF_8).size
            if (end + text.length > maxChars || bytes + n > maxBytes) break
            bytes += n
            end += text.length
        }
        return s.substring(0, end).trimEnd { it in EDGE || it.isWhitespace() }
    }

    private fun split(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && dot < name.length - 1) name.substring(0, dot) to name.substring(dot) else name to ""
    }

    /** `Artist - Title.ext`, keeping the original extension; null when there is no usable title. */
    fun fileName(artist: String?, title: String?, currentName: String): String? {
        val t = clean(title)
        if (t.isEmpty()) return null
        val a = if (artist?.trim() == "<unknown>") "" else clean(artist)
        val base = if (a.isEmpty()) t else "$a - $t"
        return limit(base).ifEmpty { return null } + split(currentName).second
    }

    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase()

    /**
     * Name to use in the same folder, or null when the file should stay as it is.
     * Names are compared case-insensitively so FAT32, exFAT and APFS never overwrite another file.
     */
    fun targetName(currentName: String, artist: String?, title: String?, existing: Collection<String>): String? {
        val wanted = fileName(artist, title, currentName) ?: return null
        if (wanted == currentName) return null
        val others = HashSet<String>()
        var skippedSelf = false
        for (n in existing) {
            if (!skippedSelf && n == currentName) { skippedSelf = true; continue }
            others.add(fold(n))
        }
        // A directory listing may use a different Unicode normalization for the current name.
        if (!skippedSelf && existing.any { Normalizer.normalize(it, Normalizer.Form.NFC) == Normalizer.normalize(currentName, Normalizer.Form.NFC) }) {
            others.remove(fold(currentName))
        }
        val (base, ext) = split(wanted)
        var n = 1
        while (true) {
            val suffix = if (n == 1) "" else " ($n)"
            val b = if (n == 1) base else limit(base, MAX_CHARS - suffix.length, MAX_BYTES - suffix.length)
            val candidate = b + suffix + ext
            if (candidate == currentName) return null // already the stable collision-suffixed name
            if (fold(candidate) !in others) return candidate
            n++
        }
    }

    fun isCaseOnly(a: String, b: String) = a != b && fold(a) == fold(b)

    /**
     * Renames [old] to [newName] in the same folder. [move] returns the actual file (MediaStore may adjust a name).
     * Throws if the original could not be renamed; the caller keeps the already fixed tags.
     */
    fun perform(old: File, newName: String, move: (File, String) -> File = ::moveFile): File {
        if (old.name == newName) return old
        if (!isCaseOnly(old.name, newName)) return move(old, newName)
        val ext = split(old.name).second
        val tmpName = "mtf-rename-${UUID.randomUUID().toString().take(12)}" + ext
        val tmp = move(old, tmpName)
        try {
            return move(tmp, newName)
        } catch (e: Exception) {
            val restored = runCatching { move(tmp, old.name) }.getOrNull()
            if (restored != null) throw e
            // The file exists only under the temporary name: report that name so references still follow it.
            throw PartialRenameException(tmp, e)
        }
    }

    class PartialRenameException(val actual: File, cause: Throwable) : IOException("rename left the file at ${actual.name}", cause)

    fun moveFile(from: File, newName: String): File {
        val dir = from.absoluteFile.parentFile ?: throw IOException("no parent folder")
        val to = File(dir, newName)
        val names = dir.list() ?: throw IOException("cannot read folder ${dir.path}")
        if (names.any { it == newName } || to.exists()) throw IOException("${to.name} already exists")
        if (!from.renameTo(to)) throw IOException("could not rename ${from.name} to $newName")
        return to
    }

    // ---------- playlists ----------

    private val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):")
    private val percent = Regex("%[0-9a-fA-F]{2}")

    private fun canonical(p: String): String = runCatching { File(p).canonicalPath }.getOrDefault(p)

    private class Matcher(val oldPath: String, val baseDir: String?) {
        val old = Playlists.normalize(File(oldPath).let { if (oldPath.startsWith("/")) oldPath else it.absolutePath }.replace('\\', '/'))
        val oldCanon = canonical(old)
        // After the rename the old file is gone; resolve the directory, which did not change.
        val oldResolved = runCatching {
            val f = File(old)
            File(f.parentFile!!.canonicalFile, f.name).path
        }.getOrDefault(old)

        fun matches(decoded: String): Boolean {
            val p = decoded.replace('\\', '/')
            fun key(v: String) = Playlists.aliasKey(nfc(Playlists.normalize(v))).substringAfterLast('/')
            val last = key(p)
            if (last != key(old) && last != key(oldCanon) && last != key(oldResolved)) return false
            val abs = when {
                p.startsWith("/") -> p
                baseDir != null -> baseDir.trimEnd('/') + "/" + p
                else -> return false
            }
            val norm = Playlists.normalize(abs)
            if (norm == old || norm == oldCanon || norm == oldResolved) return true
            val f = File(norm)
            val c = runCatching { File(f.parentFile!!.canonicalFile, f.name).path }.getOrDefault(norm)
            if (c == oldResolved || c == oldCanon) return true
            // Android storage aliases, case differences and Unicode normalization. Never take a different existing file.
            val sameAlias = Playlists.aliasKey(nfc(norm)) == Playlists.aliasKey(nfc(old)) ||
                Playlists.aliasKey(nfc(c)) == Playlists.aliasKey(nfc(oldResolved))
            if (!sameAlias) return false
            return !containsExact(f)
        }

        private fun nfc(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC)

        private fun containsExact(f: File): Boolean {
            val dir = f.parentFile ?: return false
            return dir.list()?.any { it == f.name } == true
        }
    }

    fun percentEncode(name: String): String {
        val out = StringBuilder()
        for (b in name.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch in "-._~") out.append(ch)
            else out.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return out.toString()
    }

    /** Rewrites one playlist path, keeping everything before the file name (so its path style is preserved). */
    private fun rewriteEntry(raw: String, m: Matcher, newName: String, alwaysUri: Boolean = false): String {
        if (raw.isBlank()) return raw
        var prefix = ""
        var path = raw
        var isUri = alwaysUri
        val filePrefix = Regex("^file:(?://(?:localhost)?(?=/))?", RegexOption.IGNORE_CASE).find(raw)
        if (filePrefix != null) {
            prefix = filePrefix.value
            path = raw.substring(prefix.length)
            isUri = true
        } else if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]+://").containsMatchIn(raw)) {
            return raw
        } else if (raw.startsWith("content:", true)) return raw

        val sep = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
        val head = path.substring(0, sep + 1)
        val replacement: (Boolean) -> String = { enc -> prefix + head + if (enc) percentEncode(newName) else newName }

        if (isUri) {
            if (m.matches(Playlists.percentDecode(path))) return replacement(true)
            return raw
        }
        if (m.matches(path)) {
            // A literal '#' or a percent sequence is fine inside a file name, but keep a leading '#' from becoming a comment.
            return replacement(head.isEmpty() && newName.startsWith("#"))
        }
        if (percent.containsMatchIn(path) && m.matches(Playlists.percentDecode(path))) return replacement(true)
        return raw
    }

    private fun xmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    /** Returns rewritten playlist bytes, or the original array itself when nothing refers to [oldPath]. */
    fun updatePlaylist(data: ByteArray, playlistName: String, baseDir: String?, oldPath: String, newPath: String): ByteArray {
        if (data.isEmpty() || oldPath == newPath) return data
        val enc = encoding(data)
        val text = String(data, enc.second, data.size - enc.second, enc.first)
        val newName = newPath.replace('\\', '/').substringAfterLast('/')
        val m = Matcher(oldPath, baseDir)
        val ext = playlistName.substringAfterLast('.', "").lowercase()
        val body = text.trimStart('\uFEFF').trimStart()

        val changed: String = when {
            ext == "wpl" -> Regex("(<media\\b[^>]*?\\bsrc\\s*=\\s*)([\"'])(.*?)\\2", RegexOption.IGNORE_CASE).replace(text) { r ->
                val v = Playlists.xmlUnescape(r.groupValues[3])
                val nv = rewriteEntry(v, m, newName)
                if (nv == v) r.value else r.groupValues[1] + r.groupValues[2] + xmlEscape(nv) + r.groupValues[2]
            }
            ext == "xspf" -> Regex("(<location\\b[^>]*>)(.*?)(</location>)", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).replace(text) { r ->
                val inner = r.groupValues[2]
                val v = Playlists.xmlUnescape(inner.trim())
                val nv = rewriteEntry(v, m, newName, alwaysUri = true)
                if (nv == v) r.value else {
                    val lead = inner.takeWhile { it.isWhitespace() }
                    val trail = inner.takeLastWhile { it.isWhitespace() }
                    r.groupValues[1] + lead + xmlEscape(nv) + trail + r.groupValues[3]
                }
            }
            else -> rewriteLines(text) { line ->
                if (ext == "pls" || body.startsWith("[playlist]", ignoreCase = true)) {
                    val r = Regex("^(\\s*File\\d+\\s*=\\s*)(.*?)(\\s*)$", RegexOption.IGNORE_CASE).matchEntire(line)
                    if (r == null) line else r.groupValues[1] + rewriteEntry(r.groupValues[2], m, newName) + r.groupValues[3]
                } else {
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) line
                    else {
                        val lead = line.takeWhile { it.isWhitespace() }
                        val trail = line.takeLastWhile { it.isWhitespace() }
                        lead + rewriteEntry(trimmed, m, newName) + trail
                    }
                }
            }
        }
        if (changed == text) return data
        val charset = enc.first
        val encoder = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            val buf = encoder.encode(java.nio.CharBuffer.wrap(changed))
            val out = ByteArray(enc.second + buf.remaining())
            System.arraycopy(data, 0, out, 0, enc.second)
            buf.get(out, enc.second, buf.remaining())
            out
        } catch (_: Exception) {
            // The old legacy encoding cannot represent the new name: save as UTF-8.
            changed.toByteArray(Charsets.UTF_8)
        }
    }

    private fun rewriteLines(text: String, fn: (String) -> String): String {
        val out = StringBuilder(text.length)
        var start = 0
        while (start < text.length) {
            var end = start
            while (end < text.length && text[end] != '\n' && text[end] != '\r') end++
            val line = text.substring(start, end)
            if (start == 0 && line.startsWith('\uFEFF')) out.append('\uFEFF').append(fn(line.substring(1)))
            else out.append(fn(line))
            if (end < text.length) {
                out.append(text[end])
                if (text[end] == '\r' && end + 1 < text.length && text[end + 1] == '\n') {
                    out.append('\n'); end++
                }
                end++
            }
            start = end
        }
        return out.toString()
    }

    private fun encoding(data: ByteArray): Pair<Charset, Int> {
        fun b(i: Int) = if (i < data.size) data[i].toInt() and 0xFF else -1
        if (b(0) == 0xEF && b(1) == 0xBB && b(2) == 0xBF) return Charsets.UTF_8 to 3
        if (b(0) == 0xFF && b(1) == 0xFE) return Charsets.UTF_16LE to 2
        if (b(0) == 0xFE && b(1) == 0xFF) return Charsets.UTF_16BE to 2
        if (data.size >= 4 && b(0) == '<'.code && b(1) == 0) return Charsets.UTF_16LE to 0
        if (data.size >= 4 && b(0) == 0 && b(1) == '<'.code) return Charsets.UTF_16BE to 0
        val head = String(data, 0, minOf(data.size, 200), Charsets.ISO_8859_1)
        Regex("<\\?xml[^>]*encoding=[\"']([A-Za-z0-9._-]+)[\"']").find(head)?.groupValues?.get(1)?.let { e ->
            runCatching { Charset.forName(e) }.getOrNull()?.let { return it to 0 }
        }
        return try {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data))
            Charsets.UTF_8 to 0
        } catch (_: Exception) {
            runCatching { Charset.forName("windows-1256") }.getOrDefault(Charsets.ISO_8859_1) to 0
        }
    }

    /** Updates one playlist file atomically. Returns true only if the file was changed. */
    fun updatePlaylistFile(playlist: File, oldPath: String, newPath: String): Boolean {
        if (!playlist.isFile || playlist.length() <= 0 || playlist.length() > 8 * 1024 * 1024) return false
        val data = playlist.readBytes()
        val next = updatePlaylist(data, playlist.name, playlist.absoluteFile.parent, oldPath, newPath)
        if (next.contentEquals(data)) return false
        if (!playlist.canWrite()) throw IOException("playlist is read-only: ${playlist.path}")
        val target = playlist.canonicalFile
        val tmp = File(target.parentFile, ".mtf-${UUID.randomUUID()}.tmp")
        try {
            tmp.writeBytes(next)
            try {
                java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Exception) {
                target.writeBytes(next)
            }
        } finally {
            tmp.delete()
        }
        return true
    }
}
