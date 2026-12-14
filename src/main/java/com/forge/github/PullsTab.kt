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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.components.InfoBlock
import com.rk.components.XedDropdownMenuItem
import com.rk.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val STATE_LABELS = listOf("open" to "Open", "closed" to "Closed", "all" to "All")

@Composable
internal fun StateFilterButton(state: String, onChange: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { menu = true }) { Text(STATE_LABELS.firstOrNull { it.first == state }?.second ?: "Open") }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            STATE_LABELS.forEach { (value, label) ->
                XedDropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onChange(value) })
            }
        }
    }
}

@Composable
internal fun PullsTab(repo: GhRepo, branch: String, onLoading: (Boolean) -> Unit = {}) {
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var state by remember(repo) { mutableStateOf("open") }
    var pulls by remember(repo) { mutableStateOf<List<GhPull>>(emptyList()) }
    var loading by remember(repo) { mutableStateOf(true) }
    var loadingMore by remember(repo) { mutableStateOf(false) }
    var error by remember(repo) { mutableStateOf<String?>(null) }
    var page by remember(repo) { mutableStateOf(1) }
    var more by remember(repo) { mutableStateOf(false) }
    var reload by remember(repo) { mutableStateOf(0) }
    var opened by remember(repo) { mutableStateOf<GhPull?>(null) }
    var showNew by remember(repo) { mutableStateOf(false) }

    LaunchedEffect(loading) { onLoading(loading) }
    DisposableEffect(Unit) { onDispose { onLoading(false) } }

    LaunchedEffect(repo, state, reload) {
        loading = true
        error = null
        try {
            val first = GithubTools.pulls(repo, state, 1)
            pulls = first
            page = 1
            more = first.size >= PAGE_SIZE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pulls = emptyList()
            error = GithubTools.describe(e)
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            StateFilterButton(state) { state = it }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showNew = true }, enabled = busy == null) { Icon(Vectors.Add, contentDescription = "New pull request") }
        }
        HorizontalDivider()
        error?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }

        ForgePullRefresh(refreshing = loading, onRefresh = { reload++ }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && pulls.isEmpty() -> Box(Modifier.fillMaxSize())
                pulls.isEmpty() && error == null ->
                    ForgeEmptyState(Vectors.Branch, "No ${if (state == "all") "" else "$state "}pull requests", null, Modifier.fillMaxSize())
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(pulls, key = { it.number }) { p ->
                            Column(Modifier.fillMaxWidth().clickable { opened = p }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        p.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    PullChip(p)
                                }
                                Text(
                                    "#${p.number} · ${p.author} · ${p.head} → ${p.base}" + if (p.comments > 0) " · ${p.comments} 💬" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            HorizontalDivider()
                        }
                        if (more) {
                            item(key = "more") {
                                LoadMoreButton(loading = loadingMore, onClick = {
                                        scope.launch {
                                            loadingMore = true
                                            try {
                                                val next = GithubTools.pulls(repo, state, page + 1)
                                                pulls = pulls + next
                                                page += 1
                                                more = next.size >= PAGE_SIZE
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                error = GithubTools.describe(e)
                                            }
                                            loadingMore = false
                                        }
                                    })
                            }
                        }
                    }
            }
        }
    }

    opened?.let { p ->
        PullDialog(repo, p) {
            opened = null
            reload++
        }
    }

    if (showNew) {
        NewPullDialog(
            repo = repo,
            browsingBranch = branch,
            onDismiss = { showNew = false },
            onCreated = {
                showNew = false
                reload++
                opened = it
            },
        )
    }
}

