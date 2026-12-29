package ir.musictag.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {
    private val vm: MainViewModel by viewModels()
    private var hasPermission by mutableStateOf(false)

    private val readPermission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPermission = checkPermission()
        if (hasPermission) vm.reload()
    }

    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val writeLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onPermissionResult(it.resultCode == RESULT_OK)
    }

    private fun checkPermission(): Boolean {
        val read = ContextCompat.checkSelfPermission(this, readPermission) == PackageManager.PERMISSION_GRANTED
        val write = Build.VERSION.SDK_INT >= 30 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        return read && write
    }

    fun requestPermissions() {
        val perms = mutableListOf(readPermission)
        if (Build.VERSION.SDK_INT < 30) perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        permLauncher.launch(perms.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        runCatching { applyNightMode(Settings(this).theme) }
        super.onCreate(savedInstanceState)
        // 1.50: Android 15 (targetSdk 35) draws the app edge-to-edge anyway; do the same on older versions so every screen
        // gets the same system-bar insets and pads for them (TopAppBar = statusBars, bottom navigation = navigationBars).
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        CrashReporter.showPendingIfAny(this)
        hasPermission = checkPermission()
        if (hasPermission && vm.songs.value.isEmpty()) vm.reload()
        Notifications.refreshIdle(this)
        handleIntent(intent)
        setContent {
            val sender = vm.permissionRequest.value
            LaunchedEffect(sender) {
                // After rotation the consent dialog is still open (or its result is on the way): don't launch it again.
                if (sender != null && !vm.permissionLaunched) {
                    vm.permissionLaunched = true
                    writeLauncher.launch(IntentSenderRequest.Builder(sender).build())
                }
            }
            val askNotif = vm.askNotifications.value || Playback.wantsNotifications.value
            LaunchedEffect(askNotif) {
                if (askNotif) {
                    vm.askNotifications.value = false
                    Playback.wantsNotifications.value = false
                    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            val running = vm.running.value
            val nowPlaying = Playback.nowPlayingOpen.value
            val playing = Playback.playing.value
            LaunchedEffect(running, nowPlaying, playing) {
                val keep = running || (nowPlaying && playing)
                if (keep) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            AppTheme(vm.theme.value, vm.accent.value) {
                if (!hasPermission) PermissionScreen { requestPermissions() }
                else {
                    AppShell(vm)
                    RenameFromTagsDialog(vm)
                    PendingPlaylistDialog(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** "Fix all" from the idle notification: needs the activity for the write-consent dialog on Android 11+. */
    private fun handleIntent(intent: android.content.Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(Playback.EXTRA_OPEN_NOW_PLAYING, false)) {
            intent.removeExtra(Playback.EXTRA_OPEN_NOW_PLAYING)
            Playback.openNowPlaying()
        }
        if (intent.getBooleanExtra(Notifications.EXTRA_FIX_MISSING, false) != true) return
        intent.removeExtra(Notifications.EXTRA_FIX_MISSING)
        if (checkPermission()) vm.requestFixMissing() else requestPermissions()
    }

    override fun onResume() {
        super.onResume()
        val now = checkPermission()
        if (now && !hasPermission) { hasPermission = true; vm.reload() }
    }
}
