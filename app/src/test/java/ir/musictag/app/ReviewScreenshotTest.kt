package ir.musictag.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import ir.musictag.core.ReviewReason
import ir.musictag.core.TrackInfo
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Renders the 1.39 "Needs review" screen for the Ebi / "Radio Alizo 41" case, for the release preview. */
class ReviewScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), softButtons = false,
            locale = "fa", layoutDirection = com.android.resources.LayoutDirection.RTL,
        ),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false, maxPercentDifference = 1.0, useDeviceResolution = true,
    )

    private fun art(c1: Int, c2: Int): Bitmap {
        val b = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        val p = Paint().apply { shader = LinearGradient(0f, 0f, 240f, 240f, c1, c2, Shader.TileMode.CLAMP) }
        Canvas(b).drawRect(0f, 0f, 240f, 240f, p)
        return b
    }

    @Test fun reviewScreen() {
        val entry = ReviewStore.Entry(
            songId = 1, dateModified = 0,
            reason = ReviewReason.encode(listOf(
                ReviewReason.Flag(ReviewReason.Kind.MIX, "Radio Alizo 41"),
                ReviewReason.Flag(ReviewReason.Kind.MISMATCH, "Ebi - Shab Geryeh"),
                ReviewReason.Flag(ReviewReason.Kind.RETRIED, "3"),
                ReviewReason.Flag(ReviewReason.Kind.NO_CONFIRM),
            )),
            current = TrackInfo(title = "Ebi-Shab-Geryeh-320"),
            candidates = listOf(
                TrackInfo(title = "Shab Geryeh", artist = "Ebi", source = "filename"),
                TrackInfo(title = "Radio Alizo 41", artist = "Alizo", album = "Radio Alizo", year = "2021", genre = "Pop", source = "shazam"),
            ),
        )
        paparazzi.snapshot("review", {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                    AppTheme(ThemeMode.DARK) {
                        ReviewContent("Ebi-Shab-Geryeh-320.mp3", entry, 0, {}, art(0xFF1E3A5F.toInt(), 0xFF6A8CAF.toInt()), null, false, null,
                            {}, {}, {}, {}, {})
                    }
                }
            }
        })
        export("review", "preview-1.39-review.png")
    }

    private fun export(snapshotName: String, destName: String) {
        val dest = File(File("/workspace/android-id3-app/dist").apply { mkdirs() }, destName)
        val roots = listOf(File("/workspace/android-id3-app/app/build/reports/paparazzi"), File("/workspace/android-id3-app/app/src/test/snapshots"))
        val src = roots.filter { it.exists() }.flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "png" }.toList() }
            .filter { it.name.contains("ReviewScreenshotTest", true) && it.name.contains(snapshotName, true) }
            .maxByOrNull { it.lastModified() }
        if (src != null) Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
        else println("WARN: no paparazzi png for $snapshotName")
    }
}
