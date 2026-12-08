package ir.musictag.app

import android.Manifest
import android.app.Application
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "night")
class StartupComposeTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Test fun firstFrameShowsLibraryWithSongs() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val sc = ActivityScenario.launch(MainActivity::class.java)
        lateinit var vm: MainViewModel
        sc.onActivity { vm = ViewModelProvider(it)[MainViewModel::class.java] }
        vm.showRepairPrompt.value = false
        vm.songs.value = (1L..5L).map { Song(it, Uri.parse("content://media/external/audio/media/$it"), "S$it.mp3", "Song $it", "Artist", null, 200_000L, 1, null, "audio/mpeg") }
        rule.waitForIdle()
        println("STARTUP-COMPOSE ok " + rule.onNodeWithText("Song 1").toString().take(40))
        rule.onNodeWithText("Song 1").assertExists()
    }
}
