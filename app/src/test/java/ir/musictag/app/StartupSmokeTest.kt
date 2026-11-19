package ir.musictag.app

import android.Manifest
import android.app.Application
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "night")
class StartupSmokeTest {
    private fun launch(grant: Boolean, theme: String?, player: Boolean) {
        // Any exception on ANY thread during startup (e.g. the 1.42 ViewModel init race: a worker coroutine used a field
        // the constructor had not assigned yet) would close the real app, so none may reach the uncaught handler.
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> errors.add(e) }
        try { launchInner(grant, theme, player); Thread.sleep(800) } finally { Thread.setDefaultUncaughtExceptionHandler(old) }
        assertTrue("uncaught: $errors", errors.isEmpty())
    }

    private fun launchInner(grant: Boolean, theme: String?, player: Boolean) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        if (grant) shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        val prefs = app.getSharedPreferences("settings", 0).edit()
        if (theme != null) prefs.putString("theme", theme)
        prefs.putBoolean("start_in_player", player)
        prefs.commit()
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { assertTrue(!it.isFinishing) }
        }
    }

    @Test fun darkAutoNoPermission() = launch(false, null, false)
    @Test fun darkAutoPermission() = launch(true, null, false)
    @Test fun darkAutoPlayer() = launch(true, null, true)
    @Test fun darkDarkSetting() = launch(true, "DARK", false)
    @Test fun darkLightSetting() = launch(true, "LIGHT", true)
    @Test fun repeatedColdStarts() { repeat(15) { launch(true, null, it % 2 == 0) } }

    @Test fun crashLogRoundTrip() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        CrashLog.clear(app)
        org.junit.Assert.assertNull(CrashLog.read(app))
        CrashLog.note(app, "unit test", IllegalStateException("boom"))
        val text = CrashLog.read(app)!!
        assertTrue(text.contains("IllegalStateException: boom") && text.contains("unit test") && text.contains("Android:"))
        CrashLog.clear(app)
        org.junit.Assert.assertNull(CrashLog.read(app))
    }
}
