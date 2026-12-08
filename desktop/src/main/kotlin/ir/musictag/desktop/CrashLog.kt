package ir.musictag.desktop

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Crash / error log: ~/Library/Logs/MusicTagFixer/last-crash.txt on macOS (~/.config/music-tag-fixer/logs elsewhere).
 * Fatal errors (uncaught, or thrown while drawing the window) overwrite last-crash.txt and are shown in a dialog with
 * a Copy button; handled background errors go to errors.txt (kept small).
 */
object CrashLog {
    val dir: File get() = (System.getProperty("mtf.log.dir") ?: System.getenv("MTF_LOG_DIR"))?.let { File(it) } ?: if (isMac())
        File(System.getProperty("user.home"), "Library/Logs/MusicTagFixer")
    else File(System.getProperty("user.home"), ".config/music-tag-fixer/logs")

    val crashFile: File get() = File(dir, "last-crash.txt")
    private val errorsFile: File get() = File(dir, "errors.txt")

    private fun isMac() = System.getProperty("os.name").orEmpty().lowercase().contains("mac")

    fun report(e: Throwable, thread: String = Thread.currentThread().name): String = buildString {
        append("Music Tag Fixer (Mac) ").append(AppModel.APP_VERSION).append('\n')
        append("Time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date())).append('\n')
        append("OS: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.version"))
            .append(" (").append(System.getProperty("os.arch")).append(")\n")
        append("Java: ").append(System.getProperty("java.version")).append('\n')
        append("Thread: ").append(thread).append("\n\n")
        append(e.stackTraceToString())
    }

    /** Writes last-crash.txt; returns the report text. Never throws. */
    fun write(e: Throwable, thread: String = Thread.currentThread().name): String {
        val text = runCatching { report(e, thread) }.getOrElse { e.toString() }
        runCatching { dir.mkdirs(); crashFile.writeText(text) }
        System.err.println(text)
        return text
    }

    fun writeNonFatal(e: Throwable) {
        runCatching {
            dir.mkdirs()
            val f = errorsFile
            if (f.length() > 512 * 1024) f.delete()
            f.appendText(report(e) + "\n\n")
        }
    }

    fun lastCrash(): String? = runCatching { crashFile.takeIf { it.isFile }?.readText() }.getOrNull()

    /** Uncaught exceptions on any thread: log, then show the Swing error dialog (the app keeps running). */
    fun install() {
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            val text = write(e, t.name)
            if (e is ThreadDeath) return@setDefaultUncaughtExceptionHandler
            if (!java.awt.GraphicsEnvironment.isHeadless()) javax.swing.SwingUtilities.invokeLater { showDialog(text) }
        }
    }

    fun showDialog(text: String) {
        runCatching {
            val area = javax.swing.JTextArea(text, 18, 80).apply { isEditable = false; lineWrap = false }
            val scroll = javax.swing.JScrollPane(area)
            val options = arrayOf(S.copy, S.close)
            val r = javax.swing.JOptionPane.showOptionDialog(
                null, arrayOf<Any>(S.crashMessage.format(crashFile.absolutePath), scroll), S.crashTitle,
                javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.ERROR_MESSAGE, null, options, options[1],
            )
            if (r == 0) copy(text)
        }
    }

    fun copy(text: String) {
        runCatching {
            java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
        }
    }
}
