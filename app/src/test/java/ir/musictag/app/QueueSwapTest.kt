package ir.musictag.app

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 1.53: a file write (lyrics / sync offset / Fix / translation / tag edit) must keep the playlist. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueSwapTest {
    private fun item(id: String, path: String = "/x/$id.mp3") =
        MediaItem.Builder().setMediaId(id).setUri("file://$path").build()

    @Test fun replacingCurrentKeepsQueueIndexShuffleRepeat() {
        val p = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        try {
            p.setMediaItems((0 until 5).map { item("s$it") }, 2, 0)
            p.shuffleModeEnabled = true
            p.repeatMode = Player.REPEAT_MODE_ALL
            // write starts: current song plays from a private snapshot
            val idx = QueueSwap.replaceCurrent(p, item("s2", "/cache/play-snap.mp3"), 12_000)
            assertEquals(2, idx)
            assertEquals(5, p.mediaItemCount)
            assertEquals(2, p.currentMediaItemIndex)
            assertEquals("s2", p.currentMediaItem!!.mediaId)
            assertEquals(true, p.shuffleModeEnabled)
            assertEquals(Player.REPEAT_MODE_ALL, p.repeatMode)
            assertEquals(listOf("s0", "s1", "s2", "s3", "s4"), (0 until 5).map { p.getMediaItemAt(it).mediaId })
            // write ends (paused path): back to the real file, still the same queue
            QueueSwap.replaceCurrent(p, item("s2"), 12_000)
            assertEquals(5, p.mediaItemCount)
            assertEquals("file:///x/s2.mp3", p.getMediaItemAt(2).localConfiguration!!.uri.toString())
            // next still works
            p.seekTo(3, 0)
            assertEquals("s3", p.currentMediaItem!!.mediaId)
        } finally { p.release() }
    }

    @Test fun snapshotEntryIsRestoredAfterMovingOn() {
        val p = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        try {
            p.setMediaItems((0 until 3).map { item("s$it") }, 0, 0)
            QueueSwap.replaceCurrent(p, item("s0", "/cache/play-snap.mp3"), 0)
            p.seekTo(1, 0)
            QueueSwap.restoreAt(p, 0, item("s0"))
            assertEquals("file:///x/s0.mp3", p.getMediaItemAt(0).localConfiguration!!.uri.toString())
            assertEquals(3, p.mediaItemCount)
            assertEquals(1, p.currentMediaItemIndex)
            // wrong id at index -> untouched
            QueueSwap.restoreAt(p, 2, item("zz"))
            assertEquals("s2", p.getMediaItemAt(2).mediaId)
        } finally { p.release() }
    }
}
