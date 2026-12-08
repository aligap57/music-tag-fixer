package ir.musictag.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** 1.51 Settings section «رنگ برنامه» / App colour: preset swatches, custom colour, wallpaper (Android 12+). */
@Composable
internal fun AccentSettingsSection(vm: MainViewModel) {
    val saved = vm.accent.value
    var customOpen by remember { mutableStateOf(false) }
    Text(stringResource(R.string.setting_accent), fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.setting_accent_desc), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(10.dp))
    val perRow = 6
    for (rowItems in AccentColor.PRESETS.chunked(perRow)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (p in rowItems) {
                val name = stringResource(p.nameRes)
                Swatch(Color(p.seed), selected = saved == p.id, label = name) { vm.setAccent(p.id) }
            }
            repeat(perRow - rowItems.size) { Spacer(Modifier.size(44.dp)) }
        }
        Spacer(Modifier.height(8.dp))
    }
    Spacer(Modifier.height(4.dp))
    val customSelected = saved.startsWith(AccentColor.CUSTOM_PREFIX)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { customOpen = true }, modifier = Modifier.weight(1f), contentPadding = PaddingValuesSmall) {
            val c = if (customSelected) AccentColor.seedOf(null, saved) else 0
            Box(Modifier.size(18.dp).clip(CircleShape)
                .background(if (customSelected) Color(c) else Color.Transparent)
                .then(if (customSelected) Modifier else Modifier.border(BorderStroke(1.25.dp, MetallicSilverBrush), CircleShape)))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.accent_custom) + if (customSelected) " ✓" else "", maxLines = 1, softWrap = false)
        }
        if (AccentColor.isWallpaperSupported()) {
            OutlinedButton(onClick = { vm.setAccent(AccentColor.WALLPAPER) }, modifier = Modifier.weight(1f), contentPadding = PaddingValuesSmall) {
                Text(stringResource(R.string.accent_wallpaper) + if (saved == AccentColor.WALLPAPER) " ✓" else "", maxLines = 1, softWrap = false)
            }
        }
    }
    if (customOpen) CustomAccentDialog(
        initial = AccentColor.seedOf(LocalContext.current, saved),
        onDismiss = { customOpen = false },
        onApply = { argb -> vm.setAccent(AccentColor.customValue(argb)); customOpen = false },
    )
}

private val PaddingValuesSmall = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp)

@Composable
private fun Swatch(color: Color, selected: Boolean, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label }
            .then(if (selected) Modifier.border(2.5.dp, Color.White, CircleShape) else Modifier.darkMetallicBorder(CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(if (selected) 32.dp else 44.dp).clip(CircleShape).background(color))
        if (selected) Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

/** Custom colour: hue / saturation / brightness sliders + hex input + live preview of the deep button and chip. */
@Composable
internal fun CustomAccentDialog(initial: Int, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial or 0xFF000000.toInt(), it) } }
    var hue by remember { mutableStateOf(start[0]) }
    var sat by remember { mutableStateOf(start[1]) }
    var bri by remember { mutableStateOf(start[2]) }
    val argb = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bri)) or 0xFF000000.toInt()
    var hexText by remember { mutableStateOf(AccentColor.hexOf(argb)) }
    var hexError by remember { mutableStateOf(false) }
    fun setFromArgb(c: Int) {
        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(c, hsv)
        hue = hsv[0]; sat = hsv[1]; bri = hsv[2]
    }
    val dark = AccentColor.LocalAccentTones.current.deep
    val previewTones = remember(argb, dark) { if (dark) AccentColor.deepTones(argb) else AccentColor.lightTones(argb) }
    AlertDialog(
        modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.accent_custom)) },
        text = {
            Column {
                HsvRow(stringResource(R.string.accent_hue), hue, 360f, Brush.horizontalGradient(
                    listOf(0f, 60f, 120f, 180f, 240f, 300f, 360f).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it, 1f, 1f))) }
                )) { hue = it; hexText = AccentColor.hexOf(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bri))); hexError = false }
                HsvRow(stringResource(R.string.accent_saturation), sat, 1f, Brush.horizontalGradient(listOf(
                    Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 0f, bri.coerceAtLeast(0.3f)))),
                    Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, bri.coerceAtLeast(0.3f))))))) {
                    sat = it; hexText = AccentColor.hexOf(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bri))); hexError = false
                }
                HsvRow(stringResource(R.string.accent_brightness), bri, 1f, Brush.horizontalGradient(listOf(
                    Color.Black, Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, 1f)))))) {
                    bri = it; hexText = AccentColor.hexOf(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, bri))); hexError = false
                }
                OutlinedTextField(
                    value = hexText,
                    onValueChange = { v ->
                        hexText = v.take(7)
                        val p = AccentColor.parseHex(v)
                        if (p != null) { setFromArgb(p); hexError = false } else hexError = v.trim().removePrefix("#").length >= 6
                    },
                    label = { Text(stringResource(R.string.accent_hex)) }, singleLine = true, isError = hexError,
                    modifier = Modifier.fillMaxWidth().darkMetallicBorder(RoundedCornerShape(4.dp)),
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.accent_preview), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                CompositionLocalProvider(AccentColor.LocalAccentTones provides previewTones) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {}) { Text(stringResource(R.string.accent_preview_button)) }
                        FilterChip(selected = true, onClick = {}, label = { Text(stringResource(R.string.accent_preview_chip)) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(argb) }) { Text(stringResource(R.string.accent_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun HsvRow(label: String, value: Float, max: Float, track: Brush, onChange: (Float) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(track))
    Slider(value = value.coerceIn(0f, max), onValueChange = onChange, valueRange = 0f..max)
}
