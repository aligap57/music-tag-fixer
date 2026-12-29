package ir.musictag.core

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.mp3.MP3File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.ID3v23Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodySYLT
import org.jaudiotagger.tag.images.ArtworkFactory
import org.jaudiotagger.tag.reference.ID3V2Version
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/** Writes tags in place into a local file (mp3 -> ID3v2.3, m4a/flac -> native tags). */
object Tagger {
    init {
        TagOptionSingleton.getInstance().isAndroid = true
        TagOptionSingleton.getInstance().setID3V2Version(ID3V2Version.ID3_V23)
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
    }

    /** Longest title / artist / album / genre text written by a Fix. */
    const val MAX_TEXT = 120

    val supportedExtensions = setOf("mp3", "m4a", "mp4", "flac")

    data class Options(val writeLyrics: Boolean = true, val lrcInLyricsField: Boolean = false, val marker: FixMarker? = null, val writeSylt: Boolean = true)

    /** The file's current title / artist / album / year / genre / cover (for the review screen). */
    fun readCurrent(file: File): TrackInfo = try {
        val tag = AudioFileIO.read(file).tag
        fun f(k: FieldKey) = runCatching { tag?.getFirst(k) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        TrackInfo(title = f(FieldKey.TITLE), artist = f(FieldKey.ARTIST), album = f(FieldKey.ALBUM),
            year = f(FieldKey.YEAR), genre = f(FieldKey.GENRE),
            coverData = runCatching { tag?.firstArtwork?.binaryData }.getOrNull())
    } catch (e: Exception) { TrackInfo() }

    /** Only the title and artist, for renaming files locally. */
    fun readNames(file: File): Pair<String?, String?> = try {
        val tag = AudioFileIO.read(file).tag
        fun f(k: FieldKey) = runCatching { tag?.getFirst(k) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        f(FieldKey.TITLE) to f(FieldKey.ARTIST)
    } catch (e: Exception) { null to null }

    /** Current lyrics field (USLT for mp3, LYRICS for m4a / flac), or null. */
    fun readLyrics(file: File): String? = try {
        val audio = AudioFileIO.read(file)
        val tag = if (audio is MP3File) audio.iD3v2Tag else audio.tag
        tag?.getFirst(FieldKey.LYRICS)?.takeIf { it.isNotBlank() }
    } catch (e: Exception) { null }

    /** What's in the file: the lyrics field, and any ID3 SYLT (reconstructed as LRC). */
    data class LyricsState(
        val fieldText: String? = null,
        val hasSylt: Boolean = false,
        val syltLrc: String? = null,
    ) {
        val fieldIsLrc get() = fieldText != null && Lyrics.isLrc(fieldText)
        /** Synced form already stored: SYLT, or LRC text in the lyrics field. */
        val hasSynced get() = hasSylt || fieldIsLrc
        val hasAny get() = hasSynced || !fieldText.isNullOrBlank()
        val plain: String get() = when {
            fieldIsLrc -> Lyrics.toPlainLyrics(fieldText!!)
            !fieldText.isNullOrBlank() -> fieldText
            syltLrc != null -> Lyrics.toPlainLyrics(syltLrc)
            else -> ""
        }
        /** Text for the editor: prefer LRC (field or reconstructed SYLT) so timestamps can be edited. */
        val editorText: String get() = when {
            fieldIsLrc -> fieldText!!
            syltLrc != null -> syltLrc
            else -> fieldText.orEmpty()
        }
        /** mp3 with LRC already in USLT but no SYLT: can be promoted locally, no network. */
        fun canPromoteLocal(isMp3: Boolean) = fieldIsLrc && !hasSylt && isMp3
    }

    /** Raw description bytes jaudiotagger leaves for [syltBody]: "ÿþ" (ISO-8859-1) + its 0x00 = FF FE 00, then our 00. */
    internal const val SYLT_DESC_BOM = "\u00FF\u00FE"

    /**
     * An ID3 SYLT body as the spec wants it: encoding 1 (UTF-16), language, timestamp format 2 (ms), content type 1
     * (lyrics), an empty UTF-16 description WITH its BOM (FF FE 00 00), then per line: BOM, UTF-16LE text, 00 00,
     * 32-bit big-endian ms. jaudiotagger writes the description as a single-byte-terminated ISO string, so before
     * 1.40 the description came out as a bare 00 00 (no BOM) — unlike USLT, mutagen and other taggers. The
     * description "ÿþ" makes it write FF FE 00, and the payload's leading 00 completes the UTF-16 terminator.
     */
    fun syltBody(lang: String, lines: List<Pair<Int, String>>): FrameBodySYLT =
        FrameBodySYLT(1, lang, 2, 1, SYLT_DESC_BOM, byteArrayOf(0) + Lyrics.syltBytes(lines.sortedBy { it.first }))

    enum class CleanResult { CHANGED, ALREADY_CLEAN, NO_LYRICS }

    /**
     * "Remove timestamps from lyrics": the plain lyrics field gets plain text (no LRC timestamps or headers).
     * mp3: the synced lyrics are kept in SYLT when [keepSylt] (an LRC that was only in USLT is moved to SYLT; an old
     * SYLT without the description BOM is rewritten correctly); when not [keepSylt] any SYLT is removed.
     * m4a / flac: when [lrcInFieldNonMp3] the LRC field is left as it is, otherwise it becomes plain.
     * Only the lyrics frames are touched. With [dryRun] nothing is saved (used to find which songs need it).
     */
    fun cleanLyrics(file: File, keepSylt: Boolean, lrcInFieldNonMp3: Boolean, dryRun: Boolean = false): CleanResult {
        if (!dryRun) WriteGuard.check(file)
        val audio = AudioFileIO.read(file)
        if (audio is MP3File) {
            val tag = audio.iD3v2Tag ?: return CleanResult.NO_LYRICS
            fun frames(id: String): List<org.jaudiotagger.tag.id3.AbstractID3v2Frame> {
                val f = tag.getFrame(id)
                return (when (f) { is List<*> -> f; null -> emptyList<Any>(); else -> listOf(f) })
                    .filterIsInstance<org.jaudiotagger.tag.id3.AbstractID3v2Frame>()
            }
            val uslt = frames("USLT").mapNotNull { it.body as? org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT }
            val sylt = frames("SYLT").mapNotNull { it.body as? FrameBodySYLT }
            if (uslt.isEmpty() && sylt.isEmpty()) return CleanResult.NO_LYRICS
            val field = uslt.firstOrNull()?.lyric?.takeIf { it.isNotBlank() }
            val fieldStamped = field != null && Lyrics.hasTimestamps(field)
            val syltLines = sylt.firstOrNull()?.let { Lyrics.parseSylt(it.lyrics ?: ByteArray(0), it.textEncoding.toInt()) }.orEmpty()
            val syltOldDesc = sylt.isNotEmpty() && sylt.first().description != SYLT_DESC_BOM
            val fieldLines = if (fieldStamped && Lyrics.isLrc(field!!)) Lyrics.parseLrc(field) else emptyList()
            val wantSylt = keepSylt && (syltLines.isNotEmpty() || fieldLines.isNotEmpty())
            val changeUslt = fieldStamped || uslt.size > 1
            val changeSylt = when {
                !keepSylt -> sylt.isNotEmpty()
                syltLines.isEmpty() -> fieldLines.isNotEmpty() || sylt.isNotEmpty()
                else -> syltOldDesc || sylt.size > 1
            }
            if (!changeUslt && !changeSylt) return CleanResult.ALREADY_CLEAN
            if (dryRun) return CleanResult.CHANGED
            val plain = when {
                field != null -> Lyrics.plainForField(field)
                syltLines.isNotEmpty() -> Lyrics.toPlainLyrics(Lyrics.formatLrc(syltLines))
                else -> ""
            }
            val lang = uslt.firstOrNull()?.language?.takeIf { it.length == 3 } ?: Lyrics.languageOf(plain)
            fun frame(id: String): org.jaudiotagger.tag.id3.AbstractID3v2Frame =
                if (tag is org.jaudiotagger.tag.id3.ID3v24Tag) org.jaudiotagger.tag.id3.ID3v24Frame(id) else ID3v23Frame(id)
            if (changeUslt) {
                tag.removeFrame("USLT")
                if (plain.isNotBlank())
                    tag.setFrame(frame("USLT").apply { body = org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT(1.toByte(), lang, "", plain) })
            }
            if (changeSylt) {
                tag.removeFrame("SYLT")
                if (wantSylt) {
                    val lines = syltLines.ifEmpty { fieldLines }
                    val sLang = sylt.firstOrNull()?.language?.takeIf { it.length == 3 } ?: lang
                    tag.setFrame(frame("SYLT").apply { body = syltBody(sLang, lines) })
                }
            }
            audio.save()
            return CleanResult.CHANGED
        } else {
            val tag = audio.tag ?: return CleanResult.NO_LYRICS
            val field = tag.getFirst(FieldKey.LYRICS)?.takeIf { it.isNotBlank() } ?: return CleanResult.NO_LYRICS
            if (!Lyrics.hasTimestamps(field)) return CleanResult.ALREADY_CLEAN
            if (lrcInFieldNonMp3 && Lyrics.isLrc(field)) return CleanResult.ALREADY_CLEAN
            if (dryRun) return CleanResult.CHANGED
            val plain = Lyrics.plainForField(field)
            tag.deleteField(FieldKey.LYRICS)
            if (plain.isNotBlank()) tag.setField(FieldKey.LYRICS, plain)
            audio.commit()
            return CleanResult.CHANGED
        }
    }

    fun readLyricsState(file: File): LyricsState = try {
        val audio = AudioFileIO.read(file)
        if (audio is MP3File) {
            val tag = audio.iD3v2Tag
            val field = tag?.getFirst(FieldKey.LYRICS)?.takeIf { it.isNotBlank() }
            val frame = tag?.getFrame("SYLT")
            val frames = when (frame) { is List<*> -> frame; null -> emptyList<Any>(); else -> listOf(frame) }
            val body = frames.filterIsInstance<org.jaudiotagger.tag.id3.AbstractID3v2Frame>()
                .mapNotNull { it.body as? FrameBodySYLT }.firstOrNull()
            val lines = body?.let { Lyrics.parseSylt(it.lyrics ?: ByteArray(0), it.textEncoding.toInt()) }.orEmpty()
            val lrc = if (lines.isNotEmpty()) Lyrics.formatLrc(lines) else null
            LyricsState(field, body != null, lrc)
        } else {
            val field = audio.tag?.getFirst(FieldKey.LYRICS)?.takeIf { it.isNotBlank() }
            LyricsState(field, false, null)
        }
    } catch (e: Exception) { LyricsState() }

    /**
     * Manual lyrics editor / convert: writes only the lyrics ([text] blank = remove them). mp3: USLT
     * (language "per"/"eng") and, for LRC input, SYLT; a plain save drops an old SYLT so they don't disagree.
     * When [lrcInLyricsField] is true, the lyrics field keeps the LRC text; otherwise it stores plain text
     * (m4a / flac still get LRC in the field when converting to synced, because they have no SYLT).
     * Every other tag (and the ID3 version / ID3v1) is left as it is; the MUSICTAGFIXER marker is not touched.
     */
    fun writeLyricsOnly(file: File, text: String?, lrcInLyricsField: Boolean = false, writeSylt: Boolean = true) {
        WriteGuard.check(file)
        val parsed = text?.let { Lyrics.fromEditor(it) }
        val audio = AudioFileIO.read(file)
        if (audio is MP3File) {
            val tag: AbstractID3v2Tag = audio.iD3v2Tag ?: ID3v23Tag().also { audio.setID3v2Tag(it) }
            fun frame(id: String): org.jaudiotagger.tag.id3.AbstractID3v2Frame =
                if (tag is org.jaudiotagger.tag.id3.ID3v24Tag) org.jaudiotagger.tag.id3.ID3v24Frame(id) else ID3v23Frame(id)
            tag.removeFrame("USLT"); tag.removeFrame("SYLT")
            if (parsed != null) {
                val (plain, lrc) = parsed
                val lang = Lyrics.languageOf(plain)
                // USLT is the plain lyrics frame: never LRC timestamps (players show them as text). Synced goes to SYLT.
                val field = Lyrics.plainForField(plain)
                if (field.isNotBlank())
                    tag.setFrame(frame("USLT").apply { body = org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT(1.toByte(), lang, "", field) })
                val synced = lrc?.let { Lyrics.parseLrc(it) }.orEmpty()
                if (writeSylt && synced.isNotEmpty())
                    tag.setFrame(frame("SYLT").apply { body = syltBody(lang, synced) })
            }
            audio.save()
        } else {
            val tag = audio.tagOrCreateAndSetDefault
            tag.deleteField(FieldKey.LYRICS)
            if (parsed != null) {
                val stored = if (lrcInLyricsField && parsed.second != null) parsed.second!! else Lyrics.plainForField(parsed.first)
                if (stored.isNotBlank()) tag.setField(FieldKey.LYRICS, stored)
            }
            audio.commit()
        }
    }

    /** Fields "Remove site ads from tags" looks at. */
    val AD_FIELDS = listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.ALBUM_ARTIST, FieldKey.GENRE, FieldKey.COMMENT)

    private fun adEdits(tag: Tag, stripper: AdStripper): Map<FieldKey, String> {
        val out = LinkedHashMap<FieldKey, String>()
        for (k in AD_FIELDS) {
            val all = try { tag.getAll(k) } catch (_: Exception) { emptyList<String>() }
            // Several comment frames (iTunes data, other languages): leave them alone.
            if (all.size != 1) continue
            val v = all[0] ?: continue
            val c = stripper.clean(v) ?: continue
            if (c == v) continue
            // Never blank the title or artist: keep the original if it was nothing but junk.
            if (c.isBlank() && (k == FieldKey.TITLE || k == FieldKey.ARTIST)) continue
            out[k] = c
        }
        return out
    }

    /** True when the file's title / artist / album / album artist / genre / comment contain site ads. */
    fun hasAds(file: File, stripper: AdStripper): Boolean = try {
        val tag = AudioFileIO.read(file).tag
        tag != null && adEdits(tag, stripper).isNotEmpty()
    } catch (_: Exception) { false }

    /**
     * Removes site ads from the text fields in place; everything else (cover, lyrics, chapters, other frames) stays.
     * Returns the fields after cleaning, or null when nothing had to change.
     */
    fun cleanAds(file: File, stripper: AdStripper): TextFields? {
        WriteGuard.check(file)
        val chapters = if (file.extension.equals("mp3", true)) runCatching { Id3Chapters.read(file) }.getOrDefault(emptyList()) else emptyList()
        val audio = AudioFileIO.read(file)
        val tag: Tag = (if (audio is MP3File) audio.iD3v2Tag else audio.tag) ?: return null
        val edits = adEdits(tag, stripper)
        if (edits.isEmpty()) return null
        for ((k, v) in edits) {
            try { tag.deleteField(k) } catch (_: Exception) {}
            if (v.isNotBlank()) try { tag.setField(k, v) } catch (_: Exception) {}
        }
        if (audio is MP3File) audio.save() else audio.commit()
        if (chapters.isNotEmpty()) Id3Chapters.write(file, chapters)
        fun g(k: FieldKey) = try { tag.getFirst(k)?.takeIf { it.isNotEmpty() } } catch (_: Exception) { null }
        return TextFields(g(FieldKey.TITLE), g(FieldKey.ARTIST), g(FieldKey.ALBUM), g(FieldKey.ALBUM_ARTIST), g(FieldKey.YEAR), g(FieldKey.GENRE), g(FieldKey.TRACK))
    }

    /** Manual "Edit tags" fields. Blank values clear the corresponding frame; everything else is left alone. */
    data class TextFields(
        val title: String? = null,
        val artist: String? = null,
        val album: String? = null,
        val albumArtist: String? = null,
        val year: String? = null,
        val genre: String? = null,
        val track: String? = null,
    )

    fun readTextFields(file: File): TextFields {
        val tag = try { AudioFileIO.read(file).tag } catch (e: Exception) { return TextFields() } ?: return TextFields()
        fun g(k: FieldKey) = try { tag.getFirst(k)?.takeIf { it.isNotEmpty() } } catch (_: Exception) { null }
        return TextFields(g(FieldKey.TITLE), g(FieldKey.ARTIST), g(FieldKey.ALBUM), g(FieldKey.ALBUM_ARTIST),
            g(FieldKey.YEAR), g(FieldKey.GENRE), g(FieldKey.TRACK))
    }

    /**
     * Writes only the text fields in [fields] (and [marker] when given). Cover, lyrics (plain + synced),
     * chapters and every other frame stay as they are; the ID3 version is not converted.
     */
    fun writeTextFields(file: File, fields: TextFields, marker: FixMarker? = null) {
        WriteGuard.check(file)
        val chapters = if (file.extension.equals("mp3", true)) runCatching { Id3Chapters.read(file) }.getOrDefault(emptyList()) else emptyList()
        val audio = AudioFileIO.read(file)
        val tag: Tag = if (audio is MP3File) {
            audio.iD3v2Tag ?: ID3v23Tag().also { audio.setID3v2Tag(it as AbstractID3v2Tag) }
        } else audio.tagOrCreateAndSetDefault
        fun setOrClear(key: FieldKey, value: String?) {
            try { tag.deleteField(key) } catch (_: Exception) {}
            val v = value?.trim().orEmpty()
            if (v.isNotEmpty()) try { tag.setField(key, v) } catch (_: Exception) {}
        }
        setOrClear(FieldKey.TITLE, fields.title)
        setOrClear(FieldKey.ARTIST, fields.artist)
        setOrClear(FieldKey.ALBUM, fields.album)
        setOrClear(FieldKey.ALBUM_ARTIST, fields.albumArtist)
        setOrClear(FieldKey.YEAR, fields.year)
        setOrClear(FieldKey.GENRE, fields.genre)
        setOrClear(FieldKey.TRACK, fields.track)
        marker?.let { setMarker(tag, it) }
        if (audio is MP3File) audio.save() else audio.commit()
        if (chapters.isNotEmpty()) Id3Chapters.write(file, chapters)
    }

    fun write(file: File, info: TrackInfo, options: Options = Options()) {
        WriteGuard.check(file)
        // jaudiotagger drops chapter titles on save; keep them and write them back afterwards.
        val chapters = if (file.extension.equals("mp3", true)) runCatching { Id3Chapters.read(file) }.getOrDefault(emptyList()) else emptyList()
        writeTags(file, info, options)
        if (chapters.isNotEmpty()) Id3Chapters.write(file, chapters)
    }

    private fun writeTags(file: File, info: TrackInfo, options: Options) {
        WriteGuard.check(file)
        val audio = AudioFileIO.read(file)
        val tag: Tag
        if (audio is MP3File) {
            val existing = audio.iD3v2Tag
            val v23 = when (existing) {
                null -> ID3v23Tag()
                is ID3v23Tag -> existing
                else -> ID3v23Tag(existing)
            }
            audio.setID3v2Tag(v23 as org.jaudiotagger.tag.id3.AbstractID3v2Tag)
            // ID3v1 cannot hold Persian text; drop it so players use ID3v2.
            if (audio.hasID3v1Tag()) audio.setID3v1Tag(null as org.jaudiotagger.tag.id3.ID3v1Tag?)
            tag = v23
        } else {
            tag = audio.tagOrCreateAndSetDefault
        }
        fun set(key: FieldKey, value: String?) {
            // Lean text: car stereos (AVRCP) and players receive these fields, so very long ones are cut.
            if (!value.isNullOrBlank()) tag.setField(key, value.trim().take(MAX_TEXT))
        }
        set(FieldKey.TITLE, info.title)
        set(FieldKey.ARTIST, info.artist)
        set(FieldKey.ALBUM, info.album)
        set(FieldKey.YEAR, info.year)
        set(FieldKey.GENRE, info.genre)
        val plainText = (info.plainLyrics ?: info.syncedLyrics?.let { Lyrics.lrcToPlain(it) })
            ?.let { Lyrics.plainForField(it) }?.takeIf { it.isNotBlank() }
        val lyricsText = when {
            !options.writeLyrics -> null
            // ID3 USLT is always plain text; LRC in the lyrics field is only for m4a / flac (no SYLT there).
            tag !is AbstractID3v2Tag && options.lrcInLyricsField && info.syncedLyrics != null -> info.syncedLyrics
            else -> plainText
        }
        val lang = if (Regex("[\\u0600-\\u06FF]").containsMatchIn(lyricsText ?: info.title ?: "")) "per" else "eng"
        if (!lyricsText.isNullOrBlank()) {
            if (tag is AbstractID3v2Tag) {
                tag.removeFrame("USLT")
                val frame = ID3v23Frame("USLT")
                frame.body = org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT(1.toByte(), lang, "", lyricsText)
                tag.setFrame(frame)
            } else {
                tag.deleteField(FieldKey.LYRICS)
                tag.setField(FieldKey.LYRICS, lyricsText)
            }
        }
        if (options.writeLyrics && options.writeSylt && tag is AbstractID3v2Tag) {
            val synced = info.syncedLyrics?.let { Lyrics.parseLrc(it) }.orEmpty()
            if (synced.isNotEmpty()) {
                tag.removeFrame("SYLT")
                val frame = ID3v23Frame("SYLT")
                frame.body = syltBody(lang, synced)
                tag.setFrame(frame)
            }
        } else if (options.writeLyrics && !options.writeSylt && tag is AbstractID3v2Tag) {
            // SYLT turned off in Settings: a re-fix also drops an old one.
            tag.removeFrame("SYLT")
        }
        val cover = info.coverData
        if (cover != null) {
            tag.deleteArtworkField()
            val art = ArtworkFactory.getNew()
            art.binaryData = cover
            art.mimeType = info.coverMime ?: "image/jpeg"
            art.description = ""
            art.pictureType = 3 // front cover
            if (tag is org.jaudiotagger.tag.flac.FlacTag) {
                val (w, h) = ImageSize.of(cover)
                tag.setField(tag.createArtworkField(cover, 3, art.mimeType, "", w, h, 24, 0))
            } else {
                tag.setField(art)
            }
        }
        options.marker?.let { setMarker(tag, it) }
        if (audio is MP3File) {
            audio.save()
        } else {
            audio.commit()
        }
    }

    object ImageSize {
        fun of(d: ByteArray): Pair<Int, Int> {
            try {
                if (d.size > 24 && d[0] == 0x89.toByte() && d[1] == 'P'.code.toByte()) {
                    fun be(o: Int) = ((d[o].toInt() and 0xFF) shl 24) or ((d[o + 1].toInt() and 0xFF) shl 16) or ((d[o + 2].toInt() and 0xFF) shl 8) or (d[o + 3].toInt() and 0xFF)
                    return be(16) to be(20)
                }
                if (d.size > 4 && d[0] == 0xFF.toByte() && d[1] == 0xD8.toByte()) {
                    var i = 2
                    while (i + 9 < d.size) {
                        if (d[i] != 0xFF.toByte()) { i++; continue }
                        val marker = d[i + 1].toInt() and 0xFF
                        val len = ((d[i + 2].toInt() and 0xFF) shl 8) or (d[i + 3].toInt() and 0xFF)
                        if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                            val h = ((d[i + 5].toInt() and 0xFF) shl 8) or (d[i + 6].toInt() and 0xFF)
                            val w = ((d[i + 7].toInt() and 0xFF) shl 8) or (d[i + 8].toInt() and 0xFF)
                            return w to h
                        }
                        i += 2 + len
                    }
                }
            } catch (_: Exception) {}
            return 0 to 0
        }
    }

