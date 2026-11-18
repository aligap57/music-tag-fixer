package ir.musictag.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Renders the 1.40 Settings section (lyrics storage, remove timestamps, kept storage) for the release preview. */
class LyricsStorageScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), softButtons = false,
            locale = "fa", layoutDirection = com.android.resources.LayoutDirection.RTL,
        ),
        theme = "android:Theme.Material.NoActionBar",
        showSystemUi = false, maxPercentDifference = 1.0, useDeviceResolution = true,
    )

    @Test fun settingsSection() {
        paparazzi.snapshot("lyrics-storage") {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                    AppTheme(ThemeMode.DARK) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
                                Text(androidx.compose.ui.res.stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 16.dp))
                                LyricsStorageSection(
                                    writeLyrics = true, lrcInField = false, onLrcInField = {}, writeSylt = true, onWriteSylt = {},
                                    cleanScan = null, busy = false, onClean = {}, onStopScan = {},
                                    storage = MainViewModel.StorageState(backupFiles = 412, backupBytes = 3_900_000_000L, keptBytes = 3_900_000_000L,
                                        freeBytes = 16_600_000_000L, totalBytes = 128_000_000_000L),
                                    onDeleteBackups = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        export("lyrics-storage", "preview-1.40-lyrics.png")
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
