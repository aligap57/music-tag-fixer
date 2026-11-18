package ir.musictag.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class ServicesDetailScreenshotTest {

    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080,
            screenHeight = 2400,
            xdpi = 420,
            ydpi = 420,
            density = Density.create(420),
            softButtons = false,
            locale = "fa",
            layoutDirection = com.android.resources.LayoutDirection.RTL,
        ),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false,
        maxPercentDifference = 1.0,
        useDeviceResolution = true,
    )

    @Test
    fun amoledServices() {
        paparazzi.snapshot("amoled-services") {
            Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets(top = 48.dp))) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                AppTheme(ThemeMode.DARK) {
                    SongDetailServicesPreview(
                        title = "آهنگ نمونه", artist = "خواننده", samples = 3, quietSkipped = 1,
                        attempts = listOf(
                            ir.musictag.core.ServiceAttempt("shazam", ir.musictag.core.AttemptOutcome.NO_MATCH),
                            ir.musictag.core.ServiceAttempt("acoustid", ir.musictag.core.AttemptOutcome.NO_MATCH),
                            ir.musictag.core.ServiceAttempt("audd", ir.musictag.core.AttemptOutcome.SKIPPED, "no_sample"),
                            ir.musictag.core.ServiceAttempt("acrcloud", ir.musictag.core.AttemptOutcome.SKIPPED, "no_key"),
                            ir.musictag.core.ServiceAttempt("text", ir.musictag.core.AttemptOutcome.NO_MATCH),
                        ),
                        cover = swatch(0xFF5E35B1, 0xFFFFD54F),
                    )
                }
                }
            }
        }
        export("amoled-services", "preview-1.37-services.png")
    }

    private fun swatch(from: Long, to: Long): Bitmap {
        val b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 128f, 128f, from.toInt(), to.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 128f, 128f, p)
        return b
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
}