    data class ReadBack(
        val title: String?, val artist: String?, val album: String?, val year: String?,
        val genre: String?, val coverBytes: Int, val coverMime: String?, val coverType: Int?,
        val lyrics: String?, val syltLines: Int,
    )

    /**
     * Full-scan result: tracklist in the comment, in the lyrics field only if that is empty, and as ID3 chapters
     * (CHAP/CTOC) for mp3. Title, artist, album and cover of the file are left as they are.
     */
    fun writeTracklist(file: File, result: FullScan.Result, writeLyricsIfEmpty: Boolean = true, marker: FixMarker? = null) {
        WriteGuard.check(file)
        val text = FullScan.tracklistText(result)
        val audio = AudioFileIO.read(file)
        val tag: Tag = if (audio is MP3File) {
            val v23 = when (val existing = audio.iD3v2Tag) { null -> ID3v23Tag(); is ID3v23Tag -> existing; else -> ID3v23Tag(existing) }
            audio.setID3v2Tag(v23 as AbstractID3v2Tag)
            if (audio.hasID3v1Tag()) audio.setID3v1Tag(null as org.jaudiotagger.tag.id3.ID3v1Tag?)
            v23
        } else audio.tagOrCreateAndSetDefault
        tag.deleteField(FieldKey.COMMENT)
        tag.setField(FieldKey.COMMENT, text)
        val hasLyrics = when (tag) {
            is AbstractID3v2Tag -> tag.getFirst(FieldKey.LYRICS).isNotBlank()
            else -> tag.getFirst(FieldKey.LYRICS).isNotBlank()
        }
        if (writeLyricsIfEmpty && !hasLyrics) {
            if (tag is AbstractID3v2Tag) {
                val frame = ID3v23Frame("USLT")
                val lang = if (Regex("[\\u0600-\\u06FF]").containsMatchIn(text)) "per" else "eng"
                frame.body = org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT(1.toByte(), lang, "", text)
                tag.setFrame(frame)
            } else tag.setField(FieldKey.LYRICS, text)
        }
        marker?.let { setMarker(tag, it) }
        if (audio is MP3File) audio.save() else audio.commit()
        if (audio is MP3File) {
            Id3Chapters.write(file, result.segments.map {
                Id3Chapters.Chapter((it.startSec * 1000).toLong(), (it.endSec * 1000).toLong(), it.label)
            })
        }
    }

