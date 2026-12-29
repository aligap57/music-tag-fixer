package ir.musictag.app

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerModesTest {
    private lateinit var p: ExoPlayer

    private fun item(i: Int, path: String = "/x/$i.mp3") =
        MediaItem.Builder().setMediaId("s$i").setUri("file://$path").build()

    @Before fun setup() {
        p = ExoPlayer.Builder(ApplicationProvider.getApplicationContext()).build()
        p.setMediaItems((0 until 6).map { item(it) }, 2, 5_000)
    }

    @After fun tearDown() {
        p.release()
        Playback.shuffle.value = false
        Playback.repeatMode.value = Player.REPEAT_MODE_OFF
    }

    @Test fun shuffleTogglesWithoutChangingOrRestartingCurrentSong() {
        assertFalse(p.shuffleModeEnabled)
        assertEquals(3, p.currentTimeline.getNextWindowIndex(2, p.repeatMode, p.shuffleModeEnabled))
        assertEquals(1, p.currentTimeline.getPreviousWindowIndex(2, p.repeatMode, p.shuffleModeEnabled))

        assertTrue(PlaybackModes.toggleShuffle(p))
        assertTrue(p.shuffleModeEnabled)
        assertEquals(2, p.currentMediaItemIndex)
        assertEquals(5_000, p.currentPosition)

        val t = p.currentTimeline
        val order = mutableListOf<Int>()
        var i = t.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET && order.size <= 6) {
            order.add(i)
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        assertEquals((0 until 6).toSet(), order.toSet())
        assertEquals(6, order.size)

        val next = t.getNextWindowIndex(2, Player.REPEAT_MODE_OFF, true)
        assertEquals(next, p.nextMediaItemIndex)
        if (next != C.INDEX_UNSET) {
            p.seekToNextMediaItem()
            assertEquals(next, p.currentMediaItemIndex)
            p.seekToPreviousMediaItem()
            assertEquals(2, p.currentMediaItemIndex)
        }
        p.seekTo(2, 5_000)

        assertFalse(PlaybackModes.toggleShuffle(p))
        assertFalse(p.shuffleModeEnabled)
        assertEquals(2, p.currentMediaItemIndex)
        assertEquals(3, p.nextMediaItemIndex)
        assertEquals(1, p.previousMediaItemIndex)
        assertEquals((0 until 6).map { "s$it" }, (0 until 6).map { p.getMediaItemAt(it).mediaId })
    }

    @Test fun repeatCyclesOffAllOneAndControlsTimeline() {
        assertEquals(Player.REPEAT_MODE_OFF, p.repeatMode)
        p.seekTo(5, 0)
        assertEquals(C.INDEX_UNSET, p.currentTimeline.getNextWindowIndex(5, p.repeatMode, false))
        assertEquals(C.INDEX_UNSET, p.currentTimeline.getPreviousWindowIndex(0, p.repeatMode, false))

        assertEquals(Player.REPEAT_MODE_ALL, PlaybackModes.cycleRepeat(p))
        assertEquals(Player.REPEAT_MODE_ALL, p.repeatMode)
        assertEquals(0, p.currentTimeline.getNextWindowIndex(5, p.repeatMode, false))
        assertEquals(5, p.currentTimeline.getPreviousWindowIndex(0, p.repeatMode, false))
        p.seekToNextMediaItem()
        assertEquals(0, p.currentMediaItemIndex)

        assertEquals(Player.REPEAT_MODE_ONE, PlaybackModes.cycleRepeat(p))
        assertEquals(Player.REPEAT_MODE_ONE, p.repeatMode)
        assertEquals(0, p.currentTimeline.getNextWindowIndex(0, p.repeatMode, false))
        assertEquals(0, p.currentTimeline.getNextWindowIndex(0, p.repeatMode, true))

        assertEquals(Player.REPEAT_MODE_OFF, PlaybackModes.cycleRepeat(p))
        assertEquals(Player.REPEAT_MODE_OFF, p.repeatMode)
        assertEquals(2, p.currentTimeline.getNextWindowIndex(1, p.repeatMode, false))
    }

    @Test fun fileWritesPreserveEveryShuffleAndRepeatCombination() {
        for (shuffle in listOf(false, true)) {
            for (repeat in listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL, Player.REPEAT_MODE_ONE)) {
                p.seekTo(2, 5_000)
                if (p.shuffleModeEnabled != shuffle) PlaybackModes.toggleShuffle(p)
                while (p.repeatMode != repeat) PlaybackModes.cycleRepeat(p)

                QueueSwap.replaceCurrent(p, item(2, "/cache/snapshot.mp3"), 5_000)
                assertEquals(shuffle, p.shuffleModeEnabled)
                assertEquals(repeat, p.repeatMode)

                // The user changes modes while the file is being written: keep the newest choice.
                PlaybackModes.toggleShuffle(p)
                PlaybackModes.cycleRepeat(p)
                val changedShuffle = p.shuffleModeEnabled
                val changedRepeat = p.repeatMode

                QueueSwap.replaceCurrent(p, item(2), 5_000)
                QueueSwap.restoreAt(p, 0, item(0))
                assertEquals(changedShuffle, p.shuffleModeEnabled)
                assertEquals(changedRepeat, p.repeatMode)
                assertEquals(2, p.currentMediaItemIndex)
                assertEquals(6, p.mediaItemCount)
            }
        }
    }

    @Test fun persianAndEnglishDescribeEveryMode() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        fun text(lang: String, id: Int): String {
            val cfg = android.content.res.Configuration(ctx.resources.configuration)
            cfg.setLocale(java.util.Locale(lang))
            return ctx.createConfigurationContext(cfg).getString(id)
        }
        val ids = listOf(R.string.player_shuffle_on, R.string.player_shuffle_off,
            R.string.player_repeat_off, R.string.player_repeat_all, R.string.player_repeat_one)
        assertEquals(listOf("Shuffle on", "Shuffle off", "Repeat off", "Repeat all", "Repeat this song"),
            ids.map { text("en", it) })
        assertEquals(listOf("پخش تصادفی روشن", "پخش تصادفی خاموش", "بدون تکرار", "تکرار همه", "تکرار همین آهنگ"),
            ids.map { text("fa", it) })
    }
}
