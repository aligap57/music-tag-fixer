package ir.musictag.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The "Repair all" dialog: explanation, progress while it checks and repairs, then the report. */
@Composable
fun RepairDialog(vm: MainViewModel) {
    val ctx = LocalContext.current
    val phase = RepairManager.phase.value
    val backups = remember0(phase) { RepairManager.backupInfo(ctx) }
    RepairDialogContent(
        phase = phase, progress = RepairManager.progress.value, current = RepairManager.currentName.value,
        report = RepairManager.report.value, backups = backups,
        onStart = { vm.startRepair() }, onStop = { vm.stopRepair() },
        onClose = { vm.closeRepair() }, onFinish = { delete -> vm.finishRepair(delete) },
        onDeleteOld = { vm.finishRepair(true) },
        storage = vm.storage.value, keepBackups = vm.repairKeepBackups.value, onKeepBackups = { vm.setRepairKeepBackups(it) },
    )
}

@Composable
private fun <T> remember0(key: Any?, calc: () -> T): T = androidx.compose.runtime.remember(key) { calc() }

@Composable
fun RepairDialogContent(
    phase: RepairManager.Phase, progress: Pair<Int, Int>, current: String?, report: RepairManager.Report?,
    backups: Pair<Int, Long>, onStart: () -> Unit, onStop: () -> Unit, onClose: () -> Unit,
    onFinish: (deleteOriginals: Boolean) -> Unit, onDeleteOld: () -> Unit,
    storage: MainViewModel.StorageState? = null, keepBackups: Boolean = true, onKeepBackups: (Boolean) -> Unit = {},
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val busy = phase == RepairManager.Phase.SCANNING || phase == RepairManager.Phase.REPAIRING || phase == RepairManager.Phase.READY
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), 
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(R.string.repair_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (phase) {
                    RepairManager.Phase.IDLE -> {
                        Text(stringResource(R.string.repair_intro))
                        if (backups.first > 0) {
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.repair_backups, backups.first, formatBytes(backups.second)), color = muted,
                                style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = onDeleteOld) { Text(stringResource(R.string.repair_delete_backups)) }
                        }
                        if (storage != null && storage.totalBytes > 0) {
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.storage_free, formatBytes(storage.freeBytes), formatBytes(storage.totalBytes)),
                                style = MaterialTheme.typography.bodySmall, color = if (storage.low) MaterialTheme.colorScheme.error else muted)
                            if (storage.low) Text(stringResource(R.string.repair_low_storage), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(8.dp))
                        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(checked = keepBackups, onCheckedChange = onKeepBackups)
                            Text(stringResource(R.string.repair_keep_originals), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    RepairManager.Phase.SCANNING, RepairManager.Phase.REPAIRING, RepairManager.Phase.READY -> {
                        val (done, total) = progress
                        val res = if (phase == RepairManager.Phase.REPAIRING) R.string.repair_repairing else R.string.repair_scanning
                        Text(stringResource(res, done, total))
                        current?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        Spacer(Modifier.height(8.dp))
                        if (phase == RepairManager.Phase.READY) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                    }
                    RepairManager.Phase.DONE -> report?.let { RepairReportView(it) }
                }
            }
        },
        confirmButton = {
            when {
                phase == RepairManager.Phase.IDLE -> Button(onClick = onStart) { Text(stringResource(R.string.repair_start)) }
                busy -> OutlinedButton(onClick = onStop) { Text(stringResource(R.string.stop)) }
                else -> {
                    val hasBackups = (report?.backupFiles ?: 0) > 0
                    if (hasBackups) Button(onClick = { onFinish(true) }) { Text(stringResource(R.string.repair_delete_backups)) }
                    else Button(onClick = { onFinish(false) }) { Text(stringResource(R.string.ok)) }
                }
            }
        },
        dismissButton = {
            when {
                phase == RepairManager.Phase.IDLE -> TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) }
                phase == RepairManager.Phase.DONE && (report?.backupFiles ?: 0) > 0 ->
                    TextButton(onClick = { onFinish(false) }) { Text(stringResource(R.string.repair_keep_backups)) }
            }
        },
    )
}

