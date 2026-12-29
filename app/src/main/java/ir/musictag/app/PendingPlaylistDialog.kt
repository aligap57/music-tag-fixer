package ir.musictag.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Android may deny automatic writes to playlists created elsewhere. Keep those changes and ask the user. */
@Composable
fun PendingPlaylistDialog(vm: MainViewModel) {
    val ctx = LocalContext.current
    val count = FixRename.pendingCount.value
    var dismissedAt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var needFolder by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun retry(thenFolder: () -> Unit) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { FixRename.retryPending(ctx) }
                val left = withContext(Dispatchers.IO) { FixRename.hasPending(ctx) }
                vm.loadPlayerLists(force = true)
                vm.loadPlaylists(force = true)
                if (left) thenFolder()
            } finally { busy = false }
        }
    }

    val picker = rememberLauncherForActivityResult(object : ActivityResultContracts.OpenDocumentTree() {
        override fun createIntent(context: android.content.Context, input: Uri?): Intent =
            super.createIntent(context, input).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
    }) { uri ->
        if (uri != null) {
            vm.setPlaylistFolder(uri)
            retry { dismissedAt = FixRename.pendingCount.value.coerceAtLeast(1) }
        } else {
            needFolder = false
            dismissedAt = FixRename.pendingCount.value.coerceAtLeast(1)
        }
    }

    fun openFolder() {
        scope.launch {
            val path = withContext(Dispatchers.IO) { FixRename.firstPendingPath(ctx) }
            val initial = path?.let { p ->
                val dir = java.io.File(p).parent.orEmpty()
                val id = when {
                    dir.startsWith("/storage/emulated/0/") -> "primary:" + dir.removePrefix("/storage/emulated/0/")
                    dir.startsWith("/storage/") -> {
                        val rest = dir.removePrefix("/storage/")
                        rest.substringBefore('/') + ":" + rest.substringAfter('/', "")
                    }
                    else -> null
                }
                id?.let { DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", it) }
            }
            runCatching { picker.launch(initial) }
        }
    }

    LaunchedEffect(count) { if (count == 0) { dismissedAt = 0; needFolder = false } }

    if (count > 0 && !vm.running.value && !vm.renameTagsRunning.value && !vm.reviewBusy.value && dismissedAt != count && vm.permissionRequest.value == null) {
        AlertDialog(
            onDismissRequest = { if (!busy) dismissedAt = count },
            title = { Text(stringResource(R.string.rename_playlists_title)) },
            text = { Text(stringResource(if (needFolder) R.string.rename_playlists_folder else R.string.rename_playlists_text, count)) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    if (needFolder || Build.VERSION.SDK_INT < 30) {
                        needFolder = true
                        openFolder()
                    } else {
                        scope.launch {
                            busy = true
                            try { vm.requestPlaylistWriteConsent() } finally { busy = false }
                            retry { needFolder = true }
                        }
                    }
                }) { Text(stringResource(if (needFolder) R.string.rename_playlists_choose else R.string.rename_playlists_update)) }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { dismissedAt = count }) {
                    Text(stringResource(R.string.rename_playlists_later))
                }
            },
        )
    }
}
