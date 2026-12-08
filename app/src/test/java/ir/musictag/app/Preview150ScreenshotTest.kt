package ir.musictag.app

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 1.50: AMOLED Library with "Already fixed" songs shown as a compact green check (Paparazzi has no system bars). */
class Preview150ScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig(
            screenWidth = 1080, screenHeight = 2316, xdpi = 420, ydpi = 420, density = Density.create(420), softButtons = false,
            locale = "fa", layoutDirection = com.android.resources.LayoutDirection.RTL,
        ),
        theme = "android:Theme.Material.NoActionBar", showSystemUi = false, maxPercentDifference = 1.0, useDeviceResolution = true,
    )

    private fun app(ctx: Context): Application {
        val a = Application()
        val m = ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java)
        m.isAccessible = true; m.invoke(a, ctx)
        return a
    }

    @Test fun library() {
        val titles = listOf("You Can Win If You Want" to "Modern Talking", "خلیج" to "ابی", "Nothing Else Matters (Remastered)" to "Metallica",
            "دریا" to "داریوش", "Brother Louie" to "Modern Talking", "شب" to "هایده", "Hotel California" to "Eagles")
        val vm = MainViewModel(app(paparazzi.context), androidx.lifecycle.SavedStateHandle())
        vm.songs.value = titles.mapIndexed { i, (t, a) ->
            Song(i + 1L, Uri.parse("content://media/external/audio/media/${i + 1}"), "$t.mp3", t, a, null, 200_000L + i * 13_000, 1, null, "audio/mpeg")
        }
        vm.showRepairPrompt.value = false
        vm.theme.value = ThemeMode.AMOLED
        for (id in listOf(1L, 2L, 4L, 6L)) FixedMarks.marks[id] = ir.musictag.core.FixMarker("1.50", "2026-12-08", "fix", null)
        paparazzi.snapshot("p150-library") {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { AppTheme(ThemeMode.AMOLED) { AppShell(vm) } }
            }
        }
        val dest = File("/workspace/android-id3-app/dist/preview-1.50-library.png")
        val src = File("/workspace/android-id3-app/app/src/test/snapshots").walkTopDown().filter { it.isFile && it.name.contains("Preview150") }.maxByOrNull { it.lastModified() }
        if (src != null) Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
