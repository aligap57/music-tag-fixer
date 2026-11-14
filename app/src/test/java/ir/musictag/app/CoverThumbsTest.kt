package ir.musictag.app

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class CoverThumbsTest {
    private fun song(path: String?, modified: Long, size: Long = 1000L, id: Long = 1, uri: String = "content://media/1") = Song(
        id = id,
        uri = Uri.parse(uri),
        displayName = "track.mp3",
        title = "Title",
        artist = "Artist",
        album = "Album",
        durationMs = 180_000,
        sizeBytes = size,
        path = path,
        mime = "audio/mpeg",
        dateModified = modified,
    )

    @Test
    fun keyChangesWhenFileIsModified() {
        val a = song("/sdcard/Music/a.mp3", 100)
        val b = song("/sdcard/Music/a.mp3", 200)
        assertNotEquals(CoverThumbs.key(a), CoverThumbs.key(b))
        assertEquals(CoverThumbs.key(a), CoverThumbs.key(song("/sdcard/Music/a.mp3", 100)))
    }

    @Test
    fun keyUsesUriWhenPathIsMissing() {
        val a = song(null, 1, uri = "content://media/11")
        val b = song(null, 1, uri = "content://media/22")
        assertNotEquals(CoverThumbs.key(a), CoverThumbs.key(b))
        assertEquals(CoverThumbs.key(a), CoverThumbs.key(song(null, 1, uri = "content://media/11")))
    }

    @Test
    fun keyChangesWhenSizeChanges() {
        val a = song("/sdcard/Music/a.mp3", 100, size = 10)
        val b = song("/sdcard/Music/a.mp3", 100, size = 20)
        assertNotEquals(CoverThumbs.key(a), CoverThumbs.key(b))
    }
}
