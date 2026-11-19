package ir.musictag.app

import android.app.Application

class MusicTagApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // First thing in the process: crash log, then the theme (before any Activity exists, so AppCompat never has
        // to recreate an Activity that is still starting).
        CrashLog.install(this)
        BuildConfigInfo.load(this)
        runCatching { applyNightMode(Settings(this).theme) }
    }
}