    /**
     * Replaces an oversized embedded cover by a normalized one (one front-cover picture, within [CoverPolicy]).
     * Every other tag, the lyrics and the audio stay as they are. False = nothing to shrink.
     */
    /**
     * Replaces the front cover with [data] (null = remove every picture). Text fields, lyrics, the marker and other
     * frames stay; mp3 chapters are written back because jaudiotagger drops their titles on save. Used by the cover
     * editor (macOS app).
     */
    fun writeCover(file: File, data: ByteArray?, mime: String? = null) {
        WriteGuard.check(file)
        val chapters = if (file.extension.equals("mp3", true)) runCatching { Id3Chapters.read(file) }.getOrDefault(emptyList()) else emptyList()
        val audio = AudioFileIO.read(file)
        val tag: Tag = if (audio is MP3File) {
            audio.iD3v2Tag ?: ID3v23Tag().also { audio.setID3v2Tag(it as AbstractID3v2Tag) }
        } else audio.tagOrCreateAndSetDefault
        tag.deleteArtworkField()
        if (data != null) {
            val art = ArtworkFactory.getNew()
            art.binaryData = data
            art.mimeType = mime ?: ImageInfo.of(data).mime ?: "image/jpeg"
            art.description = ""
            art.pictureType = 3
            if (tag is org.jaudiotagger.tag.flac.FlacTag) {
                val (w, h) = ImageSize.of(data)
                tag.setField(tag.createArtworkField(data, 3, art.mimeType, "", w, h, 24, 0))
            } else tag.setField(art)
        }
        if (audio is MP3File) audio.save() else audio.commit()
        if (chapters.isNotEmpty()) Id3Chapters.write(file, chapters)
    }

