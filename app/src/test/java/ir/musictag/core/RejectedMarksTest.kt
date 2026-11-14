package ir.musictag.core

import ir.musictag.app.RejectedLogic
import ir.musictag.app.RejectedRec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RejectedMarksTest {
    private fun rec(id: Long, path: String? = "/music/$id.mp3", size: Long = 1000L, dm: Long = 10L) =
        RejectedRec(id, dm, path, size)
    private fun item(id: Long, path: String? = "/music/$id.mp3", size: Long = 1000L, dm: Long = 10L) =
        RejectedLogic.Item(id, path, size, dm)

    @Test fun hasByIdEvenWithoutPath() {
        val marks = mapOf(101L to rec(101, path = null, size = 0))
        assertTrue(RejectedLogic.has(marks, 101))
        assertFalse(RejectedLogic.has(marks, 202))
    }

    @Test fun hasByPathAndSizeWhenIdChanged() {
        val marks = mapOf(101L to rec(101, "/music/a.mp3", 2222))
        assertTrue(RejectedLogic.has(marks, 999L, "/music/a.mp3", 2222))
        assertFalse(RejectedLogic.has(marks, 999L, "/music/a.mp3", 2223))
        assertFalse(RejectedLogic.has(marks, 999L, "/music/other.mp3", 2222))
        assertFalse(RejectedLogic.has(marks, 999L, null, 2222))
    }

    @Test fun pruneDropsSongsThatAreGone() {
        val marks = mapOf(101L to rec(101), 202L to rec(202))
        val out = RejectedLogic.prune(marks, listOf(item(202)))
        assertEquals(setOf(202L), out.keys)
        assertEquals("/music/202.mp3", out[202]!!.path)
    }

    @Test fun pruneRematchesNewMediaStoreId() {
        val marks = mapOf(101L to rec(101, "/music/a.mp3", 2222, dm = 5))
        val out = RejectedLogic.prune(marks, listOf(item(909, "/music/a.mp3", 2222, dm = 50)))
        assertEquals(setOf(909L), out.keys)
        assertEquals(RejectedRec(909, 50, "/music/a.mp3", 2222), out[909])
    }

    @Test fun pruneKeepsSameIdAndRefreshesMetadata() {
        val marks = mapOf(101L to rec(101, "/old/a.mp3", 2222, dm = 5))
        val out = RejectedLogic.prune(marks, listOf(item(101, "/new/a.mp3", 2222, dm = 99)))
        assertEquals(RejectedRec(101, 99, "/new/a.mp3", 2222), out[101])
    }

    @Test fun pruneDoesNotRematchDifferentSize() {
        val marks = mapOf(101L to rec(101, "/music/a.mp3", 2222))
        val out = RejectedLogic.prune(marks, listOf(item(909, "/music/a.mp3", 9999)))
        assertTrue(out.isEmpty())
    }

    @Test fun jsonRoundTrip() {
        val rec = rec(7, "/sdcard/x.flac", 12345, 888)
        val back = RejectedRec.parse(7, rec.toJson())
        assertEquals(rec, back)
        assertEquals(RejectedRec(8, 0, null, 0), RejectedRec.parse(8, """{"dateModified":0,"path":"","size":0}"""))
        assertEquals(null, RejectedRec.parse(1, "not-json"))
    }
}
