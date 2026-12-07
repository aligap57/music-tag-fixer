package ir.musictag.app

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 1.48 release previews: AMOLED Library / Player / Now Playing / Settings, rendered from the real screens (real ViewModel). */
open class Preview148ScreenshotTest {
    open val widthPx = 1080
    open val fontScale = 1f
    open val suffix = ""

    @get:Rule
    val paparazzi by lazy {
        Paparazzi(
            deviceConfig = DeviceConfig(
                screenWidth = widthPx, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), softButtons = false,
                locale = "fa", layoutDirection = com.android.resources.LayoutDirection.RTL, fontScale = fontScale,
            ),
            theme = "android:Theme.Material.NoActionBar", showSystemUi = false, maxPercentDifference = 1.0, useDeviceResolution = true,
        )
    }

    private fun app(ctx: Context): Application {
        val a = Application()
        val m = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        m.isAccessible = true; m.invoke(a, ctx)
        return a
    }

    private val titles = listOf("Whiskey In the Jar" to "Metallica", "خلیج" to "ابی", "Nothing Else Matters" to "Metallica", "دریا" to "داریوش",
        "Enter Sandman" to "Metallica", "شب" to "هایده", "Hotel California" to "Eagles", "گل پامچال" to "گوگوش", "Africa" to "Toto")

    private fun songs() = titles.mapIndexed { i, (t, a) ->
        Song(i + 1L, Uri.parse("content://media/external/audio/media/${i + 1}"), "$t.mp3", t, a, null, 200_000L + i * 13_000, 1, null, "audio/mpeg")
    }

    private fun vm(): MainViewModel {
        val vm = MainViewModel(app(paparazzi.context), androidx.lifecycle.SavedStateHandle())
        vm.songs.value = songs()
        vm.showRepairPrompt.value = false
        vm.theme.value = ThemeMode.AMOLED
        return vm
    }

    @Composable
    private fun Rtl(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { AppTheme(ThemeMode.AMOLED) { content() } }
        }
    }

    private val palette = listOf(0xFF5E35B1 to 0xFFFFD54F, 0xFF1565C0 to 0xFF81D4FA, 0xFF2E7D32 to 0xFFC8E6C9, 0xFFB71C1C to 0xFFFFCDD2,
        0xFFEF6C00 to 0xFFFFF59D, 0xFF00695C to 0xFF80CBC4, 0xFF4E342E to 0xFFD7CCC8, 0xFF283593 to 0xFFF48FB1)

    private fun cover(id: Long): Bitmap {
        val (a, b) = palette[(id % palette.size).toInt()]
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 128f, 128f, a.toInt(), b.toInt(), Shader.TileMode.CLAMP)
        Canvas(bmp).drawRect(0f, 0f, 128f, 128f, p)
        return bmp
    }

    @Test fun library() {
        val vm = vm()
        vm.browse.select(listOf(2L, 4L))
        paparazzi.snapshot("p148-library") { Rtl { AppShell(vm) } }
        export("p148-library", "preview-1.48-library$suffix.png")
    }

    @Test fun settings() {
        val vm = vm()
        vm.browse.setSettingsOpen(true)
        paparazzi.snapshot("p148-settings") { Rtl { AppShell(vm) } }
        export("p148-settings", "preview-1.48-settings$suffix.png")
    }

    @Test fun tools() {
        val vm = vm()
        val s = songs()
        vm.toolsDupes.value = listOf(listOf(s[0], s[4]), listOf(s[1], s[3]))
        vm.toolsExactIds.value = setOf(s[0].id, s[4].id)
        vm.libraryToolsOpen.value = true
        paparazzi.snapshot("p148-tools") { Rtl { AppShell(vm) } }
        export("p148-tools", "preview-1.48-tools$suffix.png")
    }

    @Test fun player() {
        val s = songs()
        val cards = listOf(
            PlayerPlaylistCard("1", "Favourites", s.subList(0, 4), 128, 8L * 3600_000 + 21 * 60_000, 0, false),
            PlayerPlaylistCard("2", "ابی", s.subList(1, 5), 46, 3L * 3600_000 + 2 * 60_000, 0, false),
            PlayerPlaylistCard("3", "رانندگی", s.subList(4, 8), 64, 4L * 3600_000 + 10 * 60_000, 2, false),
            PlayerPlaylistCard("4", "Rock", s.subList(5, 9), 31, 2L * 3600_000 + 44 * 60_000, 0, false),
            PlayerPlaylistCard("5", "شب", listOf(s[3]), 3, 12 * 60_000, 0, false),
        )
        paparazzi.snapshot("p148-player") {
            Rtl {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        PlayerFrame(title = "پلیر", onBack = null, onRefresh = {}, onTags = {}, onSettings = {}, bottom = {},
                            actions = { androidx.compose.material3.IconButton(onClick = {}) { androidx.compose.material3.Icon(AppIcons.PlaylistAdd, null) } }) {
                            PlaylistCardsContent(cards, loading = false, folderName = "Music/Playlists", onOpen = {}, onPickFolder = {},
                                coverOf = { cover(it.id) }, onNew = {})
                        }
                    }
                    MiniPlayerBarContent(title = "Whiskey In the Jar", artist = "Metallica", cover = cover(1).asImageBitmap(),
                        playing = true, onOpen = {}, onPrevious = {}, onToggle = {}, onNext = {}, onStop = {})
                    AppNavigationBar(AppTab.PLAYER) {}
                }
            }
        }
        export("p148-player", "preview-1.48-player$suffix.png")
    }

    @Test fun nowPlaying() {
        val bmp = NowPlayingScreenshotTest.sampleCover()
        val colors = coverPaletteOf(bmp.asAndroidBitmap())
        paparazzi.snapshot("p148-nowplaying") {
            Rtl {
                NowPlayingContent(
                    title = "Whiskey In the Jar", artist = "Metallica", cover = bmp, preBlurred = null,
                    groups = NowPlayingScreenshotTest.midSongLyrics(), activeIndex = NowPlayingScreenshotTest.ACTIVE,
                    playing = true, positionMs = 72_000L, durationMs = 160_000L,
                    onClose = {}, onToggle = {}, onPrevious = {}, onNext = {}, onSeek = {}, onSeekAndPlay = {},
                    insets = WindowInsets(0.dp, 24.dp, 0.dp, 24.dp), animateScroll = false, modifier = Modifier.fillMaxSize(),
                    palette = colors, sleepLabel = "۲۸:۴۰",
                )
            }
        }
        export("p148-nowplaying", "preview-1.48-nowplaying$suffix.png")
    }

    private fun export(snapshotName: String, destName: String) {
        val dest = File(File("/workspace/android-id3-app/dist").apply { mkdirs() }, destName)
        val roots = listOf(File("/workspace/android-id3-app/app/src/test/snapshots"), File("/workspace/android-id3-app/app/build/reports/paparazzi"))
        val src = roots.filter { it.exists() }.flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "png" }.toList() }
            .filter { it.name.contains(javaClass.simpleName) && it.name.contains(snapshotName) }
            .maxByOrNull { it.lastModified() }
        if (src != null) Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        else println("WARN: no paparazzi png for $snapshotName")
    }
}

/** Same screens at 320 dp width with font scale 1.3: checks nothing wraps mid-word or overflows. */
class Preview148NarrowScreenshotTest : Preview148ScreenshotTest() {
    override val widthPx = 840
    override val fontScale = 1.3f
    override val suffix = "-320dp"
}
