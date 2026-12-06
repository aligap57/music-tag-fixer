package ir.musictag.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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

/** 1.41 Player screen: playlist list with cover collages + mini player, for the release preview. */
class PlayerModeScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), softButtons = false,
            locale = "fa", layoutDirection = com.android.resources.LayoutDirection.RTL,
        ),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false, maxPercentDifference = 1.0, useDeviceResolution = true,
    )

    private val palette = listOf(
        0xFF5E35B1 to 0xFFFFD54F, 0xFF1565C0 to 0xFF81D4FA, 0xFF2E7D32 to 0xFFC8E6C9, 0xFFB71C1C to 0xFFFFCDD2,
        0xFFEF6C00 to 0xFFFFF59D, 0xFF00695C to 0xFF80CBC4, 0xFF4E342E to 0xFFD7CCC8, 0xFF283593 to 0xFFF48FB1,
    )
    private val bitmaps = HashMap<Long, Bitmap>()

    private fun song(id: Long, title: String, artist: String, ms: Long) =
        Song(id, Uri.parse("content://media/external/audio/media/$id"), "$title.mp3", title, artist, null, ms, 1, null, "audio/mpeg")

    private fun cover(s: Song): Bitmap = bitmaps.getOrPut(s.id) {
        val (a, b) = palette[(s.id % palette.size).toInt()]
        val bmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 128f, 128f, a.toInt(), b.toInt(), Shader.TileMode.CLAMP)
        Canvas(bmp).drawRect(0f, 0f, 128f, 128f, p)
        bmp
    }

    @Test fun playlists() {
        val s = (1L..12L).map { song(it, "Song $it", "Artist", 200_000L + it * 7_000) }
        val cards = listOf(
            PlayerPlaylistCard("1", "Favourites", s.subList(0, 4), 128, 8L * 3600_000 + 21 * 60_000 + 7_000, 0, false),
            PlayerPlaylistCard("2", "ابی", s.subList(4, 8), 46, 3L * 3600_000 + 2 * 60_000 + 41_000, 2, false),
            PlayerPlaylistCard("3", "Metallica", s.subList(8, 12), 31, 2L * 3600_000 + 44 * 60_000 + 12_000, 0, false),
            PlayerPlaylistCard("4", "رانندگی", listOf(s[2], s[5], s[9], s[0]), 64, 4L * 3600_000 + 10 * 60_000, 0, false),
            PlayerPlaylistCard("5", "Workout", listOf(s[7]), 3, 12 * 60_000 + 30_000, 0, false),
            PlayerPlaylistCard("6", "شب", s.subList(3, 7), 22, 1L * 3600_000 + 31 * 60_000 + 5_000, 1, false),
            PlayerPlaylistCard("7", "Old PC list", emptyList(), 0, 0, 14, false),
        )
        paparazzi.snapshot("player-playlists") {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    AppTheme(ThemeMode.DARK) {
                        Box(Modifier.padding(top = 36.dp)) {
                            PlayerFrame(
                                title = "پلیر", onBack = null, onRefresh = {}, onTags = {}, onSettings = {},
                                bottom = {
                                    MiniPlayerBarContent(title = "Whiskey In the Jar", artist = "Metallica", cover = cover(s[8]).asImageBitmap(),
                                        playing = true, onOpen = {}, onPrevious = {}, onToggle = {}, onNext = {}, onStop = {})
                                },
                            ) {
                                PlaylistCardsContent(cards, loading = false, folderName = null, onOpen = {}, onPickFolder = {}, coverOf = { cover(it) })
                            }
                        }
                    }
                }
            }
        }
        export("player-playlists", "preview-1.41-player.png")
    }

    @Test fun playlistSongs() {
        val s = listOf(
            song(1, "Whiskey In the Jar", "Metallica", 304_000), song(2, "خلیج", "ابی", 251_000),
            song(3, "Nothing Else Matters", "Metallica", 388_000), song(4, "دریا", "داریوش", 245_000),
            song(5, "Enter Sandman", "Metallica", 331_000),
        )
        paparazzi.snapshot("player-songs") {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    AppTheme(ThemeMode.DARK) {
                        Box(Modifier.padding(top = 36.dp)) {
                            PlayerFrame(title = "Favourites", onBack = {}, onRefresh = {}, onTags = {}, onSettings = {},
                                bottom = {
                                    MiniPlayerBarContent(title = s[0].title!!, artist = "Metallica", cover = cover(s[0]).asImageBitmap(),
                                        playing = true, onOpen = {}, onPrevious = {}, onToggle = {}, onNext = {}, onStop = {})
                                }) {
                                PlaylistSongsContent(s, s.sumOf { it.durationMs }, 1, currentId = 1, playing = true,
                                    onPlay = {}, onLongPress = {}, onPlayAll = {}, onShuffle = {}, coverOf = { cover(it) })
                            }
                        }
                    }
                }
            }
        }
        export("player-songs", "preview-1.41-player-songs.png")
    }

    private fun export(snapshotName: String, destName: String) {
        val dest = File(File("/workspace/android-id3-app/dist").apply { mkdirs() }, destName)
        val roots = listOf(File("/workspace/android-id3-app/app/build/reports/paparazzi"), File("/workspace/android-id3-app/app/src/test/snapshots"))
        val src = roots.filter { it.exists() }.flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "png" }.toList() }
            .filter { it.name.contains(snapshotName, true) || it.name.contains(snapshotName.replace('-', '_'), true) }
            .maxByOrNull { it.lastModified() }
        if (src != null) Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        else println("WARN: no paparazzi png for $snapshotName")
    }
}
