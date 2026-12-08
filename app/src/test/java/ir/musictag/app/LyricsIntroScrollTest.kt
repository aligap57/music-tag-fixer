package ir.musictag.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.unit.dp
import ir.musictag.core.LyricLineGroup
import ir.musictag.core.PlaybackLyrics
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 1.52: synced lyrics at position 0 (before the first timestamp) must show line 0 centred, fully visible. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "night")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LyricsIntroScrollTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val lrc = (0 until 12).joinToString("\n") { i ->
        "[00:%02d.00] Line number ${i + 1}\nترجمه خط ${i + 1}".format(10 + i * 5)
    }

    @Test fun introShowsFirstLineCentredAndSeekBackToZeroRecentres() {
        val groups: List<LyricLineGroup> = PlaybackLyrics.groupsFromText(lrc)
        val position = mutableLongStateOf(0L)
        val offset = mutableStateOf(0)
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
        sc.onActivity { it.setContent {
            val active = PlaybackLyrics.indexAt(groups, position.longValue, offset.value)
            val center = PlaybackLyrics.centerIndex(groups, position.longValue, offset.value)
            AppTheme(ThemeMode.AMOLED) {
                Box(Modifier.fillMaxSize()) {
                    NowPlayingContent(
                        title = "T", artist = "A", cover = null, preBlurred = null,
                        groups = groups, activeIndex = active, centerIndex = center,
                        playing = true, durationMs = 200_000L, positionMs = position.longValue,
                        onClose = {}, onToggle = {}, onPrevious = {}, onNext = {}, onSeek = {}, onSeekAndPlay = {},
                        animateScroll = true, lyricsOffsetMs = offset.value,
                    )
                }
            }
        } }
        rule.mainClock.advanceTimeBy(3_000)
        rule.waitForIdle()

        fun check(label: String) {
            val first = rule.onNodeWithText("Line number 1", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val tr = rule.onNodeWithText("ترجمه خط 1", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val timing = rule.onNodeWithText(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>().getString(R.string.lyrics_offset_label)).getUnclippedBoundsInRoot()
            val rootH = with(rule.density) { rule.onRoot().fetchSemanticsNode().size.height.toDp() }
            println("$label first=$first tr=$tr timing=$timing rootH=$rootH")
            assertTrue("$label: first line clipped at top (${first.top} <= timing ${timing.bottom})", first.top > timing.bottom)
            assertTrue("$label: translation clipped at bottom", tr.bottom < rootH)
            // centred in the lyrics area (between the timing row and the player card): the block's centre is well below the top
            val blockCentre = (first.top + tr.bottom) / 2
            val areaTop = timing.bottom
            assertTrue("$label: block centre $blockCentre vs area top $areaTop", blockCentre > areaTop + (rootH - areaTop) * 0.2f)
        }
        check("intro")

        // jump into the song, then seek back to 0
        position.longValue = 40_000L
        rule.mainClock.advanceTimeBy(3_000); rule.waitForIdle()
        position.longValue = 0L
        rule.mainClock.advanceTimeBy(3_000); rule.waitForIdle()
        check("seek-back-to-0")

        // offset change then reset ("Save" resets the offset to 0)
        offset.value = 2_000
        rule.mainClock.advanceTimeBy(3_000); rule.waitForIdle()
        offset.value = 0
        rule.mainClock.advanceTimeBy(3_000); rule.waitForIdle()
        check("offset-reset")
        }
    }
}
