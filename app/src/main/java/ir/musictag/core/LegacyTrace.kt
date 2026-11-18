package ir.musictag.core

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.audio.mp3.MP3File
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyAPIC
import org.jaudiotagger.tag.id3.framebody.FrameBodyCOMM
import org.jaudiotagger.tag.id3.framebody.FrameBodySYLT
import org.jaudiotagger.tag.id3.framebody.FrameBodyUSLT
import java.io.File

/**
 * "Trace scan": recognises files tagged by versions 1.0–1.5, which wrote no MUSICTAGFIXER marker, from the exact
 * traces their Tagger left (checked against the decompiled 1.0–1.5 APKs; all used the same code path):
 *  - mp3: ID3v2.3 (TagOptionSingleton ID3_V23; v2.4 tags converted) and the ID3v1 tag removed;
 *  - APIC picture type 3 (front cover), empty description, image/jpeg or image/png, at most 2 MB (cover normalizer);
 *  - cover size from the download order: iTunes artwork "1200x1200bb" / "600x600bb" / "100x100bb" (fit inside the box,
 *    so 1200x1190 is possible), Deezer cover_xl 1000x1000, Shazam coverarthq 400x400 -> longest side 1200/1000/600/400/100;
 *  - USLT: UTF-16, language "eng" or "per", empty description; SYLT: UTF-16, ms timestamps (2), type lyrics (1), empty description;
 *  - title/artist/album/year/genre (each written when known: Shazam + iTunes/Deezer);
 *  - full scan (1.5): CTOC "toc" (top-level, ordered) with "chp0".. CHAP frames, tracklist "m:ss Artist - Title" in COMM;
 *  - m4a / flac: cover (flac: type 3, empty description, 24-bit, 0 indexed colours), LYRICS field, the five fields;
 *  - the file was modified after the app was installed (PackageManager.firstInstallTime).
 * Purely local: reads tags only, no network.
 */
object LegacyTrace {
    enum class Trait(val points: Int) {
        ID3V23_NO_V1(2), COVER_FRONT(1), COVER_SIZE(2), USLT(2), SYLT(2), FIELDS_ALL(2), FIELDS_BASIC(1),
        LYRICS(2), FULLSCAN(5), AFTER_INSTALL(1), STORE_PURCHASE(-2),
    }

    /** Why a file cannot be from an older version (they always did the opposite). */
    enum class Exclusion { HAS_ID3V1, NOT_ID3V23, MODIFIED_BEFORE_INSTALL, NO_TAG, UNREADABLE, HAS_MARKER }

    data class Result(val score: Int, val threshold: Int, val traits: Set<Trait>, val exclusion: Exclusion? = null) {
        val probable get() = exclusion == null && score >= threshold
        val fullScan get() = Trait.FULLSCAN in traits
        /** Compact form for caches: "score/threshold/TRAIT,TRAIT" or "x/EXCLUSION". */
        fun format() = if (exclusion != null) "x/${exclusion.name}" else "$score/$threshold/" + traits.joinToString(",") { it.name }
        companion object {
            fun parse(s: String?): Result? {
                val p = s?.split("/") ?: return null
                return runCatching {
                    if (p[0] == "x") Result(0, 0, emptySet(), Exclusion.valueOf(p[1]))
                    else Result(p[0].toInt(), p[1].toInt(),
                        p.getOrElse(2) { "" }.split(",").filter { it.isNotEmpty() }.mapTo(LinkedHashSet()) { Trait.valueOf(it) })
                }.getOrNull()
            }
        }
    }

    const val THRESHOLD_MP3 = 7
    const val THRESHOLD_OTHER = 6
    /** Covers are a download of one of these: longest side in pixels. */
    val COVER_SIDES = setOf(1200, 1000, 600, 400, 100)
    private const val MAX_COVER = 2 * 1024 * 1024
    private const val CLOCK_SLACK_MS = 5 * 60_000L
    private val tracklistLine = Regex("^\\d{1,2}:\\d{2}(:\\d{2})? .+$")

