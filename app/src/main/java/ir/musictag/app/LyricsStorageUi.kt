package ir.musictag.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Settings (1.40): how lyrics are stored (LRC field for m4a / flac, SYLT on/off), the one-tap
 * «پاک کردن زمان‌ها از متن آهنگ‌ها», and the storage the app keeps (repair originals) with a delete button.
 */
@Composable
fun LyricsStorageSection(
    writeLyrics: Boolean,
    lrcInField: Boolean, onLrcInField: (Boolean) -> Unit,
    writeSylt: Boolean, onWriteSylt: (Boolean) -> Unit,
    cleanScan: Pair<Int, Int>?, busy: Boolean, onClean: () -> Unit, onStopScan: () -> Unit,
    storage: MainViewModel.StorageState, onDeleteBackups: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.setting_lrc))
                Text(stringResource(R.string.setting_lrc_desc), style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Switch(checked = lrcInField, enabled = writeLyrics, onCheckedChange = onLrcInField)
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.setting_sylt))
                Text(stringResource(R.string.setting_sylt_desc), style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Switch(checked = writeSylt, enabled = writeLyrics, onCheckedChange = onWriteSylt)
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.setting_stamps), fontWeight = FontWeight.Bold)
        Text(stringResource(if (writeSylt) R.string.setting_stamps_desc else R.string.setting_stamps_desc_no_sylt),
            style = MaterialTheme.typography.bodySmall, color = muted)
        if (cleanScan != null) {
            val (done, total) = cleanScan
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.stamps_scanning, done, total), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            TextButton(onClick = onStopScan) { Text(stringResource(R.string.cancel)) }
        } else {
            OutlinedButton(onClick = onClean, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(stringResource(R.string.stamps_button))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.setting_storage), fontWeight = FontWeight.Bold)
        if (storage.backupFiles > 0)
            Text(stringResource(R.string.storage_backups, storage.backupFiles, formatBytes(storage.backupBytes)), style = MaterialTheme.typography.bodySmall)
        else Text(stringResource(R.string.storage_no_backups), style = MaterialTheme.typography.bodySmall, color = muted)
        if (storage.totalBytes > 0)
            Text(stringResource(R.string.storage_free, formatBytes(storage.freeBytes), formatBytes(storage.totalBytes)),
                style = MaterialTheme.typography.bodySmall, color = if (storage.low) MaterialTheme.colorScheme.error else muted)
        Text(stringResource(R.string.storage_auto_delete), style = MaterialTheme.typography.bodySmall, color = muted)
        OutlinedButton(onClick = onDeleteBackups, enabled = storage.backupFiles > 0 && !busy, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(stringResource(R.string.storage_delete_button))
        }
    }
}
