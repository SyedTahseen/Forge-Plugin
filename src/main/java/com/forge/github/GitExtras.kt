package com.forge.github

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.components.XedDropdownMenuItem
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TagsTab(repo: GhRepo, dir: File) {
    val version by GitStatus.version.collectAsStateWithLifecycle()
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    var tags by remember { mutableStateOf<List<TagInfo>?>(null) }
    var showNew by remember { mutableStateOf(false) }
    var deleteLocal by remember { mutableStateOf<TagInfo?>(null) }
    var deleteRemote by remember { mutableStateOf<TagInfo?>(null) }
    var releaseOf by remember { mutableStateOf<TagInfo?>(null) }

    LaunchedEffect(dir, version) {
        tags = withContext(Dispatchers.IO) { runCatching { GitOps.tags(dir) }.getOrElse { emptyList() } }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Tags", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { showNew = true }, enabled = busy == null) {
                Icon(Vectors.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("New tag")
            }
        }
        HorizontalDivider()
        val list = tags
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() ->
                ForgeEmptyState(Vectors.Tag, "No tags", "Tag the current commit, for example v1.0.0, then publish a release from it.", Modifier.fillMaxSize())
            else ->
                LazyColumn(Modifier.weight(1f)) {
                    items(list, key = { it.name }) { t ->
                        var menu by remember { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Vectors.Tag, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    t.hash + (t.message?.lineSequence()?.firstOrNull()?.let { "  •  $it" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box {
                                IconButton(onClick = { menu = true }, enabled = busy == null) {
                                    Icon(Vectors.MoreVert, contentDescription = "Tag actions")
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    XedDropdownMenuItem(
                                        text = { Text("Push to GitHub") },
                                        onClick = {
                                            menu = false
                                            taskResult(dir, "Pushing ${t.name}…") {
                                                GitOps.pushTag(dir, t.name, false, GithubManager.credentialsFor(dir), GithubManager.monitor())
                                            }
                                        },
                                    )
                                    XedDropdownMenuItem(
                                        text = { Text("Create release") },
                                        onClick = {
                                            menu = false
                                            releaseOf = t
                                        },
                                    )
                                    XedDropdownMenuItem(text = { Text("Delete locally") }, onClick = { menu = false; deleteLocal = t })
                                    XedDropdownMenuItem(text = { Text("Delete on GitHub") }, onClick = { menu = false; deleteRemote = t })
                                }
                            }
                        }
                    }
                }
        }
    }

    if (showNew) {
        var name by remember { mutableStateOf("") }
        var message by remember { mutableStateOf("") }
        var push by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("New tag") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Tags the current commit.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.replace(' ', '-') },
                        label = { Text("Tag name, e.g. v1.0.0") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it },
                        label = { Text("Message (optional)") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth().clickable { push = !push }, verticalAlignment = Alignment.CenterVertically) {
                        Text("Push to GitHub", Modifier.weight(1f))
                        Switch(checked = push, onCheckedChange = { push = it })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        showNew = false
                        val n = name.trim()
                        val m = message.trim()
                        val doPush = push
                        taskResult(dir, "Tagging $n…") {
                            val (who, email) = GithubManager.identityFor(dir)
                            GitOps.createTag(dir, n, m, who, email)
                            if (doPush) {
                                GitOps.pushTag(dir, n, false, GithubManager.credentialsFor(dir), GithubManager.monitor())
                            } else {
                                OpResult(true, "Created tag $n")
                            }
                        }
                    },
                ) {
                    Text(xs("create", "Create"))
                }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text(xs("cancel", "Cancel")) } },
        )
    }

    deleteLocal?.let { t ->
        ConfirmDialog(
            title = "Delete tag?",
            message = "Deletes the tag \"${t.name}\" from this device. If it was pushed, it stays on GitHub.",
            confirmLabel = xs("delete", "Delete"),
            destructive = true,
            onDismiss = { deleteLocal = null },
            onConfirm = {
                deleteLocal = null
                task(dir, "Deleting ${t.name}…") {
                    GitOps.deleteTag(dir, t.name)
                    "Deleted ${t.name}"
                }
            },
        )
    }

    deleteRemote?.let { t ->
        ConfirmDialog(
            title = "Delete tag on GitHub?",
            message = "Removes the tag \"${t.name}\" from GitHub. Releases that use it may stop working. The local tag is kept.",
            confirmLabel = xs("delete", "Delete"),
            destructive = true,
            onDismiss = { deleteRemote = null },
            onConfirm = {
                deleteRemote = null
                taskResult(dir, "Deleting ${t.name} on GitHub…") {
                    GitOps.pushTag(dir, t.name, true, GithubManager.credentialsFor(dir), GithubManager.monitor())
                }
            },
        )
    }

    releaseOf?.let { t ->
        NewReleaseDialog(repo = repo, fixedTag = t.name, targetBranch = null, onDismiss = { releaseOf = null }, onCreated = { releaseOf = null })
    }
}

