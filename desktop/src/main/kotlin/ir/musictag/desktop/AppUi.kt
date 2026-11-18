package ir.musictag.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import ir.musictag.core.ShazamRateLimiter
import ir.musictag.core.TrackInfo
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import org.jetbrains.skia.Image as SkiaImage

@Composable
fun App(model: AppModel, window: java.awt.Window?) {
    LaunchedEffect(window) {
        if (window == null) return@LaunchedEffect
        window.dropTarget = object : DropTarget() {
            override fun drop(evt: DropTargetDropEvent) {
                evt.acceptDrop(DnDConstants.ACTION_COPY)
                val data = runCatching {
                    evt.transferable.getTransferData(DataFlavor.javaFileListFlavor)
                }.getOrNull()
                @Suppress("UNCHECKED_CAST")
                val files = (data as? List<File>).orEmpty()
                evt.dropComplete(true)
                if (files.isNotEmpty()) SwingUtilities.invokeLater { model.addPaths(files) }
            }
        }
    }
    Surface(Modifier.fillMaxSize(), color = PurpleBg) {
        Column(Modifier.fillMaxSize()) {
            TopBar(model)
            if (model.songs.isEmpty()) {
                EmptyDrop(model, Modifier.weight(1f).fillMaxWidth())
            } else {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    SongList(model, Modifier.weight(1.15f).fillMaxHeight())
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Color(0x22FFFFFF)))
                    DetailPane(model, Modifier.weight(1f).fillMaxHeight())
                }
                model.globalMessage?.let { ErrorBanner(it) { model.globalMessage = null } }
            }
            BottomBar(model)
        }
        if (model.settingsOpen) SettingsDialog(model)
    }
}

@Composable
private fun TopBar(model: AppModel) {
    Row(
        Modifier.fillMaxWidth().background(PurpleSurface).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(S.appName, style = MaterialTheme.typography.titleLarge, color = Accent, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { pickFolder()?.let { model.pickFolder(it) } }, enabled = !model.running) {
            Text(S.pickFolder)
        }
        OutlinedButton(onClick = { pickFiles()?.let { model.addPaths(it) } }, enabled = !model.running) {
            Text(S.addFiles)
        }
        IconButton(onClick = { model.settingsOpen = true }) {
            Icon(Icons.Default.Settings, contentDescription = S.settings, tint = Accent)
        }
    }
}

