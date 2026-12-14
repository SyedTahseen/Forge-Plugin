package com.forge.github

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.activities.main.MainActivity
import com.rk.activities.main.ui.drawerStateRef
import com.rk.components.SingleInputDialog
import com.rk.components.XedDropdownMenuItem
import com.rk.components.XedTab
import com.rk.filetree.FileNameIcon
import com.rk.git.GitCommit
import com.rk.git.GitGraphView
import com.rk.utils.toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun task(dir: File, label: String, op: () -> String?) {
    GithubManager.runBusy(label) {
        val message = withContext(Dispatchers.IO) { op() }
        if (!message.isNullOrBlank()) toast(message)
        GitStatus.refresh(dir)
        GithubManager.refreshTree()
    }
}

internal fun taskResult(dir: File, label: String, op: () -> OpResult) {
    GithubManager.runBusy(label) {
        val result = withContext(Dispatchers.IO) { op() }
        GithubManager.report(result)
        GitStatus.refresh(dir)
        GithubManager.refreshTree()
    }
}

internal fun statusLine(s: RepoStatus?): String {
    if (s == null) return ""
    return buildString {
        append(s.branch)
        if (s.ahead > 0) append("  ↑${s.ahead}")
        if (s.behind > 0) append("  ↓${s.behind}")
        if (s.changes.isNotEmpty()) append("  •  ${s.changes.size} change${if (s.changes.size == 1) "" else "s"}")
    }
}

