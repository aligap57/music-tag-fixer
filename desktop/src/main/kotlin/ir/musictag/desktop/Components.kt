package ir.musictag.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Decoded, downscaled covers keyed by path + write version (LRU). */
object Thumbs {
    private val cache = object : LinkedHashMap<String, ImageBitmap?>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>?) = size > 400
    }

    fun key(item: SongItem, px: Int) = "${item.file.path}#${item.version}#$px"
    fun get(k: String): ImageBitmap? = synchronized(cache) { cache[k] }
    fun has(k: String) = synchronized(cache) { cache.containsKey(k) }
    fun put(k: String, v: ImageBitmap?) = synchronized(cache) { cache[k] = v }

    fun decode(bytes: ByteArray, px: Int): ImageBitmap? = runCatching {
        val img = org.jetbrains.skia.Image.makeFromEncoded(bytes)
        if (px <= 0 || (img.width <= px && img.height <= px)) return@runCatching img.toComposeImageBitmap()
        val scale = px.toFloat() / maxOf(img.width, img.height)
        val w = (img.width * scale).toInt().coerceAtLeast(1); val h = (img.height * scale).toInt().coerceAtLeast(1)
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(img, org.jetbrains.skia.Rect.makeWH(img.width.toFloat(), img.height.toFloat()),
            org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), org.jetbrains.skia.SamplingMode.LINEAR, null, true)
        surface.makeImageSnapshot().toComposeImageBitmap()
    }.getOrNull()
}

@Composable
fun SongCover(item: SongItem?, size: Dp, shape: Shape = RoundedCornerShape(8.dp), px: Int = 96) {
    var bmp by remember(item?.id, item?.version) { mutableStateOf(item?.let { Thumbs.get(Thumbs.key(it, px)) }) }
    LaunchedEffect(item?.id, item?.version, item?.hasCover) {
        if (item == null || !item.hasCover) { bmp = null; return@LaunchedEffect }
        val k = Thumbs.key(item, px)
        if (Thumbs.has(k)) { bmp = Thumbs.get(k); return@LaunchedEffect }
        val b = withContext(Dispatchers.IO) {
            runCatching { org.jaudiotagger.audio.AudioFileIO.read(item.file).tag?.firstArtwork?.binaryData }.getOrNull()?.let { Thumbs.decode(it, px) }
        }
        Thumbs.put(k, b); bmp = b
    }
    CoverBox(bmp, size, shape, item?.title)
}

@Composable
fun CoverBox(bmp: ImageBitmap?, size: Dp, shape: Shape, label: String?) {
    if (bmp != null) {
        Image(bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(shape))
    } else {
        val c = MaterialTheme.colorScheme
        Box(
            Modifier.size(size).clip(shape).background(Brush.linearGradient(listOf(c.primaryContainer, c.secondaryContainer))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                (label?.trim()?.firstOrNull()?.uppercase() ?: "♪"), color = c.onPrimaryContainer,
                fontSize = (size.value * 0.38f).sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun BytesCover(bytes: ByteArray?, size: Dp, shape: Shape, label: String?, px: Int = 640) {
    val bmp = remember(bytes) { bytes?.let { Thumbs.decode(it, px) } }
    CoverBox(bmp, size, shape, label)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, modifier = modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
fun BackButton(onClick: () -> Unit, tint: Color = MaterialTheme.colorScheme.onSurface, label: String? = S.back) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, S.back, tint = tint, modifier = Modifier.size(18.dp))
        if (label != null) {
            Spacer(Modifier.width(4.dp))
            Text(label, color = tint, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).darkMetallicBorder(MaterialTheme.shapes.large),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onChange)
    }
}

@Composable
fun StatusChip(text: String, color: Color) {
    Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(50)) {
        Text(text, color = color, style = MaterialTheme.typography.labelMedium, maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

@Composable
fun FixedBadge() {
    val c = LocalStatusColors.current.success
    Box(Modifier.size(20.dp).clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.Check, S.alreadyFixed, tint = c, modifier = Modifier.size(14.dp))
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { Button(onClick = { onConfirm(); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.cancel) } },
    )
}

@Composable
fun TextInputDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions.Default, keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) { onConfirm(text.trim()); onDismiss() } }))
        },
        confirmButton = { Button(enabled = text.isNotBlank(), onClick = { onConfirm(text.trim()); onDismiss() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(S.cancel) } },
    )
}

@Composable
fun EmptyState(title: String, sub: String? = null, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        if (sub != null) {
            Spacer(Modifier.height(6.dp))
            Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

/** Media controls, seek bars and times keep left-to-right order in Persian too (Material guidance; same as Android). */
@Composable
fun Ltr(content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr, content = content)
}

fun formatTime(ms: Long): String {
    if (ms < 0) return "0:00"
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

private fun isMac() = System.getProperty("os.name").orEmpty().lowercase().contains("mac")

fun pickFolder(title: String): File? {
    if (isMac()) {
        System.setProperty("apple.awt.fileDialogForDirectories", "true")
        try {
            val d = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD)
            d.isVisible = true
            val f = d.file ?: return null
            return File(d.directory, f)
        } finally { System.setProperty("apple.awt.fileDialogForDirectories", "false") }
    }
    val chooser = javax.swing.JFileChooser().apply {
        fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
        dialogTitle = title
    }
    return if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

fun pickFiles(title: String, exts: Set<String>, multiple: Boolean = true): List<File> {
    val d = java.awt.FileDialog(null as java.awt.Frame?, title, java.awt.FileDialog.LOAD)
    d.isMultipleMode = multiple
    d.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in exts }
    d.isVisible = true
    return d.files?.toList().orEmpty()
}

fun revealInFinder(f: File) {
    runCatching {
        val desk = java.awt.Desktop.getDesktop()
        if (desk.isSupported(java.awt.Desktop.Action.BROWSE_FILE_DIR)) desk.browseFileDirectory(f)
        else desk.open(f.parentFile)
    }
}

fun openFolder(f: File) { runCatching { f.mkdirs(); java.awt.Desktop.getDesktop().open(f) } }

/** Window-level shortcuts that do not steal keys from text fields (onKeyEvent runs after the focused field). */
fun handleKey(model: AppModel, e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val mod = e.isMetaPressed || e.isCtrlPressed
    val p = model.player
    return when {
        e.key == Key.Spacebar && !mod && !FocusState.inText -> { p.toggle(); true }
        mod && e.key == Key.DirectionRight -> { p.next(); true }
        mod && e.key == Key.DirectionLeft -> { p.previous(); true }
        e.key == Key.F8 -> { p.toggle(); true }
        e.key == Key.F9 -> { p.next(); true }
        e.key == Key.F7 -> { p.previous(); true }
        mod && e.key == Key.F -> { model.navigateTo(Section.LIBRARY); model.focusSearch++; true }
        (e.key == Key.Escape && !FocusState.inText && model.canGoBack) -> { model.goBack() }
        (mod && e.key == Key.LeftBracket && model.canGoBack) -> { model.goBack() }
        else -> false
    }
}

/** True while a text field has keyboard focus (so Space types instead of play / pause). */
object FocusState { @Volatile var inText = false }

fun Modifier.trackTextFocus(): Modifier = this.onFocusChanged { FocusState.inText = it.isFocused }
