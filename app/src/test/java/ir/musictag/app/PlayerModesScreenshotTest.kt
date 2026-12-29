package ir.musictag.app

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.media3.common.Player
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test

/** Small 320 dp phone in Persian: all five transport controls must fit. */
class PlayerModesScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 640, screenHeight = 1280, xdpi = 320, ydpi = 320,
            density = Density.create(320), softButtons = false,
            locale = "fa", layoutDirection = com.android.resources.LayoutDirection.RTL,
        ),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false,
        useDeviceResolution = true,
    )

    private fun show(name: String, theme: ThemeMode, shuffle: Boolean, repeat: Int) {
        paparazzi.snapshot(name) {
            AppTheme(theme, accent = "teal") {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    NowPlayingContent(
                        title = "Midnight Drive", artist = "Neon Lights", cover = null, preBlurred = null,
                        groups = emptyList(), activeIndex = -1, playing = true,
                        durationMs = 160_000, positionMs = 12_000,
                        onClose = {}, onToggle = {}, onPrevious = {}, onNext = {},
                        onSeek = {}, onSeekAndPlay = {}, insets = WindowInsets(0, 0, 0, 0),
                        animateScroll = false, shuffle = shuffle, repeatMode = repeat,
                    )
                }
            }
        }
    }

    @Test fun modesOff() = show("modes-off", ThemeMode.AMOLED, false, Player.REPEAT_MODE_OFF)
    @Test fun shuffleAndRepeatAll() = show("modes-all", ThemeMode.AMOLED, true, Player.REPEAT_MODE_ALL)
    @Test fun repeatOneLightTheme() = show("modes-one-light", ThemeMode.LIGHT, false, Player.REPEAT_MODE_ONE)
}
