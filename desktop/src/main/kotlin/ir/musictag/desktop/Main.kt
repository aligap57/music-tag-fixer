package ir.musictag.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import kotlin.system.exitProcess

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    System.setProperty("http.keepAlive", "true")
    System.setProperty("http.maxConnections", "16")
    if (System.getenv("MTF_SOFTWARE_RENDER") == "1") System.setProperty("skiko.renderApi", "SOFTWARE")
    CrashLog.install()
    try {
        val settings = SettingsStore()
        I18n.lang = settings.language
        application {
            val model = remember { AppModel(settings) }
            DisposableEffect(Unit) { onDispose { model.dispose() } }
            // An exception while composing / drawing: write last-crash.txt and show it instead of vanishing.
            CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides WindowExceptionHandlerFactory { _ ->
                WindowExceptionHandler { e ->
                    val text = CrashLog.write(e, "ui")
                    CrashLog.showDialog(text)
                    model.dispose()
                    exitProcess(1)
                }
            }) {
                Window(
                    onCloseRequest = {
                        model.dispose()
                        exitApplication()
                    },
                    title = S.appName,
                    state = WindowState(size = DpSize(1240.dp, 800.dp)),
                    icon = painterResource("icon.png"),
                    onKeyEvent = { handleKey(model, it) },
                ) {
                    window.minimumSize = java.awt.Dimension(980, 640)
                    AppTheme(model.theme, I18n.lang, model.accent) { App(model, window) }
                }
            }
        }
    } catch (e: Throwable) {
        val text = CrashLog.write(e, "main")
        CrashLog.showDialog(text)
        exitProcess(1)
    }
}
