package ir.musictag.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Renders the "Repair all" dialog (progress and final report) for the release preview. */
class RepairScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), softButtons = false,
            locale = "fa", layoutDirection = com.android.resources.LayoutDirection.RTL,
        ),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false, maxPercentDifference = 1.0, useDeviceResolution = true,
    )

    private val report = RepairManager.Report(
        total = 412, healthy = 398,
        recovered = listOf(RepairManager.Item(1, "Khodahafez - Andy.mp3")),
        coverShrunk = listOf(RepairManager.Item(2, "Track 02.mp3"), RepairManager.Item(3, "Track 03.mp3")),
        wrongExtension = listOf(RepairManager.Item(4, "Shab.mp3")),
        unrecoverable = listOf(RepairManager.Item(5, "Bi Ehsas.mp3")),
        backupFiles = 4, backupBytes = 31_400_000,
    )

    private fun frame(content: @androidx.compose.runtime.Composable () -> Unit): @androidx.compose.runtime.Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                AppTheme(ThemeMode.DARK) { content() }
            }
        }
    }

    @Test fun reportScreen() {
        paparazzi.snapshot("repair-report", frame {
            RepairDialogContent(RepairManager.Phase.DONE, 0 to 0, null, report, 4 to 31_400_000L, {}, {}, {}, {}, {})
        })
        export("repair-report", "preview-1.38-repair-report.png")
    }

    @Test fun progressScreen() {
        paparazzi.snapshot("repair-progress", frame {
            RepairDialogContent(RepairManager.Phase.REPAIRING, 7 to 18, "Khodahafez - Andy.mp3", null, 0 to 0L, {}, {}, {}, {}, {})
        })
        export("repair-progress", "preview-1.38-repair-progress.png")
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
