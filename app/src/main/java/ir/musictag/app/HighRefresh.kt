package ir.musictag.app

import android.app.Activity
import android.os.Build
import android.view.Surface
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ir.musictag.core.DisplayModeChoice
import ir.musictag.core.DisplayRefresh

/**
 * While Now Playing is visible, ask the system for the highest refresh rate
 * (helps on Samsung One UI Adaptive / LTPO displays that otherwise drop to 60 or 30 Hz) and
 * optionally keep the screen on during playback. Restores the previous window
 * settings when the overlay closes or the app goes to the background.
 */
@Composable
fun NowPlayingDisplayBoost(highRefresh: Boolean, keepScreenOn: Boolean, batchRunning: Boolean) {
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(highRefresh, keepScreenOn, batchRunning, lifecycleOwner) {
        val window = (view.context as? Activity)?.window
        var session: DisplayBoost.Session? = null
        fun apply() {
            if (window == null) return
            if (highRefresh) {
                if (session == null) session = DisplayBoost.apply(window, view)
                else DisplayBoost.reapply(window, view, session!!)
            }
            if (keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        fun pause() {
            session?.let { DisplayBoost.restore(window ?: return, view, it) }
            if (keepScreenOn && !batchRunning) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        apply()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> apply()
                Lifecycle.Event.ON_PAUSE -> pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            pause()
        }
    }
}

/** Applies / restores window and view frame-rate hints. Safe no-op if the display is unavailable. */
object DisplayBoost {
    data class Session(
        val modeId: Int,
        val refreshRate: Float,
        val requestedFrameRate: Float? = null,
        val powerSavingsBalanced: Boolean? = null,
        val chosenRefreshHz: Float = 0f,
        val chosenModeId: Int = 0,
    )

    fun apply(window: Window, view: View): Session {
        val attrs = window.attributes
        val session = Session(
            modeId = attrs.preferredDisplayModeId,
            refreshRate = attrs.preferredRefreshRate,
            requestedFrameRate = currentRequestedFrameRate(view),
            powerSavingsBalanced = currentPowerSavingsBalanced(attrs),
        )
        val applied = applyTo(window, view, attrs)
        return session.copy(chosenRefreshHz = applied.first, chosenModeId = applied.second)
    }

    /** Re-apply a session's chosen high-refresh values after ON_RESUME. */
    fun reapply(window: Window, view: View, session: Session) {
        applyTo(window, view, window.attributes)
    }

    fun restore(window: Window, view: View, session: Session) {
        runCatching {
            val attrs = window.attributes
            attrs.preferredDisplayModeId = session.modeId
            attrs.preferredRefreshRate = session.refreshRate
            restorePowerSavingsBalanced(attrs, session.powerSavingsBalanced)
            window.attributes = attrs
            session.requestedFrameRate?.let { restoreRequestedFrameRate(view, it) }
        }
    }

    private fun applyTo(window: Window, view: View, attrs: WindowManager.LayoutParams): Pair<Float, Int> {
        var hz = 0f
        var modeId = 0
        runCatching {
            val display = view.display ?: window.windowManager.defaultDisplay
            val current = display.mode
            val chosen = DisplayRefresh.pickHighest(
                display.supportedModes.map {
                    DisplayModeChoice(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate)
                },
                current.physicalWidth,
                current.physicalHeight,
            )
            if (chosen != null) {
                attrs.preferredDisplayModeId = chosen.id
                attrs.preferredRefreshRate = chosen.refreshHz
                hz = chosen.refreshHz
                modeId = chosen.id
            }
            disablePowerSavingsBalanced(attrs)
            window.attributes = attrs
            requestHighFrameRate(view, hz)
        }
        return hz to modeId
    }

    private fun currentRequestedFrameRate(view: View): Float? {
        if (Build.VERSION.SDK_INT < 34) return null
        return runCatching { view.requestedFrameRate }.getOrNull()
    }

    private fun currentPowerSavingsBalanced(attrs: WindowManager.LayoutParams): Boolean? {
        if (Build.VERSION.SDK_INT < 35) return null
        return runCatching { attrs.isFrameRatePowerSavingsBalanced }.getOrNull()
    }

    private fun disablePowerSavingsBalanced(attrs: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT < 35) return
        runCatching { attrs.setFrameRatePowerSavingsBalanced(false) }
    }

    private fun restorePowerSavingsBalanced(attrs: WindowManager.LayoutParams, previous: Boolean?) {
        if (Build.VERSION.SDK_INT < 35 || previous == null) return
        runCatching { attrs.setFrameRatePowerSavingsBalanced(previous) }
    }

    private fun requestHighFrameRate(view: View, refreshHz: Float) {
        // API 34+: category HIGH tells the system to keep a high refresh rate
        // even when the frame stream is briefly idle between lyric lines.
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { view.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH) }
        }
        // API 30+ Surface hint when we can reach a Surface; the window preferred
        // refresh rate above is the main path on 26–33.
        if (Build.VERSION.SDK_INT >= 30 && refreshHz > 0f) {
            runCatching {
                val surface = view.holderSurface()
                surface?.setFrameRate(refreshHz, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    private fun restoreRequestedFrameRate(view: View, previous: Float) {
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching { view.setRequestedFrameRate(previous) }
        }
    }
}

/** Best-effort Surface from a surface-backed view; Compose Views usually return null. */
private fun View.holderSurface(): Surface? = runCatching {
    (this as? android.view.SurfaceView)?.holder?.surface?.takeIf { it.isValid }
}.getOrNull()
