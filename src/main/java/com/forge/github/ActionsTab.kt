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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.components.InfoBlock
import com.rk.components.XedCard
import com.rk.components.XedDropdownMenuItem
import com.rk.theme.greenStatus
import com.rk.theme.yellowStatus
import com.rk.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

private enum class Tone {
    Good,
    Bad,
    Active,
    Quiet,
}

private fun statusOf(status: String, conclusion: String?): Pair<String, Tone> {
    if (status != "completed") {
        val tone = if (status == "pending") Tone.Quiet else Tone.Active
        return Pair(status.replace('_', ' '), tone)
    }
    val text = conclusion.orEmpty().replace('_', ' ')
    return when (conclusion) {
        "success" -> Pair("success", Tone.Good)
        "failure",
        "timed_out",
        "startup_failure" -> Pair(text, Tone.Bad)
        "action_required" -> Pair("action required", Tone.Active)
        null -> Pair("completed", Tone.Quiet)
        else -> Pair(text, Tone.Quiet)
    }
}

@Composable
private fun toneColor(tone: Tone): Color =
    when (tone) {
        Tone.Good -> MaterialTheme.colorScheme.greenStatus
        Tone.Bad -> MaterialTheme.colorScheme.error
        Tone.Active -> MaterialTheme.colorScheme.yellowStatus
        Tone.Quiet -> MaterialTheme.colorScheme.onSurfaceVariant
    }

@Composable
private fun StatusDot(tone: Tone, modifier: Modifier = Modifier, size: Int = 10) {
    Box(modifier.size(size.dp).clip(CircleShape).background(toneColor(tone)))
}

@Composable
internal fun ActionsTab(repo: GhRepo, branch: String, onLoading: (Boolean) -> Unit = {}) {
    val scope = rememberCoroutineScope()

    var workflows by remember(repo) { mutableStateOf<List<GhWorkflow>>(emptyList()) }
    var filter by remember(repo) { mutableStateOf<GhWorkflow?>(null) }
    var runs by remember(repo) { mutableStateOf<List<GhRun>>(emptyList()) }
    var loading by remember(repo) { mutableStateOf(true) }
    var loadingMore by remember(repo) { mutableStateOf(false) }
    var error by remember(repo) { mutableStateOf<String?>(null) }
    var page by remember(repo) { mutableStateOf(1) }
    var more by remember(repo) { mutableStateOf(false) }
    var reload by remember(repo) { mutableStateOf(0) }
    var openRun by remember(repo) { mutableStateOf<GhRun?>(null) }
    var filterMenu by remember { mutableStateOf(false) }
    var showDispatch by remember { mutableStateOf(false) }

    LaunchedEffect(loading) { onLoading(loading) }
    DisposableEffect(Unit) { onDispose { onLoading(false) } }

    LaunchedEffect(repo) {
        try {
            workflows = GithubTools.workflows(repo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
        }
    }

    LaunchedEffect(repo, filter, reload) {
        loading = true
        error = null
        try {
            val first = GithubTools.runs(repo, filter, 1)
            runs = first
            page = 1
            more = first.size >= PAGE_SIZE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runs = emptyList()
            error = GithubTools.describe(e)
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(
                    onClick = { filterMenu = true },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text(
                        filter?.name ?: "All workflows",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(Vectors.ChevronDown, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                    XedDropdownMenuItem(
                        text = { Text("All workflows") },
                        onClick = {
                            filter = null
                            filterMenu = false
                        },
                    )
                    workflows.forEach { w ->
                        XedDropdownMenuItem(
                            text = { Text(w.name) },
                            onClick = {
                                filter = w
                                filterMenu = false
                            },
                        )
                    }
                }
            }
            IconButton(onClick = { showDispatch = true }, enabled = workflows.isNotEmpty()) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Run workflow")
            }
            IconButton(onClick = { reload++ }) { Icon(Vectors.Refresh, contentDescription = "Refresh runs") }
        }
        HorizontalDivider()
        error?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && runs.isEmpty() -> Box(Modifier.fillMaxSize())
                runs.isEmpty() && error == null ->
                    ForgeEmptyState(
                        Icons.Filled.PlayArrow,
                        "No workflow runs",
                        if (filter == null) "${repo.name} has no GitHub Actions runs yet." else "${filter?.name} hasn't run yet.",
                    )
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(runs, key = { it.id }) { run -> RunRow(run) { openRun = run } }
                        if (more) {
                            item(key = "more") {
                                TextButton(
                                    enabled = !loadingMore,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        scope.launch {
                                            loadingMore = true
                                            try {
                                                val next = GithubTools.runs(repo, filter, page + 1)
                                                runs = runs + next.filter { n -> runs.none { it.id == n.id } }
                                                page += 1
                                                more = next.size >= PAGE_SIZE
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                error = GithubTools.describe(e)
                                            }
                                            loadingMore = false
                                        }
                                    },
                                ) {
                                    Text(if (loadingMore) "Loading…" else "Load more")
                                }
                            }
                        }
                    }
            }
        }
    }

    openRun?.let { run ->
        RunDialog(repo, run) {
            openRun = null
            reload++
        }
    }

    if (showDispatch) {
        DispatchDialog(
            repo = repo,
            workflows = workflows,
            defaultRef = branch,
            onDismiss = { showDispatch = false },
            onStarted = {
                showDispatch = false
                scope.launch {
                    delay(2000)
                    reload++
                }
            },
        )
    }
}

