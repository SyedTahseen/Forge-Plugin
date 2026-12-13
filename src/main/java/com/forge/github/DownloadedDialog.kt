package com.forge.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

@Composable
internal fun DownloadedDialog() {
    val downloaded by GithubTools.downloaded.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val item = downloaded ?: return
    val file = item.file

    AlertDialog(
        onDismissRequest = { GithubTools.clearDownloaded() },
        title = { Text("Download complete") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(file.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${formatSize(item.bytes)} · saved in your terminal home folder:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SelectionContainer {
                    Text(GithubTools.displayPath(file), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    GithubTools.clearDownloaded()
                    file.parentFile?.let { GithubTools.showInFileTree(it) }
                }
            ) {
                Text("Show in file tree")
            }
        },
        dismissButton = {
            Row {
                if (GithubTools.isProbablyText(file)) {
                    TextButton(
                        onClick = {
                            GithubTools.clearDownloaded()
                            scope.launch {
                                GithubTools.openInEditor(file)
                                GithubManager.requestCloseDrawer()
                            }
                        }
                    ) {
                        Text(xs("open", "Open"))
                    }
                }
                TextButton(onClick = { GithubTools.clearDownloaded() }) { Text(xs("close", "Close")) }
            }
        },
    )
}
