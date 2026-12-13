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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.components.InfoBlock
import com.rk.filetree.FileNameIcon
import com.rk.utils.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ReleasesTab(repo: GhRepo, branch: String, onLoading: (Boolean) -> Unit = {}) {
    val busy by GithubManager.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var releases by remember(repo) { mutableStateOf<List<GhRelease>>(emptyList()) }
    var loading by remember(repo) { mutableStateOf(true) }
    var loadingMore by remember(repo) { mutableStateOf(false) }
    var error by remember(repo) { mutableStateOf<String?>(null) }
    var page by remember(repo) { mutableStateOf(1) }
    var more by remember(repo) { mutableStateOf(false) }
    var expanded by remember(repo) { mutableStateOf<Long?>(null) }
    var reload by remember(repo) { mutableStateOf(0) }
    var showNew by remember(repo) { mutableStateOf(false) }

    LaunchedEffect(loading) { onLoading(loading) }
    DisposableEffect(Unit) { onDispose { onLoading(false) } }

    LaunchedEffect(repo, reload) {
        loading = true
        error = null
        try {
            val first = GithubTools.releases(repo, 1)
            releases = first
            page = 1
            more = first.size >= PAGE_SIZE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            releases = emptyList()
            error = GithubTools.describe(e)
        }
        loading = false
    }

    if (showNew) {
        NewReleaseDialog(
            repo = repo,
            fixedTag = null,
            targetBranch = branch,
            onDismiss = { showNew = false },
            onCreated = {
                showNew = false
                reload++
            },
        )
    }

    Column(Modifier.fillMaxSize()) {
        error?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (loading && releases.isEmpty()) {
                Box(Modifier.fillMaxSize())
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "source") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Source · $branch",
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "Download this branch as a ZIP, no clone needed",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { GithubTools.downloadSource(repo, branch) }, enabled = busy == null) {
                                Icon(Vectors.Download, contentDescription = "Download branch as ZIP")
                            }
                            if (repo.canAdmin) {
                                IconButton(onClick = { showNew = true }, enabled = busy == null) {
                                    Icon(Vectors.Add, contentDescription = "New release")
                                }
                            }
                            IconButton(onClick = { reload++ }) {
                                Icon(Vectors.Refresh, contentDescription = "Refresh releases")
                            }
                        }
                        HorizontalDivider()
                    }

                    if (releases.isEmpty() && error == null) {
                        item(key = "empty") {
                            Column(
                                Modifier.fillMaxWidth().padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    Vectors.Tag,
                                    contentDescription = null,
                                    modifier = Modifier.size(40.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                )
                                Text("No releases", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${repo.name} hasn't published a release. You can still download its source above.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }

                    items(releases, key = { it.id }) { release ->
                        ReleaseRow(
                            repo = repo,
                            release = release,
                            expanded = expanded == release.id,
                            canDownload = busy == null,
                            onToggle = { expanded = if (expanded == release.id) null else release.id },
                        )
                    }

                    if (more) {
                        item(key = "more") {
                            TextButton(
                                enabled = !loadingMore,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    scope.launch {
                                        loadingMore = true
                                        try {
                                            val next = GithubTools.releases(repo, page + 1)
                                            releases = releases + next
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
}

@Composable
private fun ReleaseRow(repo: GhRepo, release: GhRelease, expanded: Boolean, canDownload: Boolean, onToggle: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                release.tag,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (release.draft) {
                ForgeChip("Draft", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                Spacer(Modifier.width(6.dp))
            }
            if (release.prerelease) {
                ForgeChip("Pre-release", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
        release.name.takeIf { it.isNotBlank() && it != release.tag }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) 3 else 1, overflow = TextOverflow.Ellipsis)
        }
        val meta =
            listOfNotNull(
                    release.publishedAt.take(10).takeIf { it.isNotBlank() },
                    release.author.takeIf { it.isNotBlank() }?.let { "@$it" },
                    release.assets.size.takeIf { it > 0 }?.let { "$it file${if (it == 1) "" else "s"}" },
                )
                .joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        if (expanded) {
            val notes = release.body.trim()
            if (notes.isNotEmpty()) {
                SelectionContainer {
                    Text(
                        if (notes.length > MAX_NOTES) notes.take(MAX_NOTES) + "\n…" else notes,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            release.assets.forEach { asset ->
                DownloadRow(
                    name = asset.name,
                    detail =
                        listOf(formatSize(asset.size), "${formatCount(asset.downloadCount)} download${if (asset.downloadCount == 1) "" else "s"}")
                            .joinToString(" · "),
                    enabled = canDownload,
                    onDownload = { GithubTools.downloadAsset(repo, asset) },
                )
            }
            if (release.zipballUrl.isNotBlank()) {
                DownloadRow(
                    name = "Source code (zip)",
                    detail = release.tag,
                    enabled = canDownload,
                    onDownload = { GithubTools.downloadReleaseSource(repo, release, tarball = false) },
                )
            }
            if (release.tarballUrl.isNotBlank()) {
                DownloadRow(
                    name = "Source code (tar.gz)",
                    detail = release.tag,
                    enabled = canDownload,
                    onDownload = { GithubTools.downloadReleaseSource(repo, release, tarball = true) },
                )
            }
            TextButton(onClick = { uriHandler.openUri(release.htmlUrl.ifBlank { "https://github.com/${repo.fullName}/releases" }) }) {
                Icon(Vectors.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open on GitHub")
            }
        }
    }
    HorizontalDivider()
}

@Composable
internal fun DownloadRow(name: String, detail: String, enabled: Boolean, onDownload: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        FileNameIcon(fileName = name, isDirectory = false)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onDownload, enabled = enabled) { Icon(Vectors.Download, contentDescription = "Download $name") }
    }
}

private const val MAX_NOTES = 4000

@Composable
internal fun NewReleaseDialog(
    repo: GhRepo,
    fixedTag: String?,
    targetBranch: String?,
    onDismiss: () -> Unit,
    onCreated: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tag by remember { mutableStateOf(fixedTag.orEmpty()) }
    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf(false) }
    var pre by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text("New release") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (fixedTag != null) {
                        "Push the tag first so the release points at the right commit."
                    } else {
                        "If the tag doesn't exist, GitHub creates it from ${targetBranch ?: repo.defaultBranch}."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = tag,
                    onValueChange = { tag = it.replace(' ', '-') },
                    label = { Text("Tag, e.g. v1.0.0") },
                    singleLine = true,
                    readOnly = fixedTag != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Release notes (optional)") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth().clickable { draft = !draft }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Save as draft", Modifier.weight(1f))
                    Switch(checked = draft, onCheckedChange = { draft = it })
                }
                Row(Modifier.fillMaxWidth().clickable { pre = !pre }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Pre-release", Modifier.weight(1f))
                    Switch(checked = pre, onCheckedChange = { pre = it })
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = tag.isNotBlank() && !working,
                onClick = {
                    scope.launch {
                        working = true
                        error = null
                        try {
                            val t = tag.trim()
                            val url =
                                GithubTools.createRelease(
                                    repo,
                                    t,
                                    title.trim().ifBlank { t },
                                    notes,
                                    draft,
                                    pre,
                                    if (fixedTag == null) (targetBranch ?: repo.defaultBranch) else null,
                                )
                            toast(if (draft) "Draft release saved" else "Release published")
                            onCreated(url)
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
