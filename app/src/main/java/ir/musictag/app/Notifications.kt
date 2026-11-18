package ir.musictag.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Builds and posts all notifications: batch progress, batch result and the optional idle "Fix all" one. */
object Notifications {
    const val CHANNEL_PROGRESS = "batch_progress"
    const val CHANNEL_DONE = "batch_done"
    const val CHANNEL_IDLE = "idle"
    const val ID_PROGRESS = 1
    const val ID_DONE = 2
    const val ID_IDLE = 3

    const val ACTION_PROGRESS_DELETED = "ir.musictag.app.PROGRESS_DELETED"
    const val ACTION_IDLE_DELETED = "ir.musictag.app.IDLE_DELETED"
    const val ACTION_FIX_ALL = "ir.musictag.app.FIX_ALL"
    const val EXTRA_FIX_MISSING = "fix_missing"

    /** Resources in the in-app language (AppCompat only localizes activities below Android 13). */
    fun localized(context: Context): android.content.res.Resources {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return context.resources
        val conf = Configuration(context.resources.configuration)
        conf.setLocale(locales[0])
        return context.createConfigurationContext(conf).resources
    }

    fun createChannels(context: Context) {
        val r = localized(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, r.getString(R.string.channel_progress),
            NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, r.getString(R.string.channel_done),
            NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_IDLE, r.getString(R.string.channel_idle),
            NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); enableVibration(false); setShowBadge(false) })
    }

    fun canPost(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun post(context: Context, id: Int, n: Notification) {
        if (!canPost(context)) return
        try { NotificationManagerCompat.from(context).notify(id, n) } catch (_: SecurityException) { }
    }

    private fun openApp(context: Context, requestCode: Int, fixMissing: Boolean = false): PendingIntent =
        PendingIntent.getActivity(context, requestCode,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .apply { if (fixMissing) putExtra(EXTRA_FIX_MISSING, true) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun broadcast(context: Context, requestCode: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(context, requestCode,
            Intent(context, NotificationReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Not clearable ("Clear all" skips it); if the user swipes it away anyway (Android 14+) the deleteIntent re-posts it. */
    private fun sticky(n: Notification) = n.apply { flags = flags or Notification.FLAG_NO_CLEAR or Notification.FLAG_ONGOING_EVENT }

    fun progress(context: Context, done: Int, total: Int, name: String?): Notification {
        val r = localized(context)
        val stop = PendingIntent.getService(context, 1,
            Intent(context, BatchService::class.java).setAction(BatchService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val paused = BatchManager.paused.value
        val toggle = PendingIntent.getService(context, if (paused) 3 else 2,
            Intent(context, BatchService::class.java).setAction(if (paused) BatchService.ACTION_RESUME else BatchService.ACTION_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return sticky(NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(r.getString(if (paused) R.string.notif_paused_title else R.string.notif_progress_title, done, total) +
                BatchManager.queue.size.let { q -> if (q > 0) " " + r.getString(R.string.queued_suffix, q) else "" })
            .setContentText(if (paused) r.getString(R.string.notif_paused_text) else name ?: r.getString(R.string.notif_starting))
            .setProgress(total, done, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context, 0))
            .setDeleteIntent(broadcast(context, 10, ACTION_PROGRESS_DELETED))
            .addAction(0, r.getString(if (paused) R.string.resume else R.string.pause_batch), toggle)
            .addAction(0, r.getString(R.string.stop), stop)
            .build())
    }

    /** Re-posts the progress notification with the current state (after a swipe, or on each update). */
    fun repostProgress(context: Context) {
        if (RepairManager.phase.value == RepairManager.Phase.REPAIRING) {
            val (done, total) = RepairManager.progress.value
            post(context, ID_PROGRESS, repairProgress(context, done, total, RepairManager.currentName.value))
            return
        }
        if (LyricsTranslateManager.running.value) {
            val (done, total) = LyricsTranslateManager.progress.value
            post(context, ID_PROGRESS, translateProgress(context, done, total, LyricsTranslateManager.currentName.value, LyricsTranslateManager.mode.value))
            return
        }
        if (LyricsConvertManager.running.value) {
            val (done, total) = LyricsConvertManager.progress.value
            post(context, ID_PROGRESS, lyricsProgress(context, done, total, LyricsConvertManager.currentName.value))
            return
        }
        if (!BatchManager.running.value) return
        val (done, total) = BatchManager.progress.value
        post(context, ID_PROGRESS, progress(context, done, total, BatchManager.currentName.value))
    }

    fun done(context: Context, s: BatchManager.Summary): Notification {
        val r = localized(context)
        val title = r.getString(if (s.stopped) R.string.notif_stopped_title else R.string.notif_done_title)
        val text = r.getString(R.string.notif_done_text, s.fixed, s.notFound, s.failed) +
            (if (s.needsReview > 0) " · " + r.getString(R.string.summary_needs_review, s.needsReview) else "") +
            (if (s.probablyMix > 0) " · " + r.getString(R.string.summary_probably_mix, s.probablyMix) else "") +
            (if (s.checkIt > 0) " · " + r.getString(R.string.summary_check_it, s.checkIt) else "")
        return NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(openApp(context, 0))
            .build()
    }

    fun repairProgress(context: Context, done: Int, total: Int, name: String?): Notification {
        val r = localized(context)
        val stop = PendingIntent.getService(context, 1,
            Intent(context, BatchService::class.java).setAction(BatchService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return sticky(NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(r.getString(R.string.notif_repair_progress_title, done, total))
            .setContentText(name ?: r.getString(R.string.notif_starting))
            .setProgress(total, done, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context, 0))
            .setDeleteIntent(broadcast(context, 10, ACTION_PROGRESS_DELETED))
            .addAction(0, r.getString(R.string.stop), stop)
            .build())
    }

    fun repairSummaryText(r: android.content.res.Resources, s: RepairManager.Report): String {
        val parts = ArrayList<String>()
        parts.add(r.getString(R.string.repair_sum_repaired, s.repaired))
        if (s.unrecoverable.isNotEmpty()) parts.add(r.getString(R.string.repair_sum_unrecoverable, s.unrecoverable.size))
        if (s.wrongExtension.isNotEmpty()) parts.add(r.getString(R.string.repair_sum_wrong_ext, s.wrongExtension.size))
        if (s.failed.isNotEmpty()) parts.add(r.getString(R.string.repair_sum_failed, s.failed.size))
        return parts.joinToString(" · ")
    }

    fun repairDone(context: Context, s: RepairManager.Report): Notification {
        val r = localized(context)
        val title = r.getString(if (s.stopped) R.string.notif_stopped_title else R.string.notif_repair_done_title)
        val text = repairSummaryText(r, s)
        return NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(openApp(context, 0))
            .build()
    }

    fun lyricsProgress(context: Context, done: Int, total: Int, name: String?): Notification {
        val r = localized(context)
        val stop = PendingIntent.getService(context, 1,
            Intent(context, BatchService::class.java).setAction(BatchService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return sticky(NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(r.getString(R.string.notif_lyrics_progress_title, done, total))
            .setContentText(name ?: r.getString(R.string.notif_starting))
            .setProgress(total, done, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context, 0))
            .setDeleteIntent(broadcast(context, 10, ACTION_PROGRESS_DELETED))
            .addAction(0, r.getString(R.string.stop), stop)
            .build())
    }

    fun lyricsDone(context: Context, s: LyricsConvertManager.Summary): Notification {
        val r = localized(context)
        val title = r.getString(if (s.stopped) R.string.notif_stopped_title else R.string.notif_lyrics_done_title)
        val text = lyricsSummaryText(r, s)
        return NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(openApp(context, 0))
            .build()
    }

    fun lyricsSummaryText(r: android.content.res.Resources, s: LyricsConvertManager.Summary): String {
        val parts = ArrayList<String>()
        if (s.mode == LyricsConvertManager.Mode.TO_LRC) {
            parts.add(r.getString(R.string.summary_lyrics_converted, s.converted))
            parts.add(r.getString(R.string.summary_lyrics_already_synced, s.alreadySynced))
            parts.add(r.getString(R.string.summary_lyrics_not_found, s.notFound))
        } else if (s.mode == LyricsConvertManager.Mode.CLEAN_STAMPS) {
            parts.add(r.getString(R.string.summary_stamps_cleaned, s.converted))
            parts.add(r.getString(R.string.summary_stamps_already_clean, s.alreadyPlain))
        } else {
            parts.add(r.getString(R.string.summary_lyrics_converted_plain, s.converted))
            parts.add(r.getString(R.string.summary_lyrics_already_plain, s.alreadyPlain))
        }
        if (s.failed > 0) parts.add(r.getString(R.string.summary_lyrics_failed, s.failed))
        return parts.joinToString(" · ")
    }

    fun translateProgress(context: Context, done: Int, total: Int, name: String?, mode: LyricsTranslateManager.Mode): Notification {
        val r = localized(context)
        val stop = PendingIntent.getService(context, 1,
            Intent(context, BatchService::class.java).setAction(BatchService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val titleRes = when (mode) {
            LyricsTranslateManager.Mode.REMOVE -> R.string.progress_remove_tr
            LyricsTranslateManager.Mode.RELAYOUT -> R.string.progress_relayout
            else -> R.string.notif_translate_progress_title
        }
        return sticky(NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(r.getString(titleRes, done, total))
            .setContentText(name ?: r.getString(R.string.notif_starting))
            .setProgress(total, done, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openApp(context, 0))
            .setDeleteIntent(broadcast(context, 10, ACTION_PROGRESS_DELETED))
            .addAction(0, r.getString(R.string.stop), stop)
            .build())
    }

    fun translateDone(context: Context, s: LyricsTranslateManager.Summary): Notification {
        val r = localized(context)
        val titleRes = when {
            s.stopped -> R.string.notif_stopped_title
            s.mode == LyricsTranslateManager.Mode.REMOVE -> R.string.notif_remove_tr_done_title
            s.mode == LyricsTranslateManager.Mode.RELAYOUT -> R.string.notif_relayout_done_title
            else -> R.string.notif_translate_done_title
        }
        val text = translateSummaryText(r, s)
        return NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(r.getString(titleRes)).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(openApp(context, 0))
            .build()
    }

    fun translateSummaryText(r: android.content.res.Resources, s: LyricsTranslateManager.Summary): String {
        val parts = ArrayList<String>()
        when (s.mode) {
            LyricsTranslateManager.Mode.TRANSLATE -> {
                parts.add(r.getString(R.string.summary_translated, s.converted))
                parts.add(r.getString(R.string.summary_already_translated, s.already))
                parts.add(r.getString(R.string.summary_translate_skipped, s.skipped))
            }
            LyricsTranslateManager.Mode.RELAYOUT -> {
                parts.add(r.getString(R.string.summary_relayouted, s.converted))
                parts.add(r.getString(R.string.summary_relayout_already, s.already))
                parts.add(r.getString(R.string.summary_translate_skipped, s.skipped))
            }
            else -> {
                parts.add(r.getString(R.string.summary_translations_removed, s.converted))
                parts.add(r.getString(R.string.summary_no_translation, s.already + s.skipped))
            }
        }
        if (s.failed > 0) parts.add(r.getString(R.string.summary_lyrics_failed, s.failed))
        return parts.joinToString(" · ")
    }

    /** True when the app can read (and on Android ≤10 write) audio without asking anything in the UI. */
    fun hasMediaAccess(context: Context): Boolean {
        val read = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        val ok = ContextCompat.checkSelfPermission(context, read) == PackageManager.PERMISSION_GRANTED
        val write = Build.VERSION.SDK_INT >= 30 || ContextCompat.checkSelfPermission(context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        return ok && write
    }

    private fun idle(context: Context): Notification {
        val r = localized(context)
        // Android 11+ needs the system write-consent dialog, which only an activity can show: open the app.
        // Android 8–10 can write directly, so the action starts the batch in the background.
        val fixAll = if (Build.VERSION.SDK_INT >= 30 || !hasMediaAccess(context)) openApp(context, 20, fixMissing = true)
                     else broadcast(context, 21, ACTION_FIX_ALL)
        return sticky(NotificationCompat.Builder(context, CHANNEL_IDLE)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(r.getString(R.string.notif_idle_title))
            .setContentText(r.getString(R.string.notif_idle_text))
            .setOngoing(true).setSilent(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openApp(context, 0))
            .setDeleteIntent(broadcast(context, 22, ACTION_IDLE_DELETED))
            .addAction(0, r.getString(R.string.notif_fix_all), fixAll)
            .build())
    }

    /** Shows the idle notification when the setting is on and no batch runs; removes it otherwise. */
    fun refreshIdle(context: Context) {
        val ctx = context.applicationContext
        createChannels(ctx)
        if (Settings(ctx).alwaysNotify && !BatchService.anyJobRunning()) post(ctx, ID_IDLE, idle(ctx))
        else NotificationManagerCompat.from(ctx).cancel(ID_IDLE)
    }
}

/** Internal notification actions (not exported): swipe re-post and the background "Fix all" on Android ≤10. */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Notifications.ACTION_PROGRESS_DELETED -> {
                if (BatchService.anyJobRunning()) Notifications.repostProgress(context)
                else Notifications.refreshIdle(context)
            }
            Notifications.ACTION_IDLE_DELETED -> Notifications.refreshIdle(context)
            Notifications.ACTION_FIX_ALL -> {
                if (BatchManager.running.value) return
                val app = context.applicationContext
                val pending = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        RejectedMarks.load(app)
                        CheckItMarks.load(app)
                        val missing = runCatching { MusicRepository.load(app) }.getOrDefault(emptyList())
                            .filter { it.missingInfo && FixedMarks.lookup(app, it) == null && !RejectedMarks.has(it) && !CheckItMarks.has(it) }
                        if (missing.isNotEmpty() && !BatchManager.running.value) {
                            BatchManager.pending = missing
                            BatchService.start(app)
                        }
                    } finally { pending.finish() }
                }
            }
        }
    }
}

/** Restores the idle notification after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Notifications.refreshIdle(context)
        }
    }
}
