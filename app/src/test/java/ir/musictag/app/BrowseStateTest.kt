package ir.musictag.app

import androidx.lifecycle.SavedStateHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseStateTest {
    private data class S(val id: Long, val name: String, val title: String?, val artist: String?, val missing: Boolean)
    private val songs = listOf(
        S(101, "01 - track.mp3", null, null, true),
        S(202, "Hayedeh - Soghati.mp3", "Soghati", "Hayedeh", false),
        S(303, "Metallica - To Live Is to Die.mp3", "To Live Is to Die", "Metallica", false),
        S(404, "ebi khalij.mp3", null, null, true),
    )
    private fun BrowseState.visibleIds() = songs.filter { matches(it.name, it.title, it.artist, it.missing) }.map { it.id }

    /** What Android does on process death: only the SavedStateHandle contents come back. */
    private fun recreate(h: SavedStateHandle) = SavedStateHandle(h.keys().associateWith { h.get<Any?>(it) })

    @Test
    fun stateSurvivesRecreationAndProcessDeath() {
        val h = SavedStateHandle()
        val a = BrowseState(h)
        a.setQuery("meta")
        a.select(listOf(303L))
        a.setQuery("")
        a.setFilter(BrowseState.FILTER_MISSING)
        a.toggle(404)
        a.setQuery("khal")
        a.openDetail(404)
        a.setSettingsOpen(true)
        a.saveScroll(17, 42)
        assertEquals(listOf(404L), a.visibleIds())

        val b = BrowseState(recreate(h))   // new Activity + new process
        assertEquals("khal", b.query.value)
        assertEquals(BrowseState.FILTER_MISSING, b.filter.value)
        assertEquals(listOf(404L), b.visibleIds())            // filtered list derived from the saved query
        assertEquals(setOf(303L, 404L), b.selected.keys.toSet()) // selection by id, also the hidden 303
        assertEquals(404L, b.detailId.value)
        assertTrue(b.settingsOpen.value)
        assertEquals(17, b.scrollIndex); assertEquals(42, b.scrollOffset)
    }

    @Test
    fun alreadyFixedFilterAndBulkActionsSkipFixed() {
        val st = BrowseState(SavedStateHandle())
        val fixed = setOf(202L, 404L)
        fun vis() = songs.filter { st.matches(it.name, it.title, it.artist, it.missing, it.id in fixed) }
        st.setFilter(BrowseState.FILTER_FIXED)
        assertEquals(listOf(202L, 404L), vis().map { it.id })
        assertEquals(listOf(202L, 404L), st.bulkTargets(vis(), { it.id }, { it in fixed }, forSelectAll = true).map { it.id })
        assertEquals(emptyList<Long>(), st.bulkTargets(vis(), { it.id }, { it in fixed }, forSelectAll = false).map { it.id })
        st.setFilter(BrowseState.FILTER_ALL)
        assertEquals(listOf(101L, 303L), st.bulkTargets(vis(), { it.id }, { it in fixed }, forSelectAll = true).map { it.id })
        assertEquals(listOf(101L, 303L), st.bulkTargets(vis(), { it.id }, { it in fixed }, forSelectAll = false).map { it.id })
        st.setFilter(BrowseState.FILTER_MISSING)
        assertEquals(listOf(101L), st.bulkTargets(vis(), { it.id }, { it in fixed }, forSelectAll = false).map { it.id })
    }

    @Test
    fun selectionIsIndependentOfFilter() {
        val st = BrowseState(SavedStateHandle())
        st.select(listOf(202L, 303L))
        st.setQuery("hayedeh")
        assertEquals(listOf(202L), st.visibleIds())
        // "Select all" on the filtered view only touches visible songs.
        st.deselect(songs.filter { st.matches(it.name, it.title, it.artist, it.missing) }.map { it.id })
        assertFalse(st.isSelected(202)); assertTrue(st.isSelected(303))
        st.setQuery("")
        assertEquals(songs.map { it.id }, st.visibleIds())
        assertTrue(st.isSelected(303))
        st.retainSelection(setOf(101L, 202L))   // 303 was deleted from the phone
        assertFalse(st.isSelected(303))
        assertEquals(0, BrowseState(recreate(SavedStateHandle().also { BrowseState(it).apply { select(listOf(1L)); clearSelection() } })).selected.size)
    }

    @Test
    fun probablyFixedIsOnlyABadgeUntilConfirmed() {
        val h = SavedStateHandle()
        val st = BrowseState(h)
        val probable = mutableSetOf(202L, 303L)
        val fixed = mutableSetOf<Long>()
        fun vis() = songs.filter { st.matches(it.name, it.title, it.artist, it.missing, it.id in fixed, it.id in probable) }
        // "All": probable songs are still targets of Select all / Fix all.
        assertEquals(listOf(101L, 202L, 303L, 404L), st.bulkTargets(vis(), { it.id }, { it in fixed }, forSelectAll = false).map { it.id })
        st.setFilter(BrowseState.FILTER_PROBABLE)
        assertEquals(listOf(202L, 303L), vis().map { it.id })
        st.setTraceOpen(true)
        val again = BrowseState(recreate(h))
        assertEquals(BrowseState.FILTER_PROBABLE, again.filter.value)
        assertTrue(again.traceOpen.value)
        // Confirmed (marker written): now fixed, leaves the probable view and is skipped by Fix all.
        fixed.add(303L)
        assertEquals(listOf(202L), vis().map { it.id })
        st.setFilter(BrowseState.FILTER_ALL)
        assertEquals(listOf(101L, 202L, 404L), st.bulkTargets(vis(), { it.id }, { it in fixed }, forSelectAll = false).map { it.id })
    }

    @Test
    fun rejectedSongsAreSkippedByBulkSelectAndHaveTheirOwnFilter() {
        val st = BrowseState(SavedStateHandle())
        val rejected = setOf(101L, 404L)
        fun vis() = songs.filter { st.matches(it.name, it.title, it.artist, it.missing, rejected = it.id in rejected) }
        // Still listed in All / Missing, but Select all and Fix all skip them.
        assertEquals(listOf(101L, 202L, 303L, 404L), vis().map { it.id })
        assertEquals(listOf(202L, 303L), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = true, isRejected = { it in rejected }).map { it.id })
        assertEquals(listOf(202L, 303L), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = false, isRejected = { it in rejected }).map { it.id })
        st.setFilter(BrowseState.FILTER_MISSING)
        assertEquals(listOf(101L, 404L), vis().map { it.id })
        assertEquals(emptyList<Long>(), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = true, isRejected = { it in rejected }).map { it.id })
        st.setFilter(BrowseState.FILTER_REJECTED)
        assertEquals(listOf(101L, 404L), vis().map { it.id })
        assertEquals(emptyList<Long>(), st.bulkTargets(vis(), { it.id }, { false }, forSelectAll = true, isRejected = { it in rejected }).map { it.id })
        // Manual tap still selects a rejected song.
        st.toggle(101)
        assertTrue(st.isSelected(101))
    }
}