    fun shrinkCover(file: File, normalizer: CoverNormalizer): Boolean {
        WriteGuard.check(file)
        val chapters = if (file.extension.equals("mp3", true)) runCatching { Id3Chapters.read(file) }.getOrDefault(emptyList()) else emptyList()
        val audio = AudioFileIO.read(file)
        val tag: Tag = (if (audio is MP3File) audio.iD3v2Tag else audio.tag) ?: return false
        val arts = tag.artworkList
        if (arts.isEmpty()) return false
        val first = arts.firstOrNull { it.pictureType == 3 } ?: arts.first()
        val data = first.binaryData ?: return false
        val normalized = normalizer.normalize(data) ?: return false
        if (arts.size == 1 && normalized.first.contentEquals(data)) return false
        val cover = normalized.first
        tag.deleteArtworkField()
        val art = ArtworkFactory.getNew()
        art.binaryData = cover
        art.mimeType = normalized.second
        art.description = ""
        art.pictureType = 3
        if (tag is org.jaudiotagger.tag.flac.FlacTag) {
            val (w, h) = ImageSize.of(cover)
            tag.setField(tag.createArtworkField(cover, 3, art.mimeType, "", w, h, 24, 0))
        } else tag.setField(art)
        if (audio is MP3File) audio.save() else audio.commit()
        if (chapters.isNotEmpty()) Id3Chapters.write(file, chapters)
        return true
    }