@Composable
internal fun StashTab(dir: File, changes: List<FileChange> = emptyList()) {
    val version by GitStatus.version.collectAsStateWithLifecycle()
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    var stashes by remember { mutableStateOf<List<StashInfo>?>(null) }
    var showNew by remember { mutableStateOf(false) }
    var dropOf by remember { mutableStateOf<StashInfo?>(null) }

    LaunchedEffect(dir, version) {
        stashes = withContext(Dispatchers.IO) { runCatching { GitOps.stashes(dir) }.getOrElse { emptyList() } }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Stashes", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { showNew = true }, enabled = busy == null) {
                Icon(Vectors.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Stash changes")
            }
        }
        HorizontalDivider()
        val list = stashes
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() ->
                ForgeEmptyState(
                    Vectors.Branch,
                    "No stashes",
                    "Stash puts your changes aside so you can switch branches or pull, then bring them back later.",
                    Modifier.fillMaxSize(),
                )
            else ->
                LazyColumn(Modifier.weight(1f)) {
                    items(list, key = { it.index }) { s ->
                        var menu by remember { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                                Text(s.message.ifBlank { "Stash ${s.index}" }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.time)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { menu = true }, enabled = busy == null) {
                                    Icon(Vectors.MoreVert, contentDescription = "Stash actions")
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    XedDropdownMenuItem(
                                        text = { Text("Apply and remove") },
                                        onClick = {
                                            menu = false
                                            taskResult(dir, "Applying stash…") { GitOps.applyStash(dir, s.index, true) }
                                        },
                                    )
                                    XedDropdownMenuItem(
                                        text = { Text("Apply and keep") },
                                        onClick = {
                                            menu = false
                                            taskResult(dir, "Applying stash…") { GitOps.applyStash(dir, s.index, false) }
                                        },
                                    )
                                    XedDropdownMenuItem(text = { Text(xs("delete", "Delete")) }, onClick = { menu = false; dropOf = s })
                                }
                            }
                        }
                    }
                }
        }
    }

    if (showNew) {
        var message by remember { mutableStateOf("") }
        var untracked by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("Stash changes") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = message,
                        onValueChange = { message = it },
                        label = { Text("Message (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth().clickable { untracked = !untracked }, verticalAlignment = Alignment.CenterVertically) {
                        Text("Include new files", Modifier.weight(1f))
                        Switch(checked = untracked, onCheckedChange = { untracked = it })
                    }
                    val affected = if (untracked) changes.size else changes.count { it.kind != ChangeKind.UNTRACKED }
                    Text(
                        if (affected == 0) "There are no changes to stash." else "$affected file${if (affected == 1) "" else "s"} will be stashed and removed from your working tree.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showNew = false
                        val m = message
                        val u = untracked
                        taskResult(dir, "Stashing…") { GitOps.stash(dir, m, u) }
                    }
                ) {
                    Text("Stash")
                }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text(xs("cancel", "Cancel")) } },
        )
    }

    dropOf?.let { s ->
        ConfirmDialog(
            title = "Delete stash?",
            message = "The changes in \"${s.message.ifBlank { "Stash ${s.index}" }.take(60)}\" are lost for good.",
            confirmLabel = xs("delete", "Delete"),
            destructive = true,
            onDismiss = { dropOf = null },
            onConfirm = {
                dropOf = null
                task(dir, "Deleting stash…") {
                    GitOps.dropStash(dir, s.index)
                    "Stash deleted"
                }
            },
        )
    }
}