internal fun formatBytes(n: Long): String {
    val s = when {
        n >= 1024L * 1024 * 1024 -> "%.1f GB".format(java.util.Locale.US, n / 1073741824.0)
        n >= 1024 * 1024 -> "%.1f MB".format(java.util.Locale.US, n / 1048576.0)
        n >= 1024 -> "%d KB".format(java.util.Locale.US, n / 1024)
        else -> "$n B"
    }
    return "\u2066$s\u2069" // keep the Latin size in one piece inside right-to-left text
}

@Composable
private fun RepairReportView(r: RepairManager.Report) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val good = if (dark) Color(0xFF81C784) else Color(0xFF2E7D32)
    val warn = if (dark) Color(0xFFFFB74D) else Color(0xFFE65100)
    val bad = MaterialTheme.colorScheme.error
    @Composable fun line(res: Int, n: Int, color: Color = MaterialTheme.colorScheme.onSurface) {
        if (n > 0) Text(stringResource(res, n), color = color, modifier = Modifier.padding(vertical = 2.dp))
    }
    @Composable fun names(items: List<RepairManager.Item>) {
        for (it in items.take(6)) Text("• " + it.name, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (items.size > 6) Text(stringResource(R.string.repair_more_names, items.size - 6), style = MaterialTheme.typography.bodySmall, color = muted)
    }
    Text(stringResource(R.string.repair_report_title), fontWeight = FontWeight.Bold)
    if (r.stopped) Text(stringResource(R.string.repair_stopped), color = warn)
    Spacer(Modifier.height(4.dp))
    line(R.string.repair_rep_total, r.total)
    line(R.string.repair_rep_ok, r.healthy, muted)
    line(R.string.repair_rep_recovered, r.recovered.size, good); names(r.recovered)
    line(R.string.repair_rep_cover, r.coverShrunk.size, good)
    line(R.string.repair_rep_wrong_ext, r.wrongExtension.size, warn); names(r.wrongExtension)
    line(R.string.repair_rep_unrecoverable, r.unrecoverable.size, bad); names(r.unrecoverable)
    line(R.string.repair_rep_failed, r.failed.size, bad); names(r.failed)
    line(R.string.repair_rep_unreadable, r.unreadable, muted)
    if (r.notBackedUp > 0) line(R.string.repair_rep_not_backed, r.notBackedUp, muted)
    if (r.repaired == 0 && r.wrongExtension.isEmpty() && r.unrecoverable.isEmpty() && r.failed.isEmpty())
        Text(stringResource(R.string.repair_nothing), color = good, modifier = Modifier.padding(top = 6.dp))
    if (r.recovered.isNotEmpty()) Note(R.string.repair_note_recovered)
    if (r.unrecoverable.isNotEmpty()) Note(R.string.repair_note_unrecoverable)
    if (r.wrongExtension.isNotEmpty()) Note(R.string.repair_note_wrong_ext)
    if (r.backupFiles > 0) {
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.repair_backups, r.backupFiles, formatBytes(r.backupBytes)), style = MaterialTheme.typography.bodySmall, color = muted)
    }
}

@Composable
private fun Note(res: Int) {
    Spacer(Modifier.height(6.dp))
    Text(stringResource(res), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The one-time prompt shown after the update. */
@Composable
fun RepairPromptDialog(onRepair: () -> Unit, onLater: () -> Unit) {
    AlertDialog(modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape), onDismissRequest = onLater,
        title = { Text(stringResource(R.string.repair_prompt_title)) },
        text = { Text(stringResource(R.string.repair_prompt_text)) },
        confirmButton = { Button(onClick = onRepair) { Text(stringResource(R.string.repair_button)) } },
        dismissButton = { TextButton(onClick = onLater) { Text(stringResource(R.string.repair_prompt_later)) } })
}
