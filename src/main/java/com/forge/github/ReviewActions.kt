package com.forge.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rk.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ReviewActions(repo: GhRepo, pull: GhPull) {
    val scope = rememberCoroutineScope()
    var event by remember(pull.number) { mutableStateOf<String?>(null) }
    var text by remember(pull.number) { mutableStateOf("") }
    var working by remember(pull.number) { mutableStateOf(false) }
    var error by remember(pull.number) { mutableStateOf<String?>(null) }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                event = "APPROVE"
                text = ""
                error = null
            },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text("Approve", maxLines = 1)
        }
        OutlinedButton(
            onClick = {
                event = "REQUEST_CHANGES"
                text = ""
                error = null
            },
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text("Request changes", maxLines = 1)
        }
    }

    val current = event
    if (current != null) {
        val approving = current == "APPROVE"
        AlertDialog(
            onDismissRequest = { if (!working) event = null },
            title = { Text(if (approving) "Approve this pull request?" else "Request changes?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(if (approving) "Comment (optional)" else "What needs to change?") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !working && (approving || text.isNotBlank()),
                    onClick = {
                        scope.launch {
                            working = true
                            error = null
                            try {
                                GithubTools.review(repo, pull.number, current, text.trim())
                                toast(if (approving) "Pull request approved" else "Changes requested")
                                event = null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = GithubTools.describe(e)
                            }
                            working = false
                        }
                    },
                ) {
                    Text(if (working) "Sending…" else if (approving) "Approve" else "Request changes")
                }
            },
            dismissButton = { TextButton(enabled = !working, onClick = { event = null }) { Text(xs("cancel", "Cancel")) } },
        )
    }
}