    /**
     * Adds only the marker (Trace scan confirmation): every other frame/field and the tag version stay as they are;
     * mp3 chapters are written back because jaudiotagger drops their titles on save.
     */
    fun addMarker(file: File, marker: FixMarker) {
        WriteGuard.check(file)
        val chapters = if (file.extension.equals("mp3", true)) runCatching { Id3Chapters.read(file) }.getOrDefault(emptyList()) else emptyList()
        val audio = AudioFileIO.read(file)
        val tag: Tag = if (audio is MP3File) {
            audio.iD3v2Tag ?: ID3v23Tag().also { audio.setID3v2Tag(it as AbstractID3v2Tag) }
        } else audio.tagOrCreateAndSetDefault
        setMarker(tag, marker)
        if (audio is MP3File) audio.save() else audio.commit()
        if (chapters.isNotEmpty()) Id3Chapters.write(file, chapters)
    }

    /** Writes the hidden "fixed by Music Tag Fixer" marker, leaving other custom fields alone. */
    private fun setMarker(tag: Tag, marker: FixMarker) {
        val value = marker.format()
        when (tag) {
            is AbstractID3v2Tag -> {
                val frame = ID3v23Frame("TXXX")
                frame.body = org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX(0.toByte(), FixMarker.KEY, value)
                // setField replaces only the TXXX with the same description; other TXXX frames stay.
                tag.setField(frame)
            }
            is org.jaudiotagger.tag.mp4.Mp4Tag -> {
                tag.setField(org.jaudiotagger.tag.mp4.field.Mp4TagReverseDnsField(
                    "----:com.apple.iTunes:" + FixMarker.KEY, "com.apple.iTunes", FixMarker.KEY, value))
            }
            is org.jaudiotagger.tag.flac.FlacTag -> {
                tag.vorbisCommentTag.setField(org.jaudiotagger.tag.vorbiscomment.VorbisCommentTagField(FixMarker.KEY, value))
            }
            is org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag ->
                tag.setField(org.jaudiotagger.tag.vorbiscomment.VorbisCommentTagField(FixMarker.KEY, value))
        }
    }

