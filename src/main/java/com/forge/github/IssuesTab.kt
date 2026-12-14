package com.forge.github

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.components.InfoBlock
import com.rk.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun IssuesTab(repo: GhRepo, onLoading: (Boolean) -> Unit = {}) {
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var state by remember(repo) { mutableStateOf("open") }
    var issues by remember(repo) { mutableStateOf<List<GhIssue>>(emptyList()) }
    var loading by remember(repo) { mutableStateOf(true) }
    var loadingMore by remember(repo) { mutableStateOf(false) }
    var error by remember(repo) { mutableStateOf<String?>(null) }
    var page by remember(repo) { mutableStateOf(1) }
    var more by remember(repo) { mutableStateOf(false) }
    var reload by remember(repo) { mutableStateOf(0) }
    var opened by remember(repo) { mutableStateOf<GhIssue?>(null) }
    var showNew by remember(repo) { mutableStateOf(false) }

    LaunchedEffect(loading) { onLoading(loading) }
    DisposableEffect(Unit) { onDispose { onLoading(false) } }

    LaunchedEffect(repo, state, reload) {
        loading = true
        error = null
        try {
            var number = 1
            var first = GithubTools.issues(repo, state, number)
            while (first.issues.isEmpty() && first.rawCount >= PAGE_SIZE && number < 10) {
                first = GithubTools.issues(repo, state, ++number)
            }
            issues = first.issues
            page = number
            more = first.rawCount >= PAGE_SIZE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            issues = emptyList()
            error = GithubTools.describe(e)
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            StateFilterButton(state) { state = it }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { showNew = true }, enabled = busy == null) { Icon(Vectors.Add, contentDescription = "New issue") }
        }
        HorizontalDivider()
        error?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }

        ForgePullRefresh(refreshing = loading, onRefresh = { reload++ }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && issues.isEmpty() -> Box(Modifier.fillMaxSize())
                issues.isEmpty() && error == null && !more ->
                    ForgeEmptyState(Vectors.GitHub, "No ${if (state == "all") "" else "$state "}issues", "Issues for this repository appear here.", Modifier.fillMaxSize())
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(issues, key = { it.number }) { i ->
                            Column(Modifier.fillMaxWidth().clickable { opened = i }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        i.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    IssueChip(i)
                                }
                                Text(
                                    "#${i.number} · ${i.author} · ${formatTime(i.createdAt)}" + if (i.comments > 0) " · ${i.comments} 💬" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (i.labels.isNotEmpty()) {
                                    Text(
                                        i.labels.joinToString("  ·  "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                        if (more) {
                            item(key = "more") {
                                LoadMoreButton(loading = loadingMore, onClick = {
                                        scope.launch {
                                            loadingMore = true
                                            try {
                                                val next = GithubTools.issues(repo, state, page + 1)
                                                issues = issues + next.issues
                                                page += 1
                                                more = next.rawCount >= PAGE_SIZE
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

    opened?.let { i ->
        IssueDialog(repo, i) {
            opened = null
            reload++
        }
    }

    if (showNew) {
        NewIssueDialog(
            repo = repo,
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
private fun IssueChip(i: GhIssue) {
    if (i.state == "closed") {
        ForgeChip("Closed", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
    } else {
        ForgeChip("Open", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
private fun IssueDialog(repo: GhRepo, initial: GhIssue, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var issue by remember(initial.number) { mutableStateOf(initial) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                ForgeToolbar(
                    extraLoading = working,
                    left = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) { Icon(Vectors.Close, contentDescription = xs("close", "Close")) }
                            Text("Issue #${issue.number}", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        }
                    },
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(Modifier.size(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectionContainer(Modifier.weight(1f, fill = false)) { Text(issue.title, style = MaterialTheme.typography.titleLarge) }
                        IssueChip(issue)
                    }
                    Text(
                        "Opened by ${issue.author} · ${formatTime(issue.createdAt)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (issue.labels.isNotEmpty()) {
                        Text(issue.labels.joinToString("  ·  "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    error?.let { InfoBlock(text = it, warning = true) }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            enabled = !working,
                            onClick = {
                                scope.launch {
                                    working = true
                                    error = null
                                    try {
                                        issue = GithubTools.setIssueOpen(repo, issue, issue.state == "closed")
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = GithubTools.describe(e)
                                    }
                                    working = false
                                }
                            },
                        ) {
                            Text(if (issue.state == "closed") "Reopen" else "Close issue")
                        }
                        TextButton(onClick = { uriHandler.openUri(issue.htmlUrl) }) {
                            Icon(Vectors.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("GitHub")
                        }
                    }

                    if (issue.body.isNotBlank()) {
                        HorizontalDivider()
                        SelectionContainer { Text(issue.body, style = MaterialTheme.typography.bodyMedium) }
                    }

                    HorizontalDivider()
                    CommentsSection(repo, issue.number)
                    Spacer(Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun NewIssueDialog(repo: GhRepo, onDismiss: () -> Unit, onCreated: (GhIssue) -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("New issue") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { ErrorText(it) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank() && !working,
                onClick = {
                    scope.launch {
                        working = true
                        error = null
                        try {
                            val created = GithubTools.createIssue(repo, title.trim(), body)
                            toast("Created issue #${created.number}")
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
