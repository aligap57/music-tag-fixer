package ir.musictag.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import ir.musictag.core.LyricLineGroup
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Renders the real [NowPlayingContent] at a 1080×2400 (411×914 dp) phone size
 * with status / navigation-bar insets, mid-song on a long lyrics list.
 */
class NowPlayingScreenshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080,
            screenHeight = 2400,
            xdpi = 420,
            ydpi = 420,
            density = Density.create(420),
            softButtons = false,
        ),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false,
        maxPercentDifference = 1.0,
        useDeviceResolution = true,
    )

    @Test
    fun amoledPlayingMidSong() {
        paparazzi.snapshot("amoled-playing") {
            Frame(ThemeMode.DARK)
        }
        export("amoled-playing", "preview-1.33-amoled-playing.png")
    }

    @Test
    fun whiteThemePlayingMidSong() {
        paparazzi.snapshot("white-playing") {
            Frame(ThemeMode.LIGHT)
        }
        export("white-playing", "preview-1.33-white-playing.png")
    }

    @Test
    fun amoledPausedMidSong() {
        paparazzi.snapshot("amoled-paused") {
            Frame(ThemeMode.DARK, playing = false)
        }
        export("amoled-paused", "preview-1.33-amoled-paused.png")
    }

    @Test
    fun amoledIntroBeforeFirstLine() {
        paparazzi.snapshot("amoled-intro") {
            Frame(
                ThemeMode.DARK,
                playing = true,
                groups = introLyrics(),
                activeIndex = -1,
                centerIndex = 0,
                positionMs = 2_000L,
            )
        }
        export("amoled-intro", "preview-1.33-amoled-intro.png")
    }

    @Test
    fun amoledUnsyncedPlainLyrics() {
        paparazzi.snapshot("amoled-unsynced") {
            Frame(
                ThemeMode.DARK,
                playing = true,
                groups = unsyncedLyrics(),
                activeIndex = -1,
                centerIndex = -1,
                positionMs = 45_000L,
            )
        }
        export("amoled-unsynced", "preview-1.34-unsynced.png")
    }

    @Test
    fun amoledMiniPlayerWithPrevious() {
        paparazzi.snapshot("amoled-mini-player") {
            MiniPlayerFrame(ThemeMode.DARK, playing = true)
        }
        export("amoled-mini-player", "preview-1.34-mini-player.png")
    }

    @Test
    fun amoledPlayingWithOffset() {
        paparazzi.snapshot("amoled-offset") {
            Frame(ThemeMode.DARK, lyricsOffsetMs = 500)
        }
        export("amoled-offset", "preview-1.35-offset.png")
    }

    @Composable
    private fun Frame(
        mode: ThemeMode,
        playing: Boolean = true,
        groups: List<ir.musictag.core.LyricLineGroup> = midSongLyrics(),
        activeIndex: Int = ACTIVE,
        centerIndex: Int = activeIndex.coerceAtLeast(0),
        positionMs: Long = 72_000L,
        lyricsOffsetMs: Int = 0,
    ) {
        val status = 36.dp
        val nav = 48.dp
        val insets = WindowInsets(0.dp, status, 0.dp, nav)
        AppTheme(mode) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                NowPlayingContent(
                    title = "Whiskey In the Jar",
                    artist = "Metallica",
                    cover = sampleCover(),
                    preBlurred = null,
                    groups = groups,
                    activeIndex = activeIndex,
                    centerIndex = centerIndex,
                    playing = playing,
                    positionMs = positionMs,
                    durationMs = 160_000L,
                    onClose = {},
                    onToggle = {},
                    onPrevious = {},
                    onNext = {},
                    onSeek = {},
                    onSeekAndPlay = {},
                    insets = insets,
                    animateScroll = false,
                    lyricsOffsetMs = lyricsOffsetMs,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(status)
                        .background(Color(0xFF101010)),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(nav)
                        .background(Color(0xFF101010)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 108.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.35f)),
                    )
                }
            }
        }
    }

    @Composable
    private fun MiniPlayerFrame(mode: ThemeMode, playing: Boolean) {
        val status = 36.dp
        val nav = 48.dp
        AppTheme(mode) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(status)
                        .background(Color(0xFF101010)),
                )
                MiniPlayerBarContent(
                    title = "Whiskey In the Jar",
                    artist = "Metallica",
                    cover = sampleCover(),
                    playing = playing,
                    onOpen = {},
                    onPrevious = {},
                    onToggle = {},
                    onNext = {},
                    onStop = {},
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = nav),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(nav)
                        .background(Color(0xFF101010)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 108.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.35f)),
                    )
                }
            }
        }
    }

    private fun export(snapshotName: String, destName: String) {
        val destDir = File("/workspace/android-id3-app/dist").apply { mkdirs() }
        val dest = File(destDir, destName)
        val roots = listOf(
            File("src/test/snapshots"),
            File("build/reports/paparazzi"),
            File("../app/src/test/snapshots"),
            File("../app/build/reports/paparazzi"),
            File("/workspace/android-id3-app/app/src/test/snapshots"),
            File("/workspace/android-id3-app/app/build/reports/paparazzi"),
        )
        val found = roots.filter { it.exists() }.flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "png" }.toList() }
            .filter { it.name.contains(snapshotName, ignoreCase = true) || it.name.contains(snapshotName.replace('-', '_'), ignoreCase = true) }
        val src = found.maxByOrNull { it.lastModified() }
        if (src != null) {
            Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            println("Exported ${src.absolutePath} -> ${dest.absolutePath} (${dest.length()} bytes)")
        } else {
            println("WARN: no paparazzi png yet for $snapshotName; searched ${roots.map { it.absolutePath }}")
        }
    }

    companion object {
        const val ACTIVE = 8

        fun unsyncedLyrics(): List<LyricLineGroup> {
            // Same words as the mid-song fixture, but no timestamps: startMs = -1.
            return midSongLyrics().map { it.copy(startMs = -1, endMs = Int.MAX_VALUE) }
        }

        fun introLyrics(): List<LyricLineGroup> {
            // First timed line is at 0:10, so a 0:02 intro has no active line yet.
            return midSongLyrics().map { g ->
                g.copy(startMs = g.startMs + 10_000, endMs = if (g.endMs == Int.MAX_VALUE) g.endMs else g.endMs + 10_000)
            }
        }

        fun midSongLyrics(): List<LyricLineGroup> {
            val lines = listOf(
                "As I was going over" to "وقتی که داشتم می‌رفتم",
                "The Cork and Kerry mountains" to "از کوه‌های کورک و کری",
                "I saw Captain Farrell and his money" to "کاپیتان فارل و پولش را دیدم",
                "I first produced my pistol" to "اول تپانچه‌ام را درآوردم",
                "And then produced my rapier" to "بعد شمشیرم را بیرون کشیدم",
                "I said stand and deliver" to "گفتم بایست و پولت را بده",
                "Or the devil he may take you" to "وگرنه شیطان تو را ببرد",
                "Musha ring dum a do dum a da" to "موشا رینگ دام آ دو دام آ دا",
                "But the devil take that woman" to "اما شیطان آن زن را ببرد",
                "For she took all the money" to "چون همه پول را برداشت",
                "And I was sober when I took it" to "و وقتی بردمش هشیار بودم",
                "Whiskey in the jar" to "ویسکی در کوزه",
                "I took it to the parlor" to "آن را به اتاق بردم",
                "And I sat down on her knee" to "و روی زانویش نشستم",
                "She said she loved me dearly" to "گفت که خیلی دوستم دارد",
                "Now he's in his slumber" to "حالا در خواب است",
            )
            return lines.mapIndexed { i, (en, fa) ->
                LyricLineGroup(startMs = i * 8_000, endMs = (i + 1) * 8_000, original = en, translation = fa)
            }
        }

        fun sampleCover(): ImageBitmap {
            val size = 256
            val bmp = ImageBitmap(size, size)
            val canvas = ComposeCanvas(bmp)
            val paint = Paint().apply { color = Color(0xFF5B2A86) }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
            paint.color = Color(0xFFC9A227)
            canvas.drawRect(40f, 40f, 216f, 216f, paint)
            paint.color = Color(0xFF1B1B22)
            canvas.drawRect(80f, 80f, 176f, 176f, paint)
            return bmp
        }
    }
}
