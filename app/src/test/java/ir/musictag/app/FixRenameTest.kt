package ir.musictag.app

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FixRenameTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun item(id: Int, name: String = "old$id.mp3") =
        MediaItem.Builder().setMediaId(id.toString()).setUri("file:///music/$name").build()

    private fun uris(p: Player) = (0 until p.mediaItemCount).map { p.getMediaItemAt(it).localConfiguration!!.uri.toString() }

    private fun song(id: Long, name: String) = Song(id, Uri.parse("content://media/external/audio/media/$id"),
        name, "Title", "Artist", null, 1000, 10, "/music/$name", "audio/mpeg")

    @Test fun renameSettingDefaultsOnAndPersists() {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("rename_on_fix").commit()
        assertTrue(Settings(ctx).renameOnFix)
        Settings(ctx).renameOnFix = false
        assertFalse(Settings(ctx).renameOnFix)
        Settings(ctx).renameOnFix = true
        assertTrue(Settings(ctx).renameOnFix)
    }

    @Test fun renamingCurrentAndOtherQueuedSongsKeepsPlaybackState() {
        val p = ExoPlayer.Builder(ctx).build()
        try {
            p.setMediaItems(listOf(item(1), item(2), item(3), item(2)), 1, 12_000)
            p.shuffleModeEnabled = true
            p.repeatMode = Player.REPEAT_MODE_ALL

            QueueSwap.renamed(p, 3, item(3, "Artist - Three.mp3"))
            assertEquals("/music/Artist - Three.mp3", p.getMediaItemAt(2).localConfiguration!!.uri.path)
            assertEquals(12_000, p.currentPosition)

            QueueSwap.renamed(p, 2, item(2, "ابی - آهنگ.mp3"))
            assertEquals(listOf("1", "2", "3", "2"), (0 until p.mediaItemCount).map { p.getMediaItemAt(it).mediaId })
            assertEquals("/music/old1.mp3", p.getMediaItemAt(0).localConfiguration!!.uri.path)
            assertEquals("/music/ابی - آهنگ.mp3", p.getMediaItemAt(1).localConfiguration!!.uri.path)
            assertEquals("/music/ابی - آهنگ.mp3", p.getMediaItemAt(3).localConfiguration!!.uri.path)
            assertEquals(1, p.currentMediaItemIndex)
            assertEquals(12_000, p.currentPosition)
            assertTrue(p.shuffleModeEnabled)
            assertEquals(Player.REPEAT_MODE_ALL, p.repeatMode)
        } finally { p.release() }
    }

    @Test fun currentSnapshotAndStableContentUriAreNotInterrupted() {
        val p = ExoPlayer.Builder(ctx).build()
        try {
            p.setMediaItems(listOf(item(1, "snapshot.mp3"), item(2)), 0, 5000)
            p.repeatMode = Player.REPEAT_MODE_ONE
            QueueSwap.renamed(p, 1, item(1, "new.mp3"), keepCurrentSnapshot = true)
            assertEquals("/music/snapshot.mp3", p.getMediaItemAt(0).localConfiguration!!.uri.path)
            val current = p.getMediaItemAt(0)
            QueueSwap.renamed(p, 1, item(1, "snapshot.mp3"))
            assertSame(current, p.getMediaItemAt(0))
            assertEquals(5000, p.currentPosition)
            assertEquals(Player.REPEAT_MODE_ONE, p.repeatMode)
            assertFalse(p.shuffleModeEnabled)
        } finally { p.release() }
    }

    @Test fun playbackQueueAndCurrentSongGetRenamedPaths() {
        val a = song(1, "a.mp3"); val b = song(2, "b.mp3"); val c = song(3, "c.mp3")
        try {
            Playback.queue.value = listOf(a, b, c)
            Playback.current.value = b
            Playback.shuffle.value = true
            Playback.repeatMode.value = Player.REPEAT_MODE_ONE
            val b2 = b.copy(displayName = "Artist - B.mp3", path = "/music/Artist - B.mp3")
            val c2 = c.copy(displayName = "Artist - C.mp3", path = "/music/Artist - C.mp3")
            Playback.onRenamed(b, b2)
            Playback.onRenamed(c, c2)
            assertEquals(listOf(a, b2, c2), Playback.queue.value)
            assertEquals(b2, Playback.current.value)
            assertTrue(Playback.shuffle.value)
            assertEquals(Player.REPEAT_MODE_ONE, Playback.repeatMode.value)
        } finally {
            Playback.queue.value = emptyList()
            Playback.current.value = null
            Playback.shuffle.value = false
            Playback.repeatMode.value = Player.REPEAT_MODE_OFF
        }
    }
}