@Composable
private fun EmptyDrop(model: AppModel, modifier: Modifier) {
    Box(
        modifier.padding(24.dp).clip(RoundedCornerShape(16.dp))
            .border(1.dp, Accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .clickable(enabled = !model.running) { pickFolder()?.let { model.pickFolder(it) } },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Text(S.dropHint, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(S.formats, style = MaterialTheme.typography.bodyMedium)
            model.globalMessage?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = Danger, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SongList(model: AppModel, modifier: Modifier) {
    LazyColumn(modifier.background(PurpleBg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(model.songs, key = { it.file.absolutePath }) { item ->
            val selected = model.selected === item
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (selected) AccentDim else PurpleCard)
                    .clickable { model.selected = item }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CoverThumb(item.proposed?.coverData ?: item.current.coverData)
                Column(Modifier.weight(1f)) {
                    Text(item.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val info = item.proposed?.takeIf { it.identified() } ?: item.current
                    val line = listOfNotNull(info.artist, info.title).joinToString(" — ").ifBlank { "—" }
                    Text(line, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (item.status == SongStatus.Error && item.message.isNotBlank() && item.message != S.error) {
                        Text(item.message, color = Danger, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(statusLabel(item), color = statusColor(item.status), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ErrorBanner(text: String, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Danger.copy(alpha = 0.18f)).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Danger, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = S.close, tint = Danger) }
    }
}

@Composable
private fun DetailPane(model: AppModel, modifier: Modifier) {
    val item = model.selected
    Column(modifier.background(PurpleSurface).padding(16.dp).verticalScroll(rememberScrollState())) {
        if (item == null) {
            Text(S.ready, style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CoverThumb(item.proposed?.coverData ?: item.current.coverData, 96)
            Column(Modifier.weight(1f)) {
                Text(item.displayName, style = MaterialTheme.typography.titleMedium)
                Text(item.message.ifBlank { statusLabel(item) }, color = statusColor(item.status))
                item.reviewReason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Warning) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Fields(S.current, item.current)
        val proposed = item.proposed
        if (proposed != null && proposed.identified()) {
            Spacer(Modifier.height(12.dp))
            Fields(S.proposed, proposed, proposed.source)
            if (item.status == SongStatus.Review || item.status == SongStatus.Idle) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = { model.applyOne(item, proposed) }) { Text(S.applyOne) }
            }
            if (item.candidates.size > 1) {
                Spacer(Modifier.height(8.dp))
                item.candidates.drop(1).forEach { c ->
                    Text("${c.artist} — ${c.title}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.clickable { item.proposed = c })
                }
            }
        }
        val lyrics = (item.proposed ?: item.current).let { it.syncedLyrics ?: it.plainLyrics }
        Spacer(Modifier.height(16.dp))
        Text(S.lyrics, style = MaterialTheme.typography.titleSmall)
        if (lyrics.isNullOrBlank()) {
            Text(S.lyricsNone, style = MaterialTheme.typography.bodyMedium)
        } else {
            val synced = (item.proposed ?: item.current).syncedLyrics != null
            if (synced) Text(S.synced, color = Accent, style = MaterialTheme.typography.labelMedium)
            Text(lyrics.take(2000), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Fields(title: String, info: TrackInfo, source: String? = null) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = Accent)
    val rows = listOf(
        S.fieldTitle to info.title,
        S.fieldArtist to info.artist,
        S.fieldAlbum to info.album,
        S.fieldYear to info.year,
        S.fieldGenre to info.genre,
    )
    rows.forEach { (k, v) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(k, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(72.dp))
            Text(v ?: "—", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        }
    }
    if (!source.isNullOrBlank()) {
        Text("${S.source}: $source", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BottomBar(model: AppModel) {
    Row(
        Modifier.fillMaxWidth().background(PurpleSurface).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val n = model.songs.size
        Text(
            if (n == 0) S.formats else "$n ${S.songsCount}" +
                model.rootFolder?.let { " · ${it.path}" }.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (model.running) {
            val (d, t) = model.progress
            Text("$d / $t", style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = { model.stop() },
                colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color(0xFF601410)),
            ) { Text(S.stop) }
        } else {
            Button(
                onClick = { model.start() },
                enabled = model.songs.isNotEmpty(),
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(S.start)
            }
        }
    }
}

@Composable
private fun SettingsDialog(model: AppModel) {
    DialogWindow(onCloseRequest = { model.saveSettings(); model.settingsOpen = false }, title = S.settings) {
        AppTheme {
            Column(Modifier.widthIn(min = 420.dp).background(PurpleBg).padding(20.dp).verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(S.settings, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { model.saveSettings(); model.settingsOpen = false }) {
                        Icon(Icons.Default.Close, contentDescription = S.close, tint = TextMain)
                    }
                }
                CheckRow(S.writeLyrics, model.writeLyrics) { model.writeLyrics = it }
                CheckRow(S.lrcInField, model.lrcInField) { model.lrcInField = it }
                CheckRow(S.fullScanLong, model.fullScanLong) { model.fullScanLong = it }
                Spacer(Modifier.height(12.dp))
                Text(S.shazamSpeed, style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { model.manualEnabled = false }) {
                        Text(S.auto, color = if (!model.manualEnabled) Accent else TextMuted)
                    }
                    TextButton(onClick = { model.manualEnabled = true }) {
                        Text(S.manual, color = if (model.manualEnabled) Accent else TextMuted)
                    }
                }
                if (model.manualEnabled) {
                    LabelSlider("${S.requests}: ${model.manualBurst}", model.manualBurst.toFloat(), 1f, 10f, 9) {
                        model.manualBurst = it.toInt()
                    }
                    LabelSlider("${S.windowSec}: ${model.manualWindowSec}", model.manualWindowSec.toFloat(), 10f, 120f, 110) {
                        model.manualWindowSec = it.toInt()
                    }
                    LabelSlider(
                        "${S.gapSec}: ${"%.1f".format(model.manualGapSec)}",
                        model.manualGapSec.toFloat(), 0.5f, 30f, 59,
                    ) { model.manualGapSec = (it * 10).toInt() / 10.0 }
                    val perMin = ShazamRateLimiter.perMinute(
                        model.manualBurst, model.manualWindowSec * 1000L, (model.manualGapSec * 1000).toLong(),
                    )
                    Text(S.aboutRate.format("%.1f".format(perMin)), style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(12.dp))
                Text(S.keys, style = MaterialTheme.typography.titleSmall)
                KeyField(S.acoustid, model.keys.acoustIdKey) { model.keys = model.keys.copy(acoustIdKey = it) }
                KeyField(S.audd, model.keys.auddToken) { model.keys = model.keys.copy(auddToken = it) }
                KeyField(S.acrHost, model.keys.acrHost) { model.keys = model.keys.copy(acrHost = it) }
                KeyField(S.acrKey, model.keys.acrAccessKey) { model.keys = model.keys.copy(acrAccessKey = it) }
                KeyField(S.acrSecret, model.keys.acrSecret) { model.keys = model.keys.copy(acrSecret = it) }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onChange)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun LabelSlider(label: String, value: Float, min: Float, max: Float, steps: Int, onChange: (Float) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodyMedium)
    Slider(value = value, onValueChange = onChange, valueRange = min..max, steps = steps)
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), singleLine = true)
}

@Composable
private fun CoverThumb(data: ByteArray?, size: Int = 44) {
    val bmp = remember(data) {
        data?.let { raw ->
            runCatching { SkiaImage.makeFromEncoded(raw).toComposeImageBitmap() }.getOrNull()
        }
    }
    val shape = RoundedCornerShape(6.dp)
    if (bmp != null) {
        androidx.compose.foundation.Image(bmp, contentDescription = null, modifier = Modifier.size(size.dp).clip(shape))
    } else {
        Box(Modifier.size(size.dp).clip(shape).background(AccentDim))
    }
}

private fun statusLabel(item: SongItem): String = when (item.status) {
    SongStatus.Idle -> ""
    SongStatus.Queued -> S.queued
    SongStatus.Identifying, SongStatus.Enriching, SongStatus.Confirming, SongStatus.Writing -> item.message.ifBlank { S.identifying }
    SongStatus.Done -> S.done
    SongStatus.NotFound -> S.notFound
    SongStatus.Review -> S.review
    SongStatus.CheckIt -> item.message.ifBlank { S.checkIt }
    SongStatus.Error -> S.error
    SongStatus.Stopped -> S.stopped
}

private fun statusColor(s: SongStatus): Color = when (s) {
    SongStatus.Done -> Success
    SongStatus.Error -> Danger
    SongStatus.NotFound, SongStatus.CheckIt, SongStatus.Review -> Warning
    SongStatus.Stopped -> TextMuted
    else -> Accent
}

private fun pickFolder(): File? {
    val chooser = JFileChooser().apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        dialogTitle = S.pickFolder
        isAcceptAllFileFilterUsed = true
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

private fun pickFiles(): List<File>? {
    val chooser = JFileChooser().apply {
        fileSelectionMode = JFileChooser.FILES_ONLY
        isMultiSelectionEnabled = true
        dialogTitle = S.addFiles
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFiles.toList() else null
}
