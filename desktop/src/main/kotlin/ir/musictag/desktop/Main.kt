package ir.musictag.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application

fun main() = application {
    val model = remember { AppModel() }
    DisposableEffect(Unit) { onDispose { model.dispose() } }
    Window(
        onCloseRequest = {
            model.dispose()
            exitApplication()
        },
        title = S.appName,
        state = WindowState(size = DpSize(1100.dp, 740.dp)),
        icon = painterResource("icon.png"),
    ) {
        AppTheme { App(model, window) }
    }
}