@Composable
private fun PullChip(p: GhPull) {
    when {
        p.merged -> ForgeChip("Merged", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        p.state == "closed" -> ForgeChip("Closed", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        p.draft -> ForgeChip("Draft", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
        else -> ForgeChip("Open", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

private val MERGE_METHODS = listOf("merge" to "Merge commit", "squash" to "Squash and merge", "rebase" to "Rebase and merge")

@Composable
private fun PullDialog(repo: GhRepo, initial: GhPull, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var pull by remember(initial.number) { mutableStateOf(initial) }
    var files by remember(initial.number) { mutableStateOf<List<GhPullFile>?>(null) }
    var error by remember(initial.number) { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var method by remember { mutableStateOf("merge") }
    var methodMenu by remember { mutableStateOf(false) }
    var confirmMerge by remember { mutableStateOf(false) }
    var diffOf by remember { mutableStateOf<GhPullFile?>(null) }

    LaunchedEffect(initial.number) {
        try {
            files = GithubTools.pullFiles(repo, initial)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            files = emptyList()
            error = GithubTools.describe(e)
        }
    }

    fun act(block: suspend () -> Unit) {
        scope.launch {
            working = true
            error = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = GithubTools.describe(e)
            }
            working = false
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                ForgeToolbar(
                    extraLoading = working || files == null,
                    left = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) { Icon(Vectors.Close, contentDescription = xs("close", "Close")) }
                            Column {
                                Text("Pull request #${pull.number}", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text(
                                    "${pull.head} → ${pull.base}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(Modifier.size(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer(Modifier.weight(1f, fill = false)) { Text(pull.title, style = MaterialTheme.typography.titleLarge) }
                        PullChip(pull)
                    }
                    Text(
                        "Opened by ${pull.author} · ${formatTime(pull.createdAt)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    error?.let { InfoBlock(text = it, warning = true) }

                    val isOpen = pull.state == "open" && !pull.merged
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (isOpen) {
                            Button(enabled = !working, onClick = { confirmMerge = true }) { Text("Merge") }
                            Box {
                                OutlinedButton(enabled = !working, onClick = { methodMenu = true }) {
                                    Text(MERGE_METHODS.first { it.first == method }.second, maxLines = 1)
                                }
                                DropdownMenu(expanded = methodMenu, onDismissRequest = { methodMenu = false }) {
                                    MERGE_METHODS.forEach { (value, label) ->
                                        XedDropdownMenuItem(text = { Text(label) }, onClick = { methodMenu = false; method = value })
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isOpen) {
                            OutlinedButton(
                                enabled = !working,
                                onClick = { act { pull = GithubTools.setPullOpen(repo, pull, false) } },
                            ) {
                                Text("Close")
                            }
                        } else if (!pull.merged) {
                            OutlinedButton(
                                enabled = !working,
                                onClick = { act { pull = GithubTools.setPullOpen(repo, pull, true) } },
                            ) {
                                Text("Reopen")
                            }
                        }
                        TextButton(onClick = { uriHandler.openUri(pull.htmlUrl) }) {
                            Icon(Vectors.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("GitHub")
                        }
                    }
                    if (isOpen && !pull.merged) ReviewActions(repo, pull)

                    if (pull.body.isNotBlank()) {
                        HorizontalDivider()
                        SelectionContainer { Text(pull.body, style = MaterialTheme.typography.bodyMedium) }
                    }

                    HorizontalDivider()
                    val list = files
                    Text(
                        if (list == null) "Files changed" else "Files changed (${list.size})",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    list?.forEach { f ->
                        Row(Modifier.fillMaxWidth().clickable { diffOf = f }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when (f.status) {
                                    "added" -> "A"
                                    "removed" -> "D"
                                    "renamed" -> "R"
                                    else -> "M"
                                },
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.width(20.dp),
                            )
                            Text(f.filename, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("+${f.additions} −${f.deletions}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    HorizontalDivider()
                    CommentsSection(repo, pull.number)
                    Spacer(Modifier.size(24.dp))
                }
            }
        }
    }

    diffOf?.let { f ->
        DiffViewerDialog(
            title = f.filename.substringAfterLast('/'),
            subtitle = f.filename,
            load = { f.patch.ifBlank { "Binary file, or too large for GitHub to show a diff." }.let { if (it.startsWith("@@")) it else "Binary files differ\n$it" } },
            onOpenAsText = { text ->
                openDiffAsText(f.filename.substringAfterLast('/'), text)
                diffOf = null
                onDismiss()
            },
            onDismiss = { diffOf = null },
        )
    }

    if (confirmMerge) {
        ConfirmDialog(
            title = "Merge pull request #${pull.number}?",
            message = "${MERGE_METHODS.first { it.first == method }.second} \"${pull.head}\" into ${pull.base} on GitHub.",
            confirmLabel = "Merge",
            onDismiss = { confirmMerge = false },
            onConfirm = {
                confirmMerge = false
                act {
                    val message = GithubTools.mergePull(repo, pull, method)
                    pull = pull.copy(state = "closed", merged = true)
                    toast(message)
                }
            },
        )
    }
}

@Composable
private fun NewPullDialog(repo: GhRepo, browsingBranch: String, onDismiss: () -> Unit, onCreated: (GhPull) -> Unit) {
    val scope = rememberCoroutineScope()
    val cloned by GithubManager.cloned.collectAsStateWithLifecycle()
    val statuses by GitStatus.repos.collectAsStateWithLifecycle()
    var branches by remember { mutableStateOf<List<String>>(emptyList()) }
    val localBranch =
        if (repo.fullName.lowercase() in cloned) statuses[GithubManager.localDir(repo).absolutePath]?.branch else null
    var head by remember { mutableStateOf(localBranch?.takeIf { it != repo.defaultBranch } ?: browsingBranch) }
    var base by remember { mutableStateOf(repo.defaultBranch.ifBlank { "main" }) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var headMenu by remember { mutableStateOf(false) }
    var baseMenu by remember { mutableStateOf(false) }

    LaunchedEffect(repo) {
        try {
            branches = GithubManager.branches(repo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = GithubTools.describe(e)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("New pull request") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Push your branch first. The branch needs to be on GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { headMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(head, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = headMenu, onDismissRequest = { headMenu = false }) {
                            branches.forEach { b -> XedDropdownMenuItem(text = { Text(b) }, onClick = { headMenu = false; head = b }) }
                        }
                    }
                    Text("→")
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { baseMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(base, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = baseMenu, onDismissRequest = { baseMenu = false }) {
                            branches.forEach { b -> XedDropdownMenuItem(text = { Text(b) }, onClick = { baseMenu = false; base = b }) }
                        }
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("Description (optional)") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().clickable { draft = !draft }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Create as draft", Modifier.weight(1f))
                    Switch(checked = draft, onCheckedChange = { draft = it })
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && head != base && !working,
                onClick = {
                    scope.launch {
                        working = true
                        error = null
                        try {
                            val created = GithubTools.createPull(repo, title.trim(), body, head, base, draft)
                            toast("Opened pull request #${created.number}")
                            onCreated(created)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = GithubTools.describe(e)
                        }
                        working = false
                    }
                },
            ) {
                Text(if (working) "Creating…" else xs("create", "Create"))
            }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text(xs("cancel", "Cancel")) } },
    )
}

@Composable
internal fun CommentsSection(repo: GhRepo, number: Int) {
    val scope = rememberCoroutineScope()
    var comments by remember(number) { mutableStateOf<List<GhComment>?>(null) }
    var text by remember(number) { mutableStateOf("") }
    var sending by remember(number) { mutableStateOf(false) }
    var error by remember(number) { mutableStateOf<String?>(null) }
    var reload by remember(number) { mutableStateOf(0) }

    LaunchedEffect(number, reload) {
        try {
            comments = GithubTools.comments(repo, number)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (comments == null) comments = emptyList()
            error = GithubTools.describe(e)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(comments?.let { "Comments (${it.size})" } ?: "Comments", style = MaterialTheme.typography.titleSmall)
        comments?.forEach { c ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    "${c.author} · ${formatTime(c.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SelectionContainer { Text(c.body, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Add a comment") },
            shape = RoundedCornerShape(12.dp),
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Button(
            enabled = text.isNotBlank() && !sending,
            onClick = {
                scope.launch {
                    sending = true
                    error = null
                    try {
                        GithubTools.addComment(repo, number, text.trim())
                        text = ""
                        reload++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = GithubTools.describe(e)
                    }
                    sending = false
                }
            },
        ) {
            Text(if (sending) "Sending…" else "Comment")
        }
    }
}
