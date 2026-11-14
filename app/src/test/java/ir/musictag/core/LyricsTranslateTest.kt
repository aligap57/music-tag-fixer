package ir.musictag.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class LyricsTranslateTest {
    private val originalGet = Translator.httpGet
    private val originalSleep = Translator.sleeper
    @After fun restore() {
        Translator.httpGet = originalGet
        Translator.sleeper = originalSleep
    }

    private val englishLrc = """
        [ar:Ebi]
        [ti:Asal]
        [00:01.00] Hello world
        [00:04.20] Good morning
        [00:08.00] See you later
    """.trimIndent()

    @Test fun skipsPersianEmptyAndCues() {
        assertTrue(LyricsTranslate.shouldSkip(""))
        assertTrue(LyricsTranslate.shouldSkip("   "))
        assertTrue(LyricsTranslate.shouldSkip("میام از شهر عشق"))
        assertTrue(LyricsTranslate.shouldSkip("سلام دنیا"))
        assertTrue(LyricsTranslate.shouldSkip("[instrumental]"))
        assertTrue(LyricsTranslate.shouldSkip("[Instrumental]"))
        assertTrue(LyricsTranslate.shouldSkip("(instrumental)"))
        assertTrue(LyricsTranslate.shouldSkip("♪"))
        assertTrue(LyricsTranslate.shouldSkip("♫ ♪"))
        assertTrue(LyricsTranslate.shouldSkip("[chorus]"))
        assertTrue(LyricsTranslate.shouldSkip("[ar:Ebi]"))
        assertFalse(LyricsTranslate.shouldSkip("Hello world"))
        assertFalse(LyricsTranslate.shouldSkip("Good morning"))
        assertTrue(LyricsTranslate.isArabicScript("سلام"))
        assertFalse(LyricsTranslate.isArabicScript("Hello"))
        assertTrue(LyricsTranslate.isArabicScript("سلام دنیا hello"))
    }

    @Test fun linesToTranslateSkipsCuesAndPersian() {
        val text = """
            [00:01.00] Hello
            [00:04.00] ♪
            [00:08.00] میام از شهر عشق
            [00:12.00] [instrumental]
            [00:16.00] See you
        """.trimIndent()
        assertEquals(listOf("Hello", "See you"), LyricsTranslate.linesToTranslate(text))
    }

    @Test fun applyLrcInsertsUntimedContinuationByDefault() {
        val map = mapOf(
            "Hello world" to "سلام دنیا",
            "Good morning" to "صبح بخیر",
            "See you later" to "بعداً می‌بینمت",
        )
        val out = LyricsTranslate.apply(englishLrc, map)
        val lines = out.lines()
        assertTrue(lines.first() == LyricsTranslate.MARKER || lines.any { it == LyricsTranslate.MARKER })
        assertEquals("[00:01.00] Hello world", lines.first { LyricsTranslate.splitTimed(it)?.text == "Hello world" })
        val helloAt = lines.indexOfFirst { it.contains("Hello world") }
        assertEquals("سلام دنیا", lines[helloAt + 1].trim())
        val mornAt = lines.indexOfFirst { it.contains("Good morning") }
        assertEquals("صبح بخیر", lines[mornAt + 1].trim())
        assertEquals("بعداً می‌بینمت", lines[lines.indexOfFirst { it.contains("See you later") } + 1].trim())
        assertNull(LyricsTranslate.splitTimed(lines[helloAt + 1]))
        assertTrue(LyricsTranslate.hasTranslation(out))
        assertTrue(Lyrics.isLrc(out))
    }

    @Test fun applyPlainInsertsTranslationBeneath() {
        val plain = "Hello world\n\nGood morning\n[instrumental]\nSee you later"
        val map = mapOf(
            "Hello world" to "سلام دنیا",
            "Good morning" to "صبح بخیر",
            "See you later" to "بعداً می‌بینمت",
        )
        val out = LyricsTranslate.apply(plain, map)
        assertEquals(
            "Hello world\nسلام دنیا\n\nGood morning\nصبح بخیر\n[instrumental]\nSee you later\nبعداً می‌بینمت",
            out,
        )
        assertTrue(LyricsTranslate.hasTranslation(out))
        assertFalse(Lyrics.isLrc(out))
    }

    @Test fun doesNotTranslateTwice() {
        val map = mapOf("Hello world" to "سلام دنیا", "Good morning" to "صبح بخیر", "See you later" to "بعداً می‌بینمت")
        val once = LyricsTranslate.apply(englishLrc, map)
        assertTrue(LyricsTranslate.hasTranslation(once))
        assertTrue(LyricsTranslate.linesToTranslate(once).isEmpty())
        val twice = LyricsTranslate.apply(once, map)
        assertEquals(once, twice)
        // Same for plain.
        val plainOnce = LyricsTranslate.apply("Hello world\nGood morning", map)
        assertEquals(plainOnce, LyricsTranslate.apply(plainOnce, map))
        assertTrue(LyricsTranslate.linesToTranslate(plainOnce).isEmpty())
    }

    @Test fun detectAndRemoveLrcTranslations() {
        val map = mapOf("Hello world" to "سلام دنیا", "Good morning" to "صبح بخیر", "See you later" to "بعداً می‌بینمت")
        val bilingual = LyricsTranslate.apply(englishLrc, map)
        assertTrue(LyricsTranslate.hasTranslation(bilingual))
        val restored = LyricsTranslate.remove(bilingual)
        assertFalse(LyricsTranslate.hasTranslation(restored))
        assertFalse(restored.lines().any { LyricsTranslate.isMarker(it) })
        // Original timed lines (and metas) come back; leading metas stay.
        assertTrue(restored.contains("[ar:Ebi]"))
        assertTrue(restored.contains("[00:01.00] Hello world"))
        assertTrue(restored.contains("[00:04.20] Good morning"))
        assertTrue(restored.contains("[00:08.00] See you later"))
        assertFalse(restored.contains("سلام"))
        assertFalse(restored.contains("صبح"))
    }

    @Test fun detectAndRemovePlainTranslations() {
        val bilingual = "Hello world\nسلام دنیا\nGood morning\nصبح بخیر"
        assertTrue(LyricsTranslate.hasTranslation(bilingual))
        assertEquals("Hello world\nGood morning", LyricsTranslate.remove(bilingual))
        assertFalse(LyricsTranslate.hasTranslation("Hello world\nGood morning"))
        assertFalse(LyricsTranslate.hasTranslation("میام از شهر عشق\nپر از تکرار"))
    }

    @Test fun detectsPairsWithoutMarker() {
        val lrc = "[00:01.00] Hello world\n[00:01.00] سلام دنیا\n[00:04.20] Good morning\n[00:04.20] صبح بخیر"
        assertTrue(LyricsTranslate.hasTranslation(lrc))
        assertEquals("[00:01.00] Hello world\n[00:04.20] Good morning", LyricsTranslate.remove(lrc))
    }

    @Test fun multiStampLineContinuationHasNoTimestamp() {
        val src = "[00:01.00][00:30.00] Sing along"
        val out = LyricsTranslate.apply(src, mapOf("Sing along" to "با هم بخوان"))
        val lines = out.lines().filter { it.isNotBlank() && !LyricsTranslate.isMarker(it) }
        assertEquals("[00:01.00][00:30.00] Sing along", lines[0])
        assertEquals("با هم بخوان", lines[1])
        assertNull(LyricsTranslate.splitTimed(lines[1]))
    }

    @Test fun duplicateStampLayoutKeepsTheSamePrefix() {
        val src = "[00:01.00][00:30.00] Sing along"
        val out = LyricsTranslate.apply(src, mapOf("Sing along" to "با هم بخوان"), TranslationLayout.DUPLICATE_STAMP)
        val lines = out.lines().filter { it.isNotBlank() && !LyricsTranslate.isMarker(it) }
        assertEquals("[00:01.00][00:30.00] Sing along", lines[0])
        assertEquals("[00:01.00][00:30.00] با هم بخوان", lines[1])
    }

    @Test fun parseGtxConcatenatesSegments() {
        val body = """[[["سلام دنیا","Hello world",null,null,1],["\nصبح بخیر","\nGood morning",null,null,1]],null,"en"]"""
        assertEquals("سلام دنیا\nصبح بخیر", Translator.parseGtx(body))
    }

    @Test fun translatorBatchesAndMapsLines() {
        Translator.sleeper = { }
        var calls = 0
        Translator.httpGet = { url ->
            calls++
            val q = java.net.URLDecoder.decode(url.substringAfter("&q="), "UTF-8")
            val parts = q.split('\n')
            val segs = parts.mapIndexed { i, line ->
                val tr = when (line) { "Hello" -> "سلام"; "World" -> "دنیا"; else -> "x" }
                val prefix = if (i == 0) "" else "\\" + "n"
                """["$prefix$tr","$prefix$line",null,null,1]"""
            }.joinToString(",")
            val body = """[[$segs],null,"en"]"""
            HttpResponse(200, body.toByteArray(Charsets.UTF_8))
        }
        val result = Translator.translate(listOf("Hello", "World"))
        val ok = result as Translator.Result.Ok
        assertEquals("سلام", ok.map["Hello"])
        assertEquals("دنیا", ok.map["World"])
        assertEquals(1, calls)
    }

    @Test fun translatorSplitsLargeBatches() {
        val many = (1..30).map { "Line $it" }
        val batches = Translator.batchesOf(many, maxChars = 1000, maxLines = 25)
        assertEquals(2, batches.size)
        assertEquals(25, batches[0].size)
        assertEquals(5, batches[1].size)
    }

    @Test fun translatorReportsRateLimit() {
        Translator.sleeper = { }
        Translator.httpGet = { HttpResponse(429, ByteArray(0)) }
        assertEquals(Translator.Result.RateLimited, Translator.translate(listOf("Hello")))
    }

    @Test fun translatorReportsBlocked() {
        Translator.sleeper = { }
        Translator.httpGet = { HttpResponse(403, ByteArray(0)) }
        assertEquals(Translator.Result.Blocked, Translator.translate(listOf("Hello")))
    }

    @Test fun applyLeavesTextUnchangedWhenNoUsableTranslation() {
        val src = "[00:01.00] Hello"
        assertEquals(src, LyricsTranslate.apply(src, emptyMap()))
        assertEquals(src, LyricsTranslate.apply(src, mapOf("Hello" to "Hello")))
        assertEquals(src, LyricsTranslate.apply(src, mapOf("Hello" to "  ")))
    }

    private val map = mapOf(
        "Hello world" to "سلام دنیا",
        "Good morning" to "صبح بخیر",
        "See you later" to "بعداً می‌بینمت",
    )

    @Test fun applyInlinePutsBothOnTheTimedLine() {
        val out = LyricsTranslate.apply(englishLrc, map, TranslationLayout.INLINE)
        assertTrue(out.contains("[00:01.00] Hello world / سلام دنیا"))
        assertTrue(out.contains("[00:04.20] Good morning / صبح بخیر"))
        assertFalse(out.lines().any { it.trim() == "سلام دنیا" })
        assertTrue(LyricsTranslate.hasTranslation(out))
        assertTrue(LyricsTranslate.linesToTranslate(out).isEmpty())
        assertEquals(englishLrc.replace("\r\n","\n").let { LyricsTranslate.remove(out) }.contains("[00:01.00] Hello world"), true)
        val restored = LyricsTranslate.remove(out)
        assertTrue(restored.contains("[00:01.00] Hello world"))
        assertFalse(restored.contains("سلام"))
        assertFalse(restored.contains(" / "))
    }

    @Test fun detectAndRemoveAllThreeLayoutsWithoutMarker() {
        val cont = "[00:01.00] Hello world\nسلام دنیا\n[00:04.20] Good morning\nصبح بخیر"
        val dup = "[00:01.00] Hello world\n[00:01.00] سلام دنیا\n[00:04.20] Good morning\n[00:04.20] صبح بخیر"
        val inline = "[00:01.00] Hello world / سلام دنیا\n[00:04.20] Good morning / صبح بخیر"
        for (src in listOf(cont, dup, inline)) {
            assertTrue("hasTr $src", LyricsTranslate.hasTranslation(src))
            assertTrue(LyricsTranslate.linesToTranslate(src).isEmpty())
            val restored = LyricsTranslate.remove(src)
            assertEquals("[00:01.00] Hello world\n[00:04.20] Good morning", restored)
            assertFalse(LyricsTranslate.hasTranslation(restored))
        }
        val plainInline = "Hello world / سلام دنیا\nGood morning / صبح بخیر"
        assertTrue(LyricsTranslate.hasTranslation(plainInline))
        assertEquals("Hello world\nGood morning", LyricsTranslate.remove(plainInline))
    }

    @Test fun relayoutConvertsBetweenAllThreeAndIsIdempotent() {
        val cont = LyricsTranslate.apply(englishLrc, map, TranslationLayout.CONTINUATION)
        val inline = LyricsTranslate.relayout(cont, TranslationLayout.INLINE)
        val dup = LyricsTranslate.relayout(inline, TranslationLayout.DUPLICATE_STAMP)
        val back = LyricsTranslate.relayout(dup, TranslationLayout.CONTINUATION)
        assertTrue(inline.contains("Hello world / سلام دنیا"))
        assertFalse(inline.lines().any { it.trim() == "سلام دنیا" })
        val dupLines = dup.lines()
        val helloAt = dupLines.indexOfFirst { it.contains("Hello world") && LyricsTranslate.splitTimed(it) != null }
        assertEquals("[00:01.00] سلام دنیا", dupLines[helloAt + 1].trim())
        val backHello = back.lines().indexOfFirst { it.contains("Hello world") && LyricsTranslate.splitTimed(it) != null }
        assertEquals("سلام دنیا", back.lines()[backHello + 1].trim())
        assertNull(LyricsTranslate.splitTimed(back.lines()[backHello + 1]))
        // 1.24 file (duplicate stamps, no need to re-translate) -> continuation
        val from124 = LyricsTranslate.relayout(
            "[ar:Ebi]\n[00:01.00] Hello world\n[00:01.00] سلام دنیا\n[00:04.20] Good morning\n[00:04.20] صبح بخیر",
            TranslationLayout.CONTINUATION,
        )
        assertTrue(from124.contains("[00:01.00] Hello world"))
        assertTrue(from124.contains("\nسلام دنیا\n") || from124.lines().any { it.trim() == "سلام دنیا" })
        assertFalse(from124.contains("[00:01.00] سلام دنیا"))
        assertEquals(from124, LyricsTranslate.relayout(from124, TranslationLayout.CONTINUATION))
        assertFalse(LyricsTranslate.hasTranslation(LyricsTranslate.remove(from124)))
    }

    @Test fun splitInlineRequiresSpacedSeparator() {
        assertEquals("Hello world" to "سلام دنیا", LyricsTranslate.splitInline("Hello world / سلام دنیا"))
        assertEquals("Hello world" to "سلام دنیا", LyricsTranslate.splitInline("Hello world | سلام دنیا"))
        assertNull(LyricsTranslate.splitInline("AC/DC"))
        assertNull(LyricsTranslate.splitInline("Hello world"))
    }

    @Test fun continuationStillCountsAsLrcAndSharesOneSyltEntry() {
        val lrc = "[tr:fa]\n[00:01.00] Hello world\nسلام دنیا\n[00:04.20] Good morning\nصبح بخیر"
        assertTrue(Lyrics.isLrc(lrc))
        val parsed = Lyrics.parseLrc(lrc)
        assertEquals(listOf(1000 to "Hello world\nسلام دنیا", 4200 to "Good morning\nصبح بخیر"), parsed)
        assertEquals("Hello world\nسلام دنیا\nGood morning\nصبح بخیر", Lyrics.lrcToPlain(lrc))
        val bytes = Lyrics.syltBytes(parsed)
        val back = Lyrics.parseSylt(bytes)
        assertEquals(parsed, back)
        assertEquals(2, back.size)
        assertTrue(back[0].second.contains("\n"))
    }

    @Test fun doesNotTranslateTwiceOnAnyLayout() {
        for (layout in TranslationLayout.entries) {
            val once = LyricsTranslate.apply(englishLrc, map, layout)
            assertEquals(once, LyricsTranslate.apply(once, map, layout))
            assertTrue(LyricsTranslate.linesToTranslate(once).isEmpty())
        }
    }
}
