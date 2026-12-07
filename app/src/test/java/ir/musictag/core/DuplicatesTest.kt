package ir.musictag.core

import org.junit.Assert.assertEquals
import org.junit.Test

class DuplicatesTest {
    private fun i(id: Long, t: String?, a: String?, ms: Long, f: String = "$id.mp3", size: Long = -1) = Duplicates.Item(id, t, a, ms, f, size)

    @Test fun sameTitleArtistWithinTolerance() {
        val g = Duplicates.find(listOf(i(1, "Gole Yakh", "Kourosh Yaghmaei", 241_000), i(2, "gole yakh", "KOUROSH YAGHMAEI", 242_500),
            i(3, "Gole Yakh", "Kourosh Yaghmaei", 300_000), i(4, "Other", "X", 241_000)))
        assertEquals(1, g.size)
        assertEquals(setOf(1L, 2L), g[0].map { it.id }.toSet())
    }

    @Test fun durationOutsideToleranceSplits() {
        assertEquals(0, Duplicates.find(listOf(i(1, "A", "B", 100_000), i(2, "A", "B", 102_001))).size)
        assertEquals(1, Duplicates.find(listOf(i(1, "A", "B", 100_000), i(2, "A", "B", 102_000))).size)
    }

    @Test fun persianNormalization() {
        // Arabic yeh / kaf and diacritics fold together.
        val g = Duplicates.find(listOf(i(1, "گل یخ", "ابی", 200_000), i(2, "گل يخ", "ابي", 201_000)))
        assertEquals(1, g.size)
    }

    @Test fun adsAndNoiseIgnored() {
        val g = Duplicates.find(listOf(i(1, "Song [ PapilMusic.ir ]", "Artist", 200_000), i(2, "Song (Official Audio)", "Artist", 200_500),
            i(3, "Song", "Artist feat. Someone", 199_000)), AdStripper())
        assertEquals(1, g.size); assertEquals(3, g[0].size)
    }

    @Test fun liveIsNotTheStudioVersion() {
        assertEquals(0, Duplicates.find(listOf(i(1, "Song", "A", 200_000), i(2, "Song (Live)", "A", 200_000))).size)
    }

    @Test fun fileNameFallback() {
        val g = Duplicates.find(listOf(i(1, null, null, 100_000, "01 - My Song.mp3"), i(2, "", null, 100_000, "My Song.mp3")))
        assertEquals(1, g.size)
    }

    @Test fun exactHash() {
        val items = listOf(i(1, "a", "b", 1, size = 10), i(2, "c", "d", 1, size = 10), i(3, "e", "f", 1, size = 11), i(4, "g", "h", 1, size = 10))
        val hashes = mapOf(1L to "x", 2L to "x", 4L to "y")
        val calls = ArrayList<Long>()
        val g = Duplicates.exact(items) { calls.add(it.id); hashes[it.id] }
        assertEquals(1, g.size); assertEquals(setOf(1L, 2L), g[0].map { it.id }.toSet())
        assertEquals(false, 3L in calls) // unique size: never hashed
    }
}
