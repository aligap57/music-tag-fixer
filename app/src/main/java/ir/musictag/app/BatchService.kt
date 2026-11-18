package ir.musictag.app

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/** Foreground service (dataSync) that keeps a batch running with the app closed or the screen off. */
class BatchService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            BatchManager.stop()
            LyricsConvertManager.stop()
            LyricsTranslateManager.stop()
            RepairManager.stop()
            if (!anyJobRunning()) stopSelfNow()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PAUSE || intent?.action == ACTION_RESUME) {
            if (intent.action == ACTION_PAUSE) BatchManager.pause() else BatchManager.resume()
            if (!anyJobRunning()) stopSelfNow()
            return START_NOT_STICKY
        }
        Notifications.createChannels(this)
        val translateJob = LyricsTranslateManager.wantsStart() || LyricsTranslateManager.running.value
        val convertJob = LyricsConvertManager.wantsStart() || LyricsConvertManager.running.value
        val repairJob = RepairManager.wantsStart() || RepairManager.phase.value == RepairManager.Phase.REPAIRING
        val n: Notification = when {
            repairJob -> Notifications.repairProgress(this, 0, RepairManager.pending.size.coerceAtLeast(RepairManager.progress.value.second), null)
            translateJob -> Notifications.translateProgress(
                this, 0,
                LyricsTranslateManager.pending.size.coerceAtLeast(LyricsTranslateManager.progress.value.second),
                null, LyricsTranslateManager.pendingMode,
            )
            convertJob -> Notifications.lyricsProgress(
                this, 0,
                LyricsConvertManager.pending.size.coerceAtLeast(LyricsConvertManager.progress.value.second),
                null,
            )
            else -> Notifications.progress(
                this, 0,
                BatchManager.pending.size.coerceAtLeast(BatchManager.progress.value.second),
                null,
            )
        }
        ServiceCompat.startForeground(this, Notifications.ID_PROGRESS, n,
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        acquireWakeLock()
        // While the batch runs the progress notification replaces the idle one.
        NotificationManagerCompat.from(this).cancel(Notifications.ID_IDLE)
        val app = applicationContext
        when {
            repairJob -> {
                RepairManager.onProgress = { done, total, name ->
                    Notifications.post(app, Notifications.ID_PROGRESS, Notifications.repairProgress(app, done, total, name))
                }
                RepairManager.onFinished = { report ->
                    Notifications.post(app, Notifications.ID_DONE, Notifications.repairDone(app, report))
                    stopSelfNow()
                    Notifications.refreshIdle(app)
                }
                if (!RepairManager.start(this) && RepairManager.phase.value != RepairManager.Phase.REPAIRING) {
                    stopSelfNow(); Notifications.refreshIdle(app)
                }
            }
            translateJob -> {
                LyricsTranslateManager.onProgress = { done, total, name ->
                    Notifications.post(app, Notifications.ID_PROGRESS,
                        Notifications.translateProgress(app, done, total, name, LyricsTranslateManager.mode.value))
                }
                LyricsTranslateManager.onFinished = { summary ->
                    Notifications.post(app, Notifications.ID_DONE, Notifications.translateDone(app, summary))
                    stopSelfNow()
                    Notifications.refreshIdle(app)
                }
                if (!LyricsTranslateManager.start(this) && !LyricsTranslateManager.running.value) {
                    stopSelfNow(); Notifications.refreshIdle(app)
                }
            }
            convertJob -> {
                LyricsConvertManager.onProgress = { done, total, name ->
                    Notifications.post(app, Notifications.ID_PROGRESS, Notifications.lyricsProgress(app, done, total, name))
                }
                LyricsConvertManager.onFinished = { summary ->
                    Notifications.post(app, Notifications.ID_DONE, Notifications.lyricsDone(app, summary))
                    stopSelfNow()
                    Notifications.refreshIdle(app)
                }
                if (!LyricsConvertManager.start(this) && !LyricsConvertManager.running.value) {
                    stopSelfNow(); Notifications.refreshIdle(app)
                }
            }
            else -> {
                BatchManager.onProgress = { done, total, name ->
                    // Re-posted on every update, so a swiped-away notification comes back at the latest with the next song.
                    Notifications.post(app, Notifications.ID_PROGRESS, Notifications.progress(app, done, total, name))
                }
                BatchManager.onStateChanged = {
                    // Paused: no wake lock (nothing to do), notification says "Paused" with Resume / Stop.
                    if (BatchManager.paused.value) releaseWakeLock() else acquireWakeLock()
                    Notifications.repostProgress(app)
                }
                BatchManager.onFinished = { summary ->
                    Notifications.post(app, Notifications.ID_DONE, Notifications.done(app, summary))
                    stopSelfNow()
                    Notifications.refreshIdle(app)
                }
                if (!BatchManager.start(this) && !BatchManager.running.value) { stopSelfNow(); Notifications.refreshIdle(app) }
            }
        }
        return START_NOT_STICKY
    }

    private fun stopSelfNow() {
        BatchManager.onProgress = null
        BatchManager.onFinished = null
        BatchManager.onStateChanged = null
        LyricsConvertManager.onProgress = null
        LyricsConvertManager.onFinished = null
        LyricsTranslateManager.onProgress = null
        LyricsTranslateManager.onFinished = null
        RepairManager.onProgress = null
        RepairManager.onFinished = null
        releaseWakeLock()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    override fun onTimeout(startId: Int) {
        // Android 15 caps dataSync services at 6 h/day: stop cleanly.
        BatchManager.stop()
        LyricsConvertManager.stop()
        LyricsTranslateManager.stop()
        RepairManager.stop()
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MusicTagFixer:batch").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    companion object {
        const val ACTION_STOP = "ir.musictag.app.STOP"
        const val ACTION_PAUSE = "ir.musictag.app.PAUSE"
        const val ACTION_RESUME = "ir.musictag.app.RESUME"

        fun anyJobRunning() =
            BatchManager.running.value || LyricsConvertManager.running.value || LyricsTranslateManager.running.value ||
                RepairManager.phase.value == RepairManager.Phase.REPAIRING

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, BatchService::class.java))
        }

        fun stop(context: Context) {
            BatchManager.stop()
        }
    }
}