@Composable
internal fun GitPanelDialog(repo: GhRepo, startTab: Int, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { PanelBody(repo, startTab, onDismiss) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PanelBody(repo: GhRepo, startTab: Int, onDismiss: () -> Unit) {
    val dir = remember(repo) { GithubManager.localDir(repo) }
    val statuses by GitStatus.repos.collectAsStateWithLifecycle()
    val status = statuses[dir.absolutePath]
    var tab by remember { mutableStateOf(startTab) }

    LaunchedEffect(dir) { GitStatus.refresh(dir) }
    var panelRefreshing by remember { mutableStateOf(false) }
    val panelScope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        ForgeToolbar(
            left = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Vectors.Close, contentDescription = xs("close", "Close")) }
                    Column {
                        Text(repo.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            statusLine(status),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
        )
        ErrorBanner()

        val labels =
            listOf(
                xs("changes", "Changes") + status?.changes?.size?.takeIf { it > 0 }?.let { " ($it)" }.orEmpty(),
                "Branches",
                xs("history", "History"),
                "Tags",
                "Stash",
            )
        GitTabBar(labels = labels, selected = tab, onSelect = { tab = it })
        HorizontalDivider()

        ForgePullRefresh(
            refreshing = panelRefreshing,
            onRefresh = {
                panelScope.launch {
                    panelRefreshing = true
                    GitStatus.refresh(dir)
                    kotlinx.coroutines.delay(700)
                    panelRefreshing = false
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when (tab) {
                0 -> ChangesTab(dir, status, onDismiss)
                1 -> BranchesTab(dir, status)
                2 -> HistoryTab(dir, onDismiss)
                3 -> TagsTab(repo, dir)
                else -> StashTab(dir, status?.changes.orEmpty())
            }
        }
    }
}

@Composable
internal fun GitTabBar(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val scroll = rememberScrollState()
    val lefts = remember { IntArray(8) }
    val widths = remember { IntArray(8) }
    val accent = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewport = with(androidx.compose.ui.platform.LocalDensity.current) { maxWidth.roundToPx() }
        LaunchedEffect(selected, labels.size, viewport) {
            if (selected in lefts.indices && widths[selected] > 0) {
                scroll.animateScrollTo((lefts[selected] - (viewport - widths[selected]) / 2).coerceAtLeast(0))
            }
        }
        Row(Modifier.horizontalScroll(scroll)) {
            labels.forEachIndexed { i, label ->
                Box(
                    Modifier.widthIn(min = 72.dp)
                        .onGloballyPositioned {
                            if (i in lefts.indices) {
                                lefts[i] = it.positionInParent().x.toInt()
                                widths[i] = it.size.width
                            }
                        }
                        .drawBehind {
                            if (i == selected) {
                                val h = 3.dp.toPx()
                                drawLine(accent, Offset(12.dp.toPx(), size.height - h / 2), Offset(size.width - 12.dp.toPx(), size.height - h / 2), strokeWidth = h)
                            }
                        },
                    propagateMinConstraints = true,
                ) {
                    XedTab(
                        selected = selected == i,
                        onClick = { onSelect(i) },
                        text = { Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChangesTab(dir: File, status: RepoStatus?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    val changes = status?.changes.orEmpty()
    val ahead = status?.ahead ?: 0
    val unpublished = status?.unpublished == true

    var unchecked by remember(dir) { mutableStateOf(setOf<String>()) }
    var message by remember(dir) { mutableStateOf("Update") }
    var amend by remember(dir) { mutableStateOf(false) }
    var messageMenu by remember { mutableStateOf(false) }
    var force by remember(dir) { mutableStateOf(false) }
    var forcePushOnly by remember { mutableStateOf(false) }
    var discardOf by remember { mutableStateOf<FileChange?>(null) }
    var confirmForce by remember { mutableStateOf(false) }
    var confirmAbort by remember { mutableStateOf(false) }
    var viewDiff by remember { mutableStateOf<DiffTarget?>(null) }

    val selected = changes.filter { it.path !in unchecked }
    val allChecked = changes.isNotEmpty() && selected.size == changes.size

    LaunchedEffect(amend) {
        if (amend) {
            val last = withContext(Dispatchers.IO) { GitOps.lastCommitMessage(dir) }
            if (!last.isNullOrBlank()) message = last
        }
    }

    fun commit(push: Boolean) {
        val all = changes
        val sel = selected
        val msg = message.trim()
        val am = amend
        val fp = force
        amend = false
        force = false
        GithubManager.runBusy(if (push) "Committing & pushing…" else "Committing…") {
            var committed = false
            val result =
                withContext(Dispatchers.IO) {
                    val (name, email) = GithubManager.identityFor(dir)
                    val id = GitOps.commit(dir, all, sel, msg, am, name, email)
                    committed = true
                    if (!push) {
                        OpResult(true, "Committed $id")
                    } else {
                        val r = GitOps.push(dir, fp, GithubManager.credentialsFor(dir), GithubManager.monitor())
                        if (r.ok) OpResult(true, "Committed $id · ${r.message}")
                        else OpResult(false, "Committed $id, but the push failed:\n${r.message}")
                    }
                }
            if (committed) {
                ForgePrefs.addMessage(msg)
                message = ""
            }
            GithubManager.report(result)
            GitStatus.refresh(dir)
        }
    }

    fun pushOnly() {
        val fp = force
        force = false
        taskResult(dir, "Pushing…") { GitOps.push(dir, fp, GithubManager.credentialsFor(dir), GithubManager.monitor()) }
    }

    Column(Modifier.fillMaxSize()) {
        status?.state?.let { state ->
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$state in progress. Resolve conflicts, then commit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { confirmAbort = true }) { Text(xs("abort", "Abort")) }
            }
        }

        val conflicted = changes.filter { it.kind == ChangeKind.CONFLICTING }
        if (conflicted.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${conflicted.size} file${if (conflicted.size == 1) "" else "s"} with conflicts. Fix them in the editor, then commit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        scope.launch {
                            GithubTools.openInEditor(File(conflicted.first().absolutePath))
                            GithubManager.requestCloseDrawer()
                        }
                    }
                ) {
                    Text("Resolve")
                }
            }
        }

        if (ahead > 0 || unpublished) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        unpublished && ahead > 0 -> "New branch, not on GitHub yet · $ahead commit${if (ahead == 1) "" else "s"} to push"
                        unpublished -> "New branch, not on GitHub yet"
                        else -> "$ahead commit${if (ahead == 1) "" else "s"} ready to push"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = busy == null,
                    onClick = {
                        forcePushOnly = true
                        if (force) confirmForce = true else pushOnly()
                    },
                ) {
                    Icon(Vectors.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(xs("push", "Push"))
                }
            }
        }

        if (changes.isEmpty()) {
            ForgeEmptyState(
                Vectors.Check,
                "Working tree clean",
                if (status == null) "Reading status…" else "Nothing to commit",
                Modifier.weight(1f),
            )
        } else {
            Row(Modifier.fillMaxWidth().padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = allChecked,
                    onCheckedChange = { unchecked = if (allChecked) changes.map { it.path }.toSet() else emptySet() },
                )
                Text(
                    "${selected.size} of ${changes.size} selected",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider()
            val conflictsTitle = xs("conflicts", "Conflicts")
            val changesTitle = xs("changes", "Changes")
            val untrackedTitle = xs("untracked", "Untracked")
            LazyColumn(Modifier.weight(1f)) {
                val groups =
                    listOf(
                        conflictsTitle to changes.filter { it.kind == ChangeKind.CONFLICTING },
                        changesTitle to changes.filter { it.kind != ChangeKind.CONFLICTING && it.kind != ChangeKind.UNTRACKED },
                        untrackedTitle to changes.filter { it.kind == ChangeKind.UNTRACKED },
                    )
                groups.forEach { (title, group) ->
                    if (group.isNotEmpty()) {
                        item(key = "header-$title") { SectionHeader(title, group.size) }
                        items(group, key = { it.path }) { c ->
                            ChangeRow(
                                change = c,
                                checked = c.path !in unchecked,
                                onToggle = { unchecked = if (c.path in unchecked) unchecked - c.path else unchecked + c.path },
                                onOpen = {
                                    if (c.kind == ChangeKind.CONFLICTING) {
                                        scope.launch {
                                            GithubTools.openInEditor(File(c.absolutePath))
                                            GithubManager.requestCloseDrawer()
                                        }
                                    } else {
                                        viewDiff = DiffTarget(c.path, null)
                                    }
                                },
                                onDiscard = { discardOf = c },
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            OutlinedTextField(
                value = message,
                onValueChange = { message = it },
                enabled = busy == null,
                placeholder = { Text(xs("commit_message", "Commit message")) },
                trailingIcon = {
                    Box {
                        IconButton(onClick = { messageMenu = true }, enabled = busy == null) {
                            Icon(Vectors.ChevronDown, contentDescription = "Message templates and recent messages")
                        }
                        DropdownMenu(expanded = messageMenu, onDismissRequest = { messageMenu = false }) {
                            listOf("feat:", "fix:", "docs:", "refactor:", "test:", "chore:").forEach { prefix ->
                                XedDropdownMenuItem(
                                    text = { Text(prefix) },
                                    onClick = {
                                        messageMenu = false
                                        val body = message.trimStart().replace(Regex("^(feat|fix|docs|refactor|test|chore):\\s*"), "")
                                        message = if (body.equals("Update", ignoreCase = true)) "$prefix " else "$prefix $body"
                                    },
                                )
                            }
                            val recentMessages = remember(messageMenu) { ForgePrefs.recentMessages() }
                            if (recentMessages.isNotEmpty()) {
                                HorizontalDivider()
                                recentMessages.forEach { m ->
                                    XedDropdownMenuItem(
                                        text = { Text(m.lineSequence().first(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                        onClick = {
                                            messageMenu = false
                                            message = m
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                minLines = 1,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth()) {
                ToggleRow("Amend", amend, busy == null, Modifier.weight(1f)) { amend = it }
                ToggleRow("Force push", force, busy == null, Modifier.weight(1f), danger = true) { force = it }
            }
            val canCommit = busy == null && message.isNotBlank() && (selected.isNotEmpty() || amend)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { commit(push = false) },
                    enabled = canCommit,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(Vectors.Commit, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.size(6.dp))
                    Text(if (amend) "Amend" else "Commit", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = {
                        forcePushOnly = false
                        if (force) confirmForce = true else commit(push = true)
                    },
                    enabled = canCommit,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(Vectors.Upload, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.size(6.dp))
                    Text(if (amend) "Amend & push" else "Commit & push", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }

    discardOf?.let { c ->
        val what = if (c.kind == ChangeKind.UNTRACKED || c.kind == ChangeKind.ADDED) "deletes ${c.path}" else "restores ${c.path} to the last commit"
        ConfirmDialog2(
            title = "Discard changes?",
            text = "This $what. It can't be undone.",
            confirm = "Discard",
            onConfirm = { task(dir, "Discarding…") { GitOps.discard(dir, c); null } },
            onDismiss = { discardOf = null },
        )
    }

    if (confirmForce) {
        ConfirmDialog2(
            title = "Force push?",
            text = "This replaces the branch on GitHub with your local history. Commits that only exist on GitHub are lost.",
            confirm = "Force push",
            onConfirm = {
                if (forcePushOnly) pushOnly() else commit(push = true)
            },
            onDismiss = { confirmForce = false },
        )
    }

    viewDiff?.let { target -> FileDiffDialog(dir, target, onOpenedAsText = onClose) { viewDiff = null } }

    if (confirmAbort) {
        ConfirmDialog2(
            title = "Abort ${status?.state ?: "operation"}?",
            text = "Your working tree is reset to the last commit. Uncommitted changes are lost.",
            confirm = "Abort",
            onConfirm = { task(dir, "Aborting…") { GitOps.abortMerge(dir); "Aborted" } },
            onDismiss = { confirmAbort = false },
        )
    }
}

@Composable
private fun ConfirmDialog2(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = title,
        message = text,
        confirmLabel = confirm,
        destructive = true,
        onDismiss = onDismiss,
        onConfirm = {
            onDismiss()
            onConfirm()
        },
    )
}

@Composable
private fun ChangeRow(change: FileChange, checked: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, onDiscard: () -> Unit) {
    val color = change.kind.color()
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Text(change.kind.letter, color = color, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.width(18.dp))
        FileNameIcon(fileName = change.path.substringAfterLast('/'), isDirectory = false)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(
                change.path.substringAfterLast('/'),
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val folder = change.path.substringBeforeLast('/', "")
            if (folder.isNotEmpty()) {
                Text(
                    folder,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onDiscard) { Icon(Vectors.Delete, contentDescription = "Discard", modifier = Modifier.size(20.dp)) }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, enabled: Boolean, modifier: Modifier = Modifier, danger: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(
        modifier.height(36.dp).clickable(enabled = enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, enabled = enabled, onCheckedChange = null)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = if (danger && checked) MaterialTheme.colorScheme.error else Color.Unspecified)
    }
}

@Composable
private fun BranchesTab(dir: File, status: RepoStatus?) {
    val branchCtx = androidx.compose.ui.platform.LocalContext.current
    val version by GitStatus.version.collectAsStateWithLifecycle()
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    var branches by remember { mutableStateOf<List<BranchInfo>?>(null) }
    LaunchedEffect(dir, version) {
        branches = withContext(Dispatchers.IO) { runCatching { GitOps.branches(dir) }.getOrElse { emptyList() } }
    }

    var showNew by remember { mutableStateOf(false) }
    var renameOf by remember { mutableStateOf<String?>(null) }
    var deleteOf by remember { mutableStateOf<String?>(null) }
    val current = status?.branch.orEmpty()
    val list = branches

    fun checkout(b: BranchInfo) {
        task(dir, "Switching to ${b.name}…") {
            GitOps.checkout(dir, b.name, b.isRemote)
            "Switched to ${b.name.removePrefix("origin/")}"
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Branches", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { showNew = true }, enabled = busy == null) {
                Icon(Vectors.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(xs("new_branch", "New branch"))
            }
        }
        HorizontalDivider()
        if (list == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(list, key = { it.name }) { b ->
                    var menu by remember { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !b.isCurrent && busy == null) { checkout(b) }.padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Vectors.Branch,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = if (b.isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(
                                b.name,
                                fontWeight = if (b.isCurrent) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val note = if (b.isCurrent) "Current branch" else if (b.isRemote) "On GitHub only" else null
                            if (note != null) {
                                Text(note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Box {
                            IconButton(onClick = { menu = true }, enabled = busy == null) {
                                Icon(Vectors.MoreVert, contentDescription = "Branch actions")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                XedDropdownMenuItem(
                                    text = { Text("Copy name") },
                                    leadingIcon = { Icon(Vectors.Copy, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    onClick = {
                                        menu = false
                                        copyText(branchCtx, "branch name", b.name)
                                    },
                                )
                                if (!b.isCurrent) {
                                    XedDropdownMenuItem(text = { Text(xs("checkout", "Checkout")) }, onClick = { menu = false; checkout(b) })
                                    XedDropdownMenuItem(
                                        text = { Text("Merge into $current") },
                                        onClick = {
                                            menu = false
                                            taskResult(dir, "Merging ${b.name}…") { GitOps.merge(dir, b.name) }
                                        },
                                    )
                                    XedDropdownMenuItem(
                                        text = { Text("Rebase $current onto this") },
                                        onClick = {
                                            menu = false
                                            taskResult(dir, "Rebasing…") { GitOps.rebase(dir, b.name) }
                                        },
                                    )
                                }
                                if (!b.isRemote) {
                                    XedDropdownMenuItem(text = { Text(xs("rename", "Rename")) }, onClick = { menu = false; renameOf = b.name })
                                    if (!b.isCurrent) {
                                        XedDropdownMenuItem(text = { Text(xs("delete", "Delete")) }, onClick = { menu = false; deleteOf = b.name })
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    if (showNew) {
        var name by remember { mutableStateOf("") }
        var base by remember { mutableStateOf(current) }
        var baseMenu by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text(xs("new_branch", "New branch")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it.replace(' ', '-') },
                        label = { Text("Branch name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Start from", style = MaterialTheme.typography.labelMedium)
                    Box {
                        OutlinedButton(onClick = { baseMenu = true }) {
                            Icon(Vectors.Branch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(base.ifBlank { "HEAD" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = baseMenu, onDismissRequest = { baseMenu = false }) {
                            list.orEmpty().forEach { b ->
                                XedDropdownMenuItem(text = { Text(b.name) }, onClick = { base = b.name; baseMenu = false })
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && base.isNotBlank(),
                    onClick = {
                        showNew = false
                        val n = name.trim()
                        task(dir, "Creating $n…") {
                            GitOps.createBranch(dir, n, base)
                            "Created and switched to $n"
                        }
                    },
                ) {
                    Text(xs("create", "Create"))
                }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text(xs("cancel", "Cancel")) } },
        )
    }

    renameOf?.let { old ->
        var name by remember(old) { mutableStateOf(old) }
        SingleInputDialog(
            title = "Rename branch",
            inputLabel = "New name",
            inputValue = name,
            onInputValueChange = { name = it },
            confirmText = "Rename",
            confirmEnabled = name.isNotBlank() && name != old,
            onConfirm = {
                val n = name.trim().replace(' ', '-')
                task(dir, "Renaming…") {
                    GitOps.renameBranch(dir, old, n)
                    "Renamed to $n"
                }
            },
            onDismiss = { renameOf = null },
            onFinish = { renameOf = null },
        )
    }

    deleteOf?.let { name ->
        ConfirmDialog2(
            title = "Delete branch?",
            text = "Deletes the local branch \"$name\", even if it was never merged. The branch on GitHub is not touched.",
            confirm = "Delete",
            onConfirm = {
                task(dir, "Deleting…") {
                    GitOps.deleteBranch(dir, name)
                    "Deleted $name"
                }
            },
            onDismiss = { deleteOf = null },
        )
    }
}

@Composable
private fun HistoryTab(dir: File, onClose: () -> Unit) {
    val version by GitStatus.version.collectAsStateWithLifecycle()
    var commits by remember { mutableStateOf<List<CommitInfo>?>(null) }
    var selected by remember { mutableStateOf<CommitInfo?>(null) }
    LaunchedEffect(dir, version) {
        commits = withContext(Dispatchers.IO) { runCatching { GitOps.log(dir) }.getOrElse { emptyList() } }
    }

    val list = commits
    when {
        list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        list.isEmpty() -> ForgeEmptyState(Vectors.Branch, "No commits", "Commit your first change from the Changes tab.")
        else -> {
            val xedCommits = remember(list) { list.map { GitCommit(it.hash, it.author, it.date, it.message, it.parents, it.lane) } }
            val byHash = remember(list) { list.associateBy { it.hash } }
            GitGraphView(xedCommits) { c -> selected = byHash[c.hash] }
        }
    }
    selected?.let { CommitDialog(dir, it, onClose) { selected = null } }
}

@Composable
private fun CommitDialog(dir: File, commit: CommitInfo, onClose: () -> Unit, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var viewDiff by remember { mutableStateOf<DiffTarget?>(null) }
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("EEE MMM dd, yyyy HH:mm", Locale.getDefault()) }
    var files by remember(commit.hash) { mutableStateOf<List<FileChange>?>(null) }
    var body by remember(commit.hash) { mutableStateOf(commit.message) }
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    var showRevert by remember { mutableStateOf(false) }
    var showReset by remember { mutableStateOf(false) }

    LaunchedEffect(commit.hash) {
        withContext(Dispatchers.IO) {
            runCatching { GitOps.fullMessage(dir, commit.hash) }.getOrNull()?.let { body = it }
            files = runCatching { GitOps.commitChanges(dir, commit.hash) }.getOrElse { emptyList() }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(commit.message, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (commit.author.isNotBlank()) Text(commit.author, fontWeight = FontWeight.Bold)
                Text(dateFormat.format(Date(commit.date)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    commit.hash,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier =
                        Modifier.clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Commit hash", commit.hash))
                            toast("Hash copied")
                        },
                )
                if (commit.refs.isNotEmpty()) {
                    Text(commit.refs.joinToString(", "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                if (body.trim() != commit.message.trim()) Text(body, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { showRevert = true },
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("Revert", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { showReset = true },
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text("Reset to here", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Text("Changed files", style = MaterialTheme.typography.labelLarge)
                val f = files
                when {
                    f == null -> CircularProgressIndicator(Modifier.size(20.dp))
                    f.isEmpty() -> Text("No file changes", style = MaterialTheme.typography.bodySmall)
                    else ->
                        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                            for (c in f) {
                                val color = c.kind.color()
                                Row(Modifier.fillMaxWidth().clickable { viewDiff = DiffTarget(c.path, commit.hash) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(c.kind.letter, color = color, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.width(20.dp))
                                    Text(
                                        c.path,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = color,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(xs("close", "Close")) } },
    )

    viewDiff?.let { target -> FileDiffDialog(dir, target, onOpenedAsText = { onDismiss(); onClose() }) { viewDiff = null } }

    if (showRevert) {
        ConfirmDialog(
            title = "Revert this commit?",
            message =
                "A new commit is added that undoes \"${commit.message.lineSequence().first().take(60)}\". " +
                    "History is kept, so this is safe even if the commit is already on GitHub. Push afterwards to publish it.",
            confirmLabel = "Revert",
            onDismiss = { showRevert = false },
            onConfirm = {
                showRevert = false
                onDismiss()
                taskResult(dir, "Reverting…") {
                    val (name, email) = GithubManager.identityFor(dir)
                    GitOps.revert(dir, commit.hash, name, email)
                }
            },
        )
    }
    if (showReset) {
        ResetDialog(
            dir = dir,
            commit = commit,
            onDismiss = { showReset = false },
            onConfirm = { mode ->
                showReset = false
                onDismiss()
                taskResult(dir, "Resetting…") { GitOps.reset(dir, commit.hash, mode) }
            },
        )
    }
}

@Composable
private fun ResetDialog(dir: File, commit: CommitInfo, onDismiss: () -> Unit, onConfirm: (ResetMode) -> Unit) {
    var mode by remember { mutableStateOf(ResetMode.Mixed) }
    var onRemote by remember { mutableStateOf(false) }
    LaunchedEffect(commit.hash) { onRemote = withContext(Dispatchers.IO) { GitOps.isOnRemote(dir, commit.hash) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reset branch to ${commit.hash.take(7)}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Commits after this one are removed from the branch.", style = MaterialTheme.typography.bodyMedium)
                ResetMode.entries.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().clickable { mode = m }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        RadioButton(selected = mode == m, onClick = { mode = m })
                        Column(Modifier.padding(top = 12.dp)) {
                            Text(m.label, style = MaterialTheme.typography.titleSmall)
                            Text(m.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (onRemote) {
                    Text(
                        "This commit is already on GitHub. After resetting, pushing needs Force push (Changes tab), which overwrites the branch on GitHub.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(mode) },
                colors =
                    if (mode == ResetMode.Hard) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    else ButtonDefaults.textButtonColors(),
            ) {
                Text("Reset (${mode.label})")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(xs("cancel", "Cancel")) } },
    )
}