@Composable
private fun RunRow(run: GhRun, onClick: () -> Unit) {
    val (label, tone) = statusOf(run.status, run.conclusion)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp)) {
        StatusDot(tone, Modifier.padding(top = 5.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(run.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "${run.workflowName} #${run.number}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row {
                Text(label, style = MaterialTheme.typography.labelSmall, color = toneColor(tone), maxLines = 1)
                Text(
                    " · " + listOf(run.branch, run.event, formatTime(run.createdAt)).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun DispatchDialog(
    repo: GhRepo,
    workflows: List<GhWorkflow>,
    defaultRef: String,
    onDismiss: () -> Unit,
    onStarted: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val candidates = remember(workflows) { workflows.filter { it.state == "active" }.ifEmpty { workflows } }
    var selected by remember { mutableStateOf(candidates.firstOrNull()) }
    var ref by remember { mutableStateOf(defaultRef) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!running) onDismiss() },
        title = { Text("Run workflow") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Starts a run on GitHub. The workflow file needs 'on: workflow_dispatch'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                candidates.forEach { w ->
                    Row(
                        Modifier.fillMaxWidth().clickable { selected = w },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected?.id == w.id, onClick = { selected = w })
                        Column {
                            Text(w.name, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                w.path.substringAfterLast('/'),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = ref,
                    onValueChange = { ref = it },
                    label = { Text("Branch or tag") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected != null && ref.isNotBlank() && !running,
                onClick = {
                    val w = selected
                    if (w != null) {
                        scope.launch {
                            running = true
                            error = null
                            try {
                                GithubTools.dispatch(repo, w, ref.trim())
                                toast("Started ${w.name}")
                                onStarted()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = GithubTools.describe(e)
                            }
                            running = false
                        }
                    }
                },
            ) {
                Text(if (running) "Starting…" else "Run")
            }
        },
        dismissButton = { TextButton(enabled = !running, onClick = onDismiss) { Text(xs("cancel", "Cancel")) } },
    )
}

@Composable
private fun RunDialog(repo: GhRepo, initial: GhRun, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current

    var run by remember { mutableStateOf(initial) }
    var jobs by remember { mutableStateOf<List<GhJob>>(emptyList()) }
    var artifacts by remember { mutableStateOf<List<GhArtifact>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var acting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    var expandedJob by remember { mutableStateOf<Long?>(null) }
    var logJobId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(initial.id, reload) {
        var failures = 0
        while (true) {
            try {
                val fresh = GithubTools.run(repo, initial.id)
                run = fresh
                jobs = GithubTools.jobs(repo, fresh)
                artifacts =
                    if (fresh.status != "completed") {
                        emptyList()
                    } else {
                        try {
                            GithubTools.artifacts(repo, fresh)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            emptyList()
                        }
                    }
                error = null
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                if (failures >= 3 || jobs.isEmpty()) {
                    error = GithubTools.describe(e)
                    loading = false
                    break
                }
            }
            loading = false
            if (run.status == "completed") break
            delay(5000)
        }
    }

    fun act(done: String, block: suspend () -> Unit) {
        scope.launch {
            acting = true
            try {
                block()
                toast(done)
                delay(1500)
                reload++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = GithubTools.describe(e)
            }
            acting = false
        }
    }

    val (label, tone) = statusOf(run.status, run.conclusion)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                ForgeToolbar(
                    extraLoading = loading || acting,
                    left = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) { Icon(Vectors.Close, contentDescription = xs("close", "Close")) }
                            Column {
                                Text(
                                    "${run.workflowName} #${run.number}",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(label, style = MaterialTheme.typography.labelSmall, color = toneColor(tone), maxLines = 1)
                            }
                        }
                    },
                    right = { IconButton(onClick = { reload++ }) { Icon(Vectors.Refresh, contentDescription = "Refresh") } },
                )
                ErrorBanner()
                error?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }

                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(
                        run.title,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    XedCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            InfoLine("Branch", run.branch.ifBlank { "—" })
                            InfoLine("Event", run.event)
                            InfoLine("Started by", run.actor.ifBlank { "—" })
                            InfoLine("Started", formatTime(run.createdAt))
                            if (run.attempt > 1) InfoLine("Attempt", "#${run.attempt}")
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (run.status != "completed") {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                enabled = !acting,
                                onClick = { act("Cancelling run") { GithubTools.cancel(repo, run) } },
                            ) {
                                Text("Cancel run", maxLines = 1)
                            }
                        } else {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                enabled = !acting,
                                onClick = { act("Re-run started") { GithubTools.rerun(repo, run, failedOnly = false) } },
                            ) {
                                Text("Re-run", maxLines = 1)
                            }
                            if (run.conclusion == "failure" || run.conclusion == "timed_out") {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    enabled = !acting,
                                    onClick = { act("Re-run of failed jobs started") { GithubTools.rerun(repo, run, failedOnly = true) } },
                                ) {
                                    Text("Re-run failed", maxLines = 1)
                                }
                            }
                        }
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = { uriHandler.openUri(run.htmlUrl.ifBlank { "https://github.com/${repo.fullName}/actions/runs/${run.id}" }) },
                        ) {
                            Text(xs("github", "GitHub"), maxLines = 1)
                        }
                    }

                    SectionHeader("Jobs", jobs.size)
                    if (jobs.isEmpty() && !loading) {
                        Text(
                            "No jobs yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    jobs.forEach { job ->
                        JobRow(
                            job = job,
                            expanded = expandedJob == job.id,
                            onToggle = { expandedJob = if (expandedJob == job.id) null else job.id },
                            onLog = { logJobId = job.id },
                        )
                    }

                    if (artifacts.isNotEmpty()) {
                        SectionHeader("Artifacts", artifacts.size)
                        artifacts.forEach { a ->
                            Box(Modifier.padding(horizontal = 16.dp)) {
                                DownloadRow(
                                    name = a.name,
                                    detail = if (a.expired) "expired" else formatSize(a.size) + " · ZIP",
                                    enabled = !a.expired && busy == null,
                                    onDownload = { GithubTools.downloadArtifact(repo, a) },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.size(24.dp))
                }
            }
        }
    }

    jobs.firstOrNull { it.id == logJobId }?.let { job -> LogDialog(repo, job) { logJobId = null } }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(92.dp),
        )
        Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun JobRow(job: GhJob, expanded: Boolean, onToggle: () -> Unit, onLog: () -> Unit) {
    val (label, tone) = statusOf(job.status, job.conclusion)
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(tone)
            Spacer(Modifier.width(12.dp))
            Text(job.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = toneColor(tone), maxLines = 1)
        }
        if (expanded) {
            job.steps.forEach { step ->
                val (stepLabel, stepTone) = statusOf(step.status, step.conclusion)
                Row(Modifier.fillMaxWidth().padding(start = 38.dp, end = 16.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(stepTone, size = 8)
                    Spacer(Modifier.width(10.dp))
                    Text(step.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(stepLabel, style = MaterialTheme.typography.labelSmall, color = toneColor(stepTone), maxLines = 1)
                }
            }
            val running = job.status != "completed"
            if (!running) {
                TextButton(onClick = onLog, modifier = Modifier.padding(start = 28.dp)) { Text("View log") }
            } else if (job.status == "in_progress") {
                Row(Modifier.padding(start = 28.dp)) {
                    if (job.htmlUrl.isNotBlank()) {
                        TextButton(onClick = { uriHandler.openUri(job.htmlUrl) }) { Text("Open live log") }
                    }
                    TextButton(onClick = onLog) { Text("In-app log") }
                }
            } else {
                Text(
                    "Waiting for a runner. The log can be opened once the job starts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 38.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                )
            }
        }
        HorizontalDivider()
    }
}

private const val MAX_LOG_LINES = 2000

@Composable
private fun LogDialog(repo: GhRepo, job: GhJob, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var waiting by remember { mutableStateOf(false) }
    val live by rememberUpdatedState(job)
    val isRunning = job.status != "completed"

    LaunchedEffect(job.id) {
        while (true) {
            val running = live.status != "completed"
            try {
                text = GithubTools.jobLog(repo, live)
                error = null
                waiting = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (running) waiting = true else error = GithubTools.describe(e)
            }
            if (!running) break
            delay(10_000)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                ForgeToolbar(
                    extraLoading = (text == null && error == null) || isRunning,
                    left = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) { Icon(Vectors.Close, contentDescription = xs("close", "Close")) }
                            Text(job.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (isRunning) {
                                Spacer(Modifier.width(8.dp))
                                Text("live", style = MaterialTheme.typography.labelSmall, color = toneColor(Tone.Active))
                            }
                        }
                    },
                    right = {
                        TextButton(
                            enabled = text != null,
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Job log", text.orEmpty()))
                                toast("Log copied")
                            },
                        ) {
                            Text(xs("copy", "Copy"))
                        }
                    },
                )
                error?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
                if (waiting && text == null) {
                    Text(
                        "GitHub only publishes a job's log through its API after the job finishes, so a running job can't be read here. " +
                            "This screen checks every 10 seconds and fills in once the log exists. To watch the output right now, open the job on github.com.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    if (job.htmlUrl.isNotBlank()) {
                        val uriHandler = LocalUriHandler.current
                        TextButton(onClick = { uriHandler.openUri(job.htmlUrl) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text("Open live log on GitHub")
                        }
                    }
                    job.steps.forEach { step ->
                        val (stepLabel, stepTone) = statusOf(step.status, step.conclusion)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(stepTone, size = 8)
                            Spacer(Modifier.width(10.dp))
                            Text(step.name, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(stepLabel, style = MaterialTheme.typography.labelSmall, color = toneColor(stepTone), maxLines = 1)
                        }
                    }
                } else if (waiting) {
                    Text(
                        "Live log paused: GitHub isn't answering right now. Retrying…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                text?.let { full ->
                    val lines = remember(full) { full.lines() }
                    val shown = remember(lines) { if (lines.size > MAX_LOG_LINES) lines.takeLast(MAX_LOG_LINES) else lines }
                    if (shown.size < lines.size) {
                        Text(
                            "Showing the last ${shown.size} of ${lines.size} lines. Copy gets the whole log.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    val vertical = rememberScrollState()
                    val horizontal = rememberScrollState()
                    var follow by remember { mutableStateOf(true) }
                    LaunchedEffect(vertical) {
                        snapshotFlow { vertical.isScrollInProgress }.filter { !it }.collect {
                            follow = vertical.value >= vertical.maxValue - 150
                        }
                    }
                    LaunchedEffect(vertical) {
                        snapshotFlow { vertical.maxValue }.collect { max -> if (follow) vertical.scrollTo(max) }
                    }
                    val errorColor = MaterialTheme.colorScheme.error
                    val warnColor = MaterialTheme.colorScheme.yellowStatus
                    val groupColor = MaterialTheme.colorScheme.primary
                    val styled = remember(shown, errorColor, groupColor) { styleLog(shown, errorColor, warnColor, groupColor) }
                    SelectionContainer(Modifier.weight(1f).fillMaxWidth().verticalScroll(vertical).horizontalScroll(horizontal)) {
                        Text(
                            if (styled.text.isBlank()) AnnotatedString("(empty log)") else styled,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun styleLog(lines: List<String>, error: Color, warn: Color, group: Color): AnnotatedString =
    buildAnnotatedString {
        var first = true
        for (raw in lines) {
            if (raw.startsWith("##[endgroup]")) continue
            if (!first) append('\n')
            first = false
            when {
                raw.startsWith("##[group]") ->
                    withStyle(SpanStyle(color = group, fontWeight = FontWeight.Bold)) { append("▸ " + raw.removePrefix("##[group]")) }
                raw.startsWith("##[error]") -> withStyle(SpanStyle(color = error)) { append("✖ " + raw.removePrefix("##[error]")) }
                raw.startsWith("##[warning]") -> withStyle(SpanStyle(color = warn)) { append("⚠ " + raw.removePrefix("##[warning]")) }
                else -> append(raw)
            }
        }
    }
