package ir.musictag.app

import android.Manifest
import android.app.Application
import android.content.Context
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Cold start of MainActivity: must compose its first frame without throwing (1.48 closed instantly on a real phone). */
@RunWith(RobolectricTestRunner::class)
class StartupTest {
    private fun count(v: android.view.View): Int = 1 + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).sumOf { count(g.getChildAt(it)) } } ?: 0)

    private fun launch(granted: Boolean = true) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        if (granted) shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            repeat(5) { shadowOf(android.os.Looper.getMainLooper()).idleFor(500, TimeUnit.MILLISECONDS) }
            s.onActivity { a ->
                val n = count(a.window.decorView)
                println("STARTUP views=$n granted=$granted sdk=${android.os.Build.VERSION.SDK_INT}")
                assertTrue("compose content not created: $n views", n > 6)
            }
        }
    }

    @Test @Config(sdk = [34], qualifiers = "night") fun cold34Night() = launch()
    @Test @Config(sdk = [35], qualifiers = "night") fun cold35Night() = launch()
    @Test @Config(sdk = [34], qualifiers = "night") fun noPermission() = launch(false)

    @Test @Config(sdk = [34], qualifiers = "night") fun upgradeFrom147Prefs() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putString("theme", "DARK").putBoolean("lyrics", true).putBoolean("repair_prompt_seen", true).commit()
        launch()
    }
}
