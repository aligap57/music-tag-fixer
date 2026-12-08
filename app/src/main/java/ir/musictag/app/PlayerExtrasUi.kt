package ir.musictag.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ir.musictag.core.EqPresets
import ir.musictag.core.SleepTimer
import kotlin.math.roundToInt

/** Sleep timer: 15–90 minutes, end of this song, or custom; fades out, then pauses. */
@Composable
fun SleepTimerDialog(onDismiss: () -> Unit) {
    var custom by remember { mutableStateOf("") }
    val active = Playback.sleepMode.value
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onDismiss,
        icon = { Icon(AppIcons.Bedtime, null) },
        title = { Text(stringResource(R.string.sleep_timer)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (active != null) {
                    Text(stringResource(R.string.sleep_remaining, SleepTimer.label(Playback.sleepRemainingMs.value)),
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in SleepTimer.PRESET_MINUTES) {
                        FilterChip(selected = (active as? SleepTimer.Mode.Minutes)?.minutes == m,
                            onClick = { Playback.startSleepTimer(SleepTimer.Mode.Minutes(m)); onDismiss() },
                            label = { Text(stringResource(R.string.sleep_minutes, m), maxLines = 1, softWrap = false) })
                    }
                }
                FilterChip(selected = active == SleepTimer.Mode.EndOfTrack,
                    onClick = { Playback.startSleepTimer(SleepTimer.Mode.EndOfTrack); onDismiss() },
                    label = { Text(stringResource(R.string.sleep_end_of_track), maxLines = 1) })
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = custom, onValueChange = { v -> custom = v.filter { it.isDigit() }.take(3) },
                        label = { Text(stringResource(R.string.sleep_custom_minutes)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f).darkMetallicBorder(OutlinedTextFieldDefaults.shape))
                    Spacer(Modifier.width(8.dp))
                    val n = custom.toIntOrNull()
                    FilledTonalButton(enabled = n != null && n in SleepTimer.MIN_CUSTOM..SleepTimer.MAX_CUSTOM,
                        onClick = { Playback.startSleepTimer(SleepTimer.Mode.Minutes(n!!)); onDismiss() }) {
                        Text(stringResource(R.string.sleep_set), maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.sleep_fade_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = if (active != null) ({ TextButton(onClick = { Playback.cancelSleepTimer(); onDismiss() }) { Text(stringResource(R.string.sleep_off)) } }) else null,
    )
}

private val presetNames = mapOf(
    "flat" to R.string.eq_preset_flat, "bass" to R.string.eq_preset_bass, "rock" to R.string.eq_preset_rock, "pop" to R.string.eq_preset_pop,
    "vocal" to R.string.eq_preset_vocal, "classical" to R.string.eq_preset_classical, "jazz" to R.string.eq_preset_jazz,
    "electronic" to R.string.eq_preset_electronic, "car" to R.string.eq_preset_car, "treble" to R.string.eq_preset_treble,
)

/** 5-band equalizer + bass boost + presets on the player's audio session; saved for the app. */
@Composable
fun EqualizerDialog(onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { AudioFx.load(ctx) }
    val gains = AudioFx.gainsDb.value
    val (minDb, maxDb) = AudioFx.rangeDb.value
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onDismiss,
        icon = { Icon(AppIcons.Equalizer, null) },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.equalizer), modifier = Modifier.weight(1f))
                Switch(checked = AudioFx.enabled.value, onCheckedChange = { AudioFx.setEnabled(it) })
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!AudioFx.available.value) {
                    Text(stringResource(if (AudioFx.sessionId.value == 0) R.string.eq_start_playback else R.string.eq_unavailable),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                }
                Text(stringResource(R.string.eq_presets), fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in EqPresets.ALL) FilterChip(selected = AudioFx.presetId.value == p.id, onClick = { AudioFx.usePreset(p) },
                        label = { Text(stringResource(presetNames[p.id] ?: R.string.eq_custom), maxLines = 1, softWrap = false) })
                    if (AudioFx.presetId.value == null) FilterChip(selected = true, onClick = {}, label = { Text(stringResource(R.string.eq_custom)) })
                }
                Spacer(Modifier.height(8.dp))
                // Low to high frequency left to right, also in RTL.
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Column {
                        EqPresets.REFERENCE_HZ.forEachIndexed { i, hz ->
                            val label = if (hz >= 1000) "${"%.1f".format(java.util.Locale.ROOT, hz / 1000f).removeSuffix(".0")} kHz" else "$hz Hz"
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(64.dp), maxLines = 1)
                                Slider(value = gains.getOrElse(i) { 0f }.coerceIn(minDb, maxDb), onValueChange = { AudioFx.setGain(i, (it * 2).roundToInt() / 2f) },
                                    valueRange = minDb..maxDb, enabled = AudioFx.enabled.value, modifier = Modifier.weight(1f))
                                Text("%+.1f".format(java.util.Locale.ROOT, gains.getOrElse(i) { 0f }), style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.width(44.dp), maxLines = 1)
                            }
                        }
                    }
                }
                Text(stringResource(R.string.eq_bass), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                Slider(value = AudioFx.bass.value.toFloat(), onValueChange = { AudioFx.setBass(it.roundToInt()) }, valueRange = 0f..1000f,
                    enabled = AudioFx.enabled.value && (AudioFx.bassAvailable.value || !AudioFx.available.value))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
        dismissButton = { TextButton(onClick = { AudioFx.usePreset(EqPresets.ALL[0]) }) { Text(stringResource(R.string.eq_reset)) } },
    )
}
