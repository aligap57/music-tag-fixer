package ir.musictag.app

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Crash reporting that works even when the app dies before showing any screen:
 * the report is written to the app's files, to Downloads/MusicTagFixer-crash.txt (so it can be found and sent
 * with any file manager) and shown by [CrashReportActivity], a plain-View screen in its own process that does not
 * depend on Compose, the theme, fonts or any app state. If it cannot open right after the crash, the next launch opens it.
 */
object CrashReporter {
    const val FILE = "last-crash.txt"
    private const val PENDING = "last-crash.pending"

    fun install(app: Application) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val report = build(app, thread, error)
                File(app.filesDir, FILE).writeText(report)
                File(app.filesDir, PENDING).writeText("1")
                saveToDownloads(app, report)
                // May be refused (background start) – then the next launch shows it.
                app.startActivity(Intent(app, CrashReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra(CrashReportActivity.EXTRA_REPORT, report))
                Thread.sleep(400)
            }
            prev?.uncaughtException(thread, error)
        }
    }

    fun build(ctx: Context, thread: Thread?, error: Throwable): String {
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { "${it.versionName} (${it.longVersionCode})" } }.getOrDefault("?")
        val sb = StringBuilder()
        sb.append("Music Tag Fixer ").append(version).append('\n')
        sb.append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ").append(Build.VERSION.RELEASE)
            .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("Thread: ").append(thread?.name).append("   Time: ").append(java.util.Date()).append("\n\n")
        sb.append(error.stackTraceToString())
        return sb.toString().take(30_000)
    }

    private fun saveToDownloads(ctx: Context, report: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "MusicTagFixer-crash.txt")
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val r = ctx.contentResolver
                // Replace the file of a previous crash, if this app owns it.
                runCatching { r.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME}=?",
                    arrayOf("MusicTagFixer-crash.txt", ctx.packageName)) }
                val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return
                r.openOutputStream(uri)?.use { it.write(report.toByteArray()) }
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs(); File(dir, "MusicTagFixer-crash.txt").writeText(report)
            }
        }
    }

    fun pendingReport(ctx: Context): String? = runCatching {
        if (File(ctx.filesDir, PENDING).exists()) File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText() else null
    }.getOrNull()

    fun markSeen(ctx: Context) { runCatching { File(ctx.filesDir, PENDING).delete() } }

    /** Called at the very start of MainActivity: if the previous run crashed, show its report first. */
    fun showPendingIfAny(activity: Activity) {
        val report = pendingReport(activity) ?: return
        runCatching { activity.startActivity(Intent(activity, CrashReportActivity::class.java).putExtra(CrashReportActivity.EXTRA_REPORT, report)) }
    }
}

/** Plain-View crash screen (no Compose, no app theme): shows the stack trace with Copy / Share. Runs in the ":crash" process. */
class CrashReportActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra(EXTRA_REPORT) ?: runCatching { File(filesDir, CrashReporter.FILE).readText() }.getOrNull() ?: "?"
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); setPadding(px(16), px(32), px(16), px(16))
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.crash_title); setTextColor(Color.WHITE); textSize = 20f; setTypeface(typeface, Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.crash_hint); setTextColor(Color.LTGRAY); textSize = 14f; setPadding(0, px(8), 0, px(12))
        })
        val trace = TextView(this).apply {
            text = report; setTextColor(Color.rgb(0xE0, 0xE0, 0xE0)); textSize = 11f; typeface = Typeface.MONOSPACE
            setTextIsSelectable(true); layoutDirection = View.LAYOUT_DIRECTION_LTR; textDirection = View.TEXT_DIRECTION_LTR; gravity = Gravity.START
        }
        root.addView(ScrollView(this).apply { addView(trace); setBackgroundColor(Color.rgb(0x16, 0x16, 0x18)); setPadding(px(8), px(8), px(8), px(8)) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(12), 0, 0) }
        fun btn(label: Int, onClick: () -> Unit) = Button(this).apply {
            text = getString(label); isAllCaps = false; maxLines = 1; setOnClickListener { onClick() }
        }.also { row.addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        btn(R.string.crash_copy) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("crash", report))
            Toast.makeText(this, R.string.crash_copied, Toast.LENGTH_SHORT).show()
        }
        btn(R.string.crash_share) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Music Tag Fixer crash").putExtra(Intent.EXTRA_TEXT, report), null))
        }
        btn(R.string.crash_close) { CrashReporter.markSeen(this); finishAndRemoveTask() }
        root.addView(row)
        setContentView(root)
    }

    override fun onStop() { super.onStop(); CrashReporter.markSeen(this) }

    companion object { const val EXTRA_REPORT = "report" }
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
    }
}
