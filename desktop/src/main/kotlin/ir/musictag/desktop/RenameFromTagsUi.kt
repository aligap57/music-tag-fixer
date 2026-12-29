package ir.musictag.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun RenameFromTagsDialog(model: AppModel) {
    val confirm = model.renameTagsConfirm
    if (confirm != null) {
        ConfirmDialog(S.renameTags, S.renameTagsConfirm(confirm.size), S.renameTagsAction,
            onDismiss = { model.renameTagsConfirm = null },
            onConfirm = { model.confirmRenameFromTags() })
    } else if (model.renameTagsRunning) {
        val (done, total) = model.renameTagsProgress
        AlertDialog(
            onDismissRequest = {},
            title = { Text(S.renameTags) },
            text = {
                Column {
                    Text(S.renameTagsProgress(done, total))
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { if (total == 0) 0f else done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {},
        )
    }
}
