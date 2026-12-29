package ir.musictag.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.musictag.app.PlayerIcons
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.io.File

@Composable
fun App(model: AppModel, window: java.awt.Window) {
    LaunchedEffect(Unit) {
        window.dropTarget = object : DropTarget() {
            override fun drop(evt: DropTargetDropEvent) {
                evt.acceptDrop(DnDConstants.ACTION_COPY)
                val files = runCatching {
                    @Suppress("UNCHECKED_CAST")
                    evt.transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<File>
                }.getOrNull().orEmpty()
                evt.dropComplete(true)
                if (files.isNotEmpty()) javax.swing.SwingUtilities.invokeLater { model.addPaths(files) }
            }
        }
        if (model.folders.isNotEmpty() && model.songs.isEmpty()) model.reload()
        if (SelfTest.enabled) SelfTest.run(model, window)
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Row(Modifier.fillMaxSize()) {
            Sidebar(model)
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (model.section) {
                        Section.LIBRARY -> LibraryScreen(model)
                        Section.PLAYER -> PlayerScreen(model)
                        Section.PLAYLISTS -> PlaylistsScreen(model)
                        Section.TOOLS -> ToolsScreen(model)
                        Section.SETTINGS -> SettingsScreen(model)
                    }
                    SnackbarHost(model)
                }
                AnimatedVisibility(
                    model.player.current != null && model.section != Section.PLAYER,
                    enter = slideInVertically { it }, exit = slideOutVertically { it },
                ) { MiniPlayer(model) }
            }
        }
    }
    RenameFromTagsDialog(model)
    model.error?.let { ErrorDialog(it) { model.error = null } }
}

@Composable
private fun Sidebar(model: AppModel) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxHeight().width(208.dp).background(c.surfaceContainerLow).padding(horizontal = 12.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 6.dp, bottom = 18.dp)) {
            androidx.compose.foundation.Image(painterResource("icon.png"), null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(S.appName, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(S.forMac, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant)
            }
        }
        NavItem(Icons.Filled.Home, S.library, model.section == Section.LIBRARY, badge = model.songs.size.takeIf { it > 0 }?.toString()) { model.navigateTo(Section.LIBRARY) }
        NavItem(Icons.Filled.PlayArrow, S.player, model.section == Section.PLAYER) { model.navigateTo(Section.PLAYER) }
        NavItem(Icons.AutoMirrored.Filled.List, S.playlists, model.section == Section.PLAYLISTS,
            badge = model.playlists.lists.size.takeIf { it > 0 }?.toString()) { model.navigateTo(Section.PLAYLISTS) }
        NavItem(Icons.Filled.Build, S.tools, model.section == Section.TOOLS) { model.navigateTo(Section.TOOLS) }
        Spacer(Modifier.weight(1f))
        if (model.running) {
            Card(colors = CardDefaults.cardColors(containerColor = c.primaryContainer), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(S.fixing.format(model.progress.first, model.progress.second), style = MaterialTheme.typography.labelLarge, color = c.onPrimaryContainer)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { if (model.progress.second == 0) 0f else model.progress.first.toFloat() / model.progress.second },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    model.currentName?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = c.onPrimaryContainer, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
        }
        NavItem(Icons.Filled.Settings, S.settings, model.section == Section.SETTINGS) { model.navigateTo(Section.SETTINGS) }
    }
}

@Composable
private fun NavItem(icon: ImageVector, label: String, selected: Boolean, badge: String? = null, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val bg = if (selected) c.secondaryContainer else Color.Transparent
    val fg = if (selected) c.onSecondaryContainer else c.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = fg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        if (badge != null) Text(badge, color = fg.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun BoxScope.SnackbarHost(model: AppModel) {
    val msg = model.snackbar ?: return
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 6.dp,
        modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).widthIn(max = 640.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
            Text(msg, color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
            IconButton(onClick = { model.snackbar = null }) {
                Icon(Icons.Filled.Close, S.close, tint = MaterialTheme.colorScheme.inverseOnSurface)
            }
        }
    }
}

@Composable
fun ErrorDialog(info: ErrorInfo, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(S.errorTitle) },
        text = {
            Column(Modifier.widthIn(max = 620.dp)) {
                Text(info.title, style = MaterialTheme.typography.bodyLarge)
                if (info.detail.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(10.dp)) {
                        SelectionContainer {
                            Text(info.detail, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(10.dp))
                        }
                    }
                    Text(S.errorLogged.format(CrashLog.dir.absolutePath), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text(S.close) } },
        dismissButton = {
            TextButton(onClick = { CrashLog.copy(info.title + "\n\n" + info.detail) }) { Text(S.copy) }
        },
    )
}

@Composable
fun MiniPlayer(model: AppModel) {
    val p = model.player
    val item = p.current ?: return
    val c = MaterialTheme.colorScheme
    Surface(color = c.surfaceContainerHigh, tonalElevation = 2.dp) {
        Column {
            val frac = if (p.durationMs > 0) (p.positionMs.toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(3.dp), trackColor = c.surfaceContainerHighest)
            Row(
                Modifier.fillMaxWidth().clickable { model.navigateTo(Section.PLAYER, tab = 0) }.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SongCover(item, 46.dp, RoundedCornerShape(10.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.artist.ifBlank { item.displayName }, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Ltr { Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${formatTime(p.positionMs)} / ${formatTime(p.durationMs)}", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                IconButton(onClick = { p.previous() }) { Icon(PlayerIcons.SkipPrevious, S.previous) }
                FilledIconButton(onClick = { p.toggle() }, modifier = Modifier.size(44.dp)) {
                    Icon(if (p.playing) PlayerIcons.Pause else Icons.Filled.PlayArrow, if (p.playing) S.pause else S.play)
                }
                IconButton(onClick = { p.next() }) { Icon(PlayerIcons.SkipNext, S.next) }
                } }
            }
        }
    }
}
