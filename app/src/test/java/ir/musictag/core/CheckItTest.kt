package ir.musictag.core

import ir.musictag.app.BrowseState
import ir.musictag.app.CheckItLogic
import ir.musictag.app.CheckItRec
import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckItTest {
    private val m15 = LongFilePolicy.CHECK_IT_AFTER_MS
    private val m12 = LongFilePolicy.LONG_SAMPLE_MIN_MS

    @Test fun longerThan15MinutesNeedsCheckIt() {
        assertFalse(LongFilePolicy.needsCheckIt(m15 - 1))
        assertFalse(LongFilePolicy.needsCheckIt(m15)) // exactly 15:00 stays in the 12–15 min path
        assertTrue(LongFilePolicy.needsCheckIt(m15 + 1))
        assertTrue(LongFilePolicy.needsCheckIt(16 * 60 * 1000L))
        assertTrue(LongFilePolicy.needsCheckIt(20 * 60 * 1000L))
        assertFalse(LongFilePolicy.needsCheckIt(m15 + 1, fullScan = true))
        assertFalse(LongFilePolicy.needsCheckIt(m15 + 1, anyway = true))
        assertFalse(LongFilePolicy.needsCheckIt(m15 + 1, fullScan = true, anyway = true))
        assertFalse(LongFilePolicy.needsCheckIt(0))
        assertFalse(LongFilePolicy.needsCheckIt(3 * 60 * 1000L))
    }

    @Test fun twelveToFifteenMinutesKeepLongFileSampling() {
        assertFalse(LongFilePolicy.useLongFileSampling(m12 - 1))
        assertTrue(LongFilePolicy.useLongFileSampling(m12))
        assertTrue(LongFilePolicy.useLongFileSampling(13 * 60 * 1000L))
        assertTrue(LongFilePolicy.useLongFileSampling(m15))
        assertFalse(LongFilePolicy.useLongFileSampling(m15 + 1))
        assertFalse(LongFilePolicy.useLongFileSampling(m12, fullScan = true))
        assertFalse(LongFilePolicy.useLongFileSampling(m12, anyway = true))
        // "Fix anyway" on a >15 min file uses normal sampling, not the 2-sample podcast guard.
        assertFalse(LongFilePolicy.useLongFileSampling(m15 + 1, anyway = true))
    }

    @Test fun markMatchesByIdOrPathAndSize() {
        val marks = mapOf(101L to CheckItRec(101, 10, "/music/Bagh.mp3", 2222))
        assertTrue(CheckItLogic.has(marks, 101))
        assertTrue(CheckItLogic.has(marks, 999L, "/music/Bagh.mp3", 2222))
        assertFalse(CheckItLogic.has(marks, 999L, "/music/Bagh.mp3", 1))
        val gone = CheckItLogic.prune(marks, emptyList())
        assertTrue(gone.isEmpty())
        val moved = CheckItLogic.prune(marks, listOf(CheckItLogic.Item(909, "/music/Bagh.mp3", 2222, 50)))
        assertEquals(setOf(909L), moved.keys)
        assertEquals(CheckItRec(909, 50, "/music/Bagh.mp3", 2222), moved[909])
    }

    @Test fun jsonRoundTrip() {
        val rec = CheckItRec(7, 888, "/sdcard/x.mp3", 12345)
        assertEquals(rec, CheckItRec.parse(7, rec.toJson()))
        assertEquals(null, CheckItRec.parse(1, "not-json"))
    }

    @Test fun checkItFilterAllowsBulkSelectUnlikeOtherFilters() {
        data class S(val id: Long, val name: String, val missing: Boolean)
        val songs = listOf(S(101, "a.mp3", true), S(202, "b.mp3", false), S(303, "c.mp3", true))
        val checkIt = setOf(101L, 303L)
        val st = BrowseState(SavedStateHandle())
        fun vis() = songs.filter { st.matches(it.name, null, null, it.missing, checkIt = it.id in checkIt) }
        // All / Missing: visible, but Select all / Fix all skip them (same as rejected).
        assertEquals(listOf(101L, 202L, 303L), vis().map { it.id })
        assertEquals(listOf(202L), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = true,
            isCheckIt = { it in checkIt }).map { it.id })
        st.setFilter(BrowseState.FILTER_MISSING)
        assertEquals(emptyList<Long>(), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = false,
            isCheckIt = { it in checkIt }).map { it.id })
        // In the Check it tab the user can select them and Fix anyway / full-scan explicitly.
        st.setFilter(BrowseState.FILTER_CHECK_IT)
        assertEquals(listOf(101L, 303L), vis().map { it.id })
        assertEquals(listOf(101L, 303L), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = true,
            isCheckIt = { it in checkIt }).map { it.id })
        assertEquals(listOf(101L, 303L), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = false,
            isCheckIt = { it in checkIt }).map { it.id })
        st.toggle(101)
        assertTrue(st.isSelected(101))
    }
}