    /** The marker of [file], or null if the app never fixed it. */
    fun readMarker(file: File): FixMarker? {
        val tag = try { AudioFileIO.read(file).tag } catch (e: Exception) { return null } ?: return null
        val raw: String? = when (tag) {
            is AbstractID3v2Tag -> {
                val f = tag.getFrame("TXXX")
                val frames = when (f) { is List<*> -> f; null -> emptyList<Any>(); else -> listOf(f) }
                frames.filterIsInstance<org.jaudiotagger.tag.id3.AbstractID3v2Frame>()
                    .mapNotNull { it.body as? org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX }
                    .firstOrNull { it.description == FixMarker.KEY }?.text
            }
            is org.jaudiotagger.tag.mp4.Mp4Tag -> tag.getFirst("----:com.apple.iTunes:" + FixMarker.KEY)
            is org.jaudiotagger.tag.flac.FlacTag -> tag.vorbisCommentTag.getFirst(FixMarker.KEY)
            is org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag -> tag.getFirst(FixMarker.KEY)
            else -> null
        }
        return FixMarker.parse(raw)
    }

    /** Reads all TXXX descriptions (tests). */
    fun txxxDescriptions(file: File): List<String> {
        val tag = AudioFileIO.read(file).tag as? AbstractID3v2Tag ?: return emptyList()
        val f = tag.getFrame("TXXX")
        val frames = when (f) { is List<*> -> f; null -> emptyList<Any>(); else -> listOf(f) }
        return frames.filterIsInstance<org.jaudiotagger.tag.id3.AbstractID3v2Frame>()
            .mapNotNull { (it.body as? org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX)?.description }
    }

    fun read(file: File): ReadBack {
        val audio = AudioFileIO.read(file)
        val tag = audio.tag
        fun g(k: FieldKey) = tag?.getFirst(k)?.takeIf { it.isNotEmpty() }
        val art = tag?.firstArtwork
        return ReadBack(
            g(FieldKey.TITLE), g(FieldKey.ARTIST), g(FieldKey.ALBUM), g(FieldKey.YEAR), g(FieldKey.GENRE),
            art?.binaryData?.size ?: 0, art?.mimeType, art?.pictureType,
            g(FieldKey.LYRICS),
            (tag as? AbstractID3v2Tag)?.getFrame("SYLT")?.size ?: 0,
        )
    }
}
