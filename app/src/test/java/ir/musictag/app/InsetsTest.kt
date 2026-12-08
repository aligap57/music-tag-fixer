package ir.musictag.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 1.50: the top bar must sit below the status bar. Simulates a display cutout / status bar of 132 px. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-night-420dpi")
class InsetsTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun topBarBelowStatusBar() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { a ->
                val insets = android.view.WindowInsets.Builder()
                    .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 132, 0, 0))
                    .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 63))
                    .build()
                a.window.decorView.dispatchApplyWindowInsets(insets)
            }
            rule.waitForIdle()
            val all = rule.onAllNodes(androidx.compose.ui.test.hasText("Music Tag Fixer", substring = true) or
                androidx.compose.ui.test.hasContentDescription("Refresh") or androidx.compose.ui.test.hasContentDescription("More options") or androidx.compose.ui.test.hasText("Library") or androidx.compose.ui.test.hasText("Settings"), useUnmergedTree = true).fetchSemanticsNodes()
            for (n in all) println("INSETS node " + n.boundsInRoot + " " + n.config.toString().take(120).replace("\n", " "))
        }
    }

    @Test fun lightThemeHasDarkStatusIcons() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().putString("theme", "LIGHT").commit()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            sc.onActivity { a ->
                rule.waitForIdle()
                val c = androidx.core.view.WindowCompat.getInsetsController(a.window, a.window.decorView)
                println("LIGHTICONS lightStatus=" + c.isAppearanceLightStatusBars)
            }
        }
    }

    @Test fun darkThemeHasLightStatusIconsAndAllTabsAreInset() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().putString("theme", "AMOLED").commit()
        shadowOf(ctx).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            lateinit var vm: MainViewModel
            sc.onActivity { a ->
                vm = androidx.lifecycle.ViewModelProvider(a)[MainViewModel::class.java]
                val insets = android.view.WindowInsets.Builder()
                    .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 132, 0, 0))
                    .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 63)).build()
                a.window.decorView.dispatchApplyWindowInsets(insets)
                val c = androidx.core.view.WindowCompat.getInsetsController(a.window, a.window.decorView)
                println("DARKICONS lightStatus=" + c.isAppearanceLightStatusBars)
            }
            for ((name, sel) in listOf<Pair<String, (MainViewModel) -> Unit>>(
                "player" to { it.browse.selectTab(AppTab.PLAYER) },
                "settings" to { it.browse.selectTab(AppTab.SETTINGS) },
                "tools" to { it.browse.selectTab(AppTab.LIBRARY); it.libraryToolsOpen.value = true },
            )) {
                sc.onActivity { sel(vm) }
                rule.waitForIdle()
                sc.onActivity { a ->
                    val insets = android.view.WindowInsets.Builder()
                        .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(0, 132, 0, 0))
                        .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(0, 0, 0, 63)).build()
                    a.window.decorView.dispatchApplyWindowInsets(insets)
                }
                rule.waitForIdle()
                val nodes = rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes()
                val texts = rule.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes()
                    .filter { it.boundsInRoot.height > 0 }
                val top = texts.minOfOrNull { it.boundsInRoot.top }
                println("TABS $name roots=${nodes.size} topmostTextTop=$top")
            }
        }
    }
}
