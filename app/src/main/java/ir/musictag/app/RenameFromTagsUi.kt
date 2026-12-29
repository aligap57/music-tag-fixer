package ir.musictag.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

internal fun renameTagsSummary(res: android.content.res.Resources, s: FixRename.Summary): String {
    val locale = res.configuration.locales[0]
    fun n(i: Int): String {
        val text = i.toString()
        return if (locale.language == "fa") text.map { c -> '۰' + (c - '0') }.joinToString("") else text
    }
    val separator = if (locale.language == "fa") "، " else ", "
    val parts = mutableListOf(
        res.getString(R.string.rename_tags_renamed, n(s.renamed)),
        res.getString(R.string.rename_tags_matching, n(s.alreadyMatching)),
    )
    if (s.skipped > 0) parts.add(res.getString(R.string.rename_tags_skipped, n(s.skipped)))
    if (s.failed > 0) parts.add(res.getString(R.string.rename_tags_failed, n(s.failed)))
    return parts.joinToString(separator)
}

@Composable
fun RenameFromTagsDialog(vm: MainViewModel) {
    val confirm = vm.renameTagsConfirm.value
    if (confirm != null) {
        AlertDialog(
            modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape),
            onDismissRequest = { vm.renameTagsConfirm.value = null },
            title = { Text(stringResource(R.string.rename_tags)) },
            text = { Text(stringResource(R.string.rename_tags_confirm, confirm.size)) },
            confirmButton = {
                TextButton(onClick = { vm.confirmRenameFromTags() }) { Text(stringResource(R.string.rename_tags_action)) }
            },
            dismissButton = {
                TextButton(onClick = { vm.renameTagsConfirm.value = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    } else if (vm.renameTagsRunning.value && !vm.renameTagsAwaitingPermission.value) {
        val (done, total) = vm.renameTagsProgress.value
        AlertDialog(
            modifier = Modifier.darkMetallicBorder(AlertDialogDefaults.shape),
            onDismissRequest = {},
            title = { Text(stringResource(R.string.rename_tags)) },
            text = {
                Column {
                    Text(stringResource(R.string.rename_tags_progress, done, total))
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total },
                        modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.stopRenameFromTags() }) { Text(stringResource(R.string.stop)) }
            },
        )
    }
}