    /**
     * Scores [file]. [modifiedMs] = the file's modification time, [installedMs] = the app's first install time
     * (0 = unknown, the date check is skipped).
     */
    fun analyze(file: File, modifiedMs: Long, installedMs: Long): Result {
        val audio = try { AudioFileIO.read(file) } catch (e: Exception) { return Result(0, 0, emptySet(), Exclusion.UNREADABLE) }
        val traits = LinkedHashSet<Trait>()
        if (installedMs > 0) {
            if (modifiedMs in 1 until installedMs - CLOCK_SLACK_MS) return Result(0, 0, emptySet(), Exclusion.MODIFIED_BEFORE_INSTALL)
            if (modifiedMs > 0) traits.add(Trait.AFTER_INSTALL)
        }
        val threshold: Int
        val tag: Tag
        if (audio is MP3File) {
            threshold = THRESHOLD_MP3
            if (audio.hasID3v1Tag()) return Result(0, 0, emptySet(), Exclusion.HAS_ID3V1)
            val v2 = audio.iD3v2Tag ?: return Result(0, 0, emptySet(), Exclusion.NO_TAG)
            if (v2 !is ID3v23Tag) return Result(0, 0, emptySet(), Exclusion.NOT_ID3V23)
            if (hasMarker(v2)) return Result(0, 0, emptySet(), Exclusion.HAS_MARKER)
            traits.add(Trait.ID3V23_NO_V1)
            tag = v2
            frames(v2, "APIC").mapNotNull { it.body as? FrameBodyAPIC }.firstOrNull { it.pictureType == 3 }?.let { pic ->
                val mime = pic.mimeType.orEmpty().lowercase()
                if (pic.description.isNullOrEmpty() && (mime == "image/jpeg" || mime == "image/png")) traits.add(Trait.COVER_FRONT)
                if (coverSizeMatches(pic.imageData)) traits.add(Trait.COVER_SIZE)
            }
            frames(v2, "USLT").mapNotNull { it.body as? FrameBodyUSLT }.firstOrNull()?.let { u ->
                if (u.description.isNullOrEmpty() && u.textEncoding.toInt() == 1 && u.language in setOf("eng", "per")) traits.add(Trait.USLT)
            }
            frames(v2, "SYLT").mapNotNull { it.body as? FrameBodySYLT }.firstOrNull()?.let { s ->
                if ((s.description.isNullOrEmpty() || s.description == Tagger.SYLT_DESC_BOM) && s.textEncoding.toInt() == 1 && s.timeStampFormat == 2 && s.contentType == 1) traits.add(Trait.SYLT)
            }
            if (Id3Chapters.hasOurLayout(file)) {
                val comm = frames(v2, "COMM").mapNotNull { it.body as? FrameBodyCOMM }.firstOrNull { it.description.isNullOrEmpty() }?.text
                val lines = comm?.lines()?.filter { it.isNotBlank() }.orEmpty()
                if (lines.isNotEmpty() && lines.all { tracklistLine.matches(it) }) traits.add(Trait.FULLSCAN)
            }
        } else {
            threshold = THRESHOLD_OTHER
            tag = audio.tag ?: return Result(0, 0, emptySet(), Exclusion.NO_TAG)
            if (readMarkerValue(tag) != null) return Result(0, 0, emptySet(), Exclusion.HAS_MARKER)
            when (tag) {
                is org.jaudiotagger.tag.flac.FlacTag -> tag.images.firstOrNull { it.pictureType == 3 }?.let { p ->
                    if (p.description.isNullOrEmpty() && p.colourDepth == 24 && p.indexedColourCount == 0) traits.add(Trait.COVER_FRONT)
                    if (coverSizeMatches(p.imageData)) traits.add(Trait.COVER_SIZE)
                }
                else -> tag.firstArtwork?.let { a ->
                    traits.add(Trait.COVER_FRONT)
                    if (coverSizeMatches(a.binaryData)) traits.add(Trait.COVER_SIZE)
                }
            }
            if (tag.getFirst(FieldKey.LYRICS).isNotBlank()) traits.add(Trait.LYRICS)
            if (tag is org.jaudiotagger.tag.mp4.Mp4Tag && listOf("apID", "purd", "ownr", "cnID").any { runCatching { tag.getFirst(it) }.getOrDefault("").isNotEmpty() })
                traits.add(Trait.STORE_PURCHASE)
        }
        fun filled(k: FieldKey) = runCatching { tag.getFirst(k) }.getOrDefault("").isNotBlank()
        val basic = filled(FieldKey.TITLE) && filled(FieldKey.ARTIST)
        if (basic && listOf(FieldKey.ALBUM, FieldKey.YEAR, FieldKey.GENRE).all { filled(it) }) traits.add(Trait.FIELDS_ALL)
        else if (basic) traits.add(Trait.FIELDS_BASIC)
        return Result(traits.sumOf { it.points }, threshold, traits)
    }

    fun coverSizeMatches(data: ByteArray?): Boolean {
        if (data == null || data.isEmpty() || data.size > MAX_COVER) return false
        val (w, h) = Tagger.ImageSize.of(data)
        return w > 0 && h > 0 && maxOf(w, h) in COVER_SIDES
    }

    private fun frames(tag: AbstractID3v2Tag, id: String): List<AbstractID3v2Frame> {
        val f = tag.getFrame(id)
        val all = when (f) { is List<*> -> f; null -> emptyList<Any>(); else -> listOf(f) }
        return all.filterIsInstance<AbstractID3v2Frame>()
    }

    private fun hasMarker(tag: AbstractID3v2Tag) = frames(tag, "TXXX")
        .any { (it.body as? org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX)?.description == FixMarker.KEY }

    private fun readMarkerValue(tag: Tag): String? = when (tag) {
        is org.jaudiotagger.tag.mp4.Mp4Tag -> tag.getFirst("----:com.apple.iTunes:" + FixMarker.KEY).takeIf { it.isNotEmpty() }
        is org.jaudiotagger.tag.flac.FlacTag -> tag.vorbisCommentTag.getFirst(FixMarker.KEY).takeIf { it.isNotEmpty() }
        else -> null
    }
}
