package ir.musictag.app

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Remembers the last uncaught exception (any thread, also the services) in filesDir/last-crash.txt, so the real stack
 * trace can be read in Settings → "آخرین خطا" after the app closed. Never throws; the previous handler still runs.
 */
object CrashLog {
    private const val FILE = "last-crash.txt"
    private const val MAX_CHARS = 20_000
    @Volatile private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(app, "Uncaught exception in thread \"${thread.name}\"", error) }
            if (previous != null) previous.uncaughtException(thread, error)
            else { android.os.Process.killProcess(android.os.Process.myPid()); System.exit(10) }
        }
    }

    /** A caught problem worth keeping (e.g. a startup step that was skipped): same file, not a crash. */
    fun note(ctx: Context, what: String, error: Throwable) {
        runCatching { write(ctx.applicationContext, "Handled: $what", error) }
    }

    fun read(ctx: Context): String? = runCatching {
        File(ctx.filesDir, FILE).takeIf { it.isFile && it.length() > 0 }?.readText()
    }.getOrNull()

    fun clear(ctx: Context) { runCatching { File(ctx.filesDir, FILE).delete() } }

    internal fun format(header: String, error: Throwable, now: Long = System.currentTimeMillis()): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(now))
        val text = buildString {
            appendLine(header)
            appendLine("Time: $time")
            appendLine("App: ${BuildConfigInfo.version} (${BuildConfigInfo.code})")
            appendLine("Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
            appendLine()
            append(sw.toString())
        }
        return if (text.length > MAX_CHARS) text.take(MAX_CHARS) + "\n…" else text
    }

    private fun write(ctx: Context, header: String, error: Throwable) {
        File(ctx.filesDir, FILE).writeText(format(header, error))
    }
}

/** versionName / versionCode without BuildConfig (the project does not generate it). */
object BuildConfigInfo {
    @Volatile var version: String = "?"
    @Volatile var code: Long = 0
    fun load(ctx: Context) {
        runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            version = pi.versionName ?: "?"
            code = if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }
    }
}
