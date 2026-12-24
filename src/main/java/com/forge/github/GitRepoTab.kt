package com.forge.github

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.ui.text.font.FontWeight
import com.rk.components.XedDropdownMenuItem
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.activities.main.MainActivity
import com.rk.drawer.DrawerTab
import com.rk.drawer.DrawerTabState
import com.rk.file.FileSnapshot
import com.rk.file.FileObject
import com.rk.file.FileWrapper
import com.rk.filetree.FileTreeTab
import com.rk.icons.Icon
import com.rk.theme.greenStatus
import com.rk.utils.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GitRepoTab(private val tree: FileTreeTab) : DrawerTab() {
    override val root: FileObject
        get() = tree.root

    override var rootSnapshot: FileSnapshot?
        get() = tree.rootSnapshot
        set(value) {
            tree.rootSnapshot = value
        }

    private fun quickPath(): String? = (root as? FileWrapper)?.file?.absolutePath

    private fun findRepo(absPath: String?): GhRepo? {
        if (absPath == null) return null
        return GithubManager.repos.value.firstOrNull { GithubManager.localDir(it).absolutePath == absPath }
            ?: GithubManager.repoForDir(absPath)
    }

    @Composable
    override fun Content() {
        val repos by GithubManager.repos.collectAsStateWithLifecycle()
        val rootPath by produceState(quickPath(), root) {
            value = value ?: runCatching { root.getAbsolutePath() }.getOrNull()
        }
        val repo = remember(repos, rootPath) { findRepo(rootPath) }
        val busy by GithubManager.busy.collectAsStateWithLifecycle()
        val statuses by GitStatus.repos.collectAsStateWithLifecycle()
        var panelTab by remember { mutableStateOf<Int?>(null) }
        var branchMenu by remember { mutableStateOf(false) }
        var branchList by remember { mutableStateOf<List<BranchInfo>>(emptyList()) }
        val dirPath = repo?.let { GithubManager.localDir(it) }
        val status = dirPath?.let { statuses[it.absolutePath] }

        LaunchedEffect(dirPath) { dirPath?.let { GitStatus.refresh(it) } }
        LaunchedEffect(branchMenu, dirPath) {
            if (branchMenu && dirPath != null) {
                branchList = withContext(Dispatchers.IO) { runCatching { GitOps.branches(dirPath) }.getOrElse { emptyList() } }
            }
        }

        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { tree.Content() }

            if (repo != null) {
                Box(Modifier.fillMaxWidth().height(4.dp)) {
                    if (busy != null) LinearProgressIndicator(Modifier.fillMaxSize()) else HorizontalDivider()
                }
                val changeCount = status?.changes?.size ?: 0
                Row(
                    Modifier.fillMaxWidth().clickable { panelTab = if (changeCount > 0) 0 else 1 }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        busy ?: repo.fullName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (changeCount > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "$changeCount change${if (changeCount == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                    }
                }
                HorizontalDivider()
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { branchMenu = true },
                            enabled = busy == null,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(Vectors.Branch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                status?.branch ?: "Branch",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if ((status?.ahead ?: 0) > 0) {
                                Spacer(Modifier.width(6.dp))
                                Text("↑${status?.ahead}", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                            if ((status?.behind ?: 0) > 0) {
                                Spacer(Modifier.width(4.dp))
                                Text("↓${status?.behind}", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                            Spacer(Modifier.width(2.dp))
                            Icon(Vectors.ChevronDown, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(expanded = branchMenu, onDismissRequest = { branchMenu = false }) {
                            branchList.forEach { b ->
                                XedDropdownMenuItem(
                                    text = {
                                        Text(
                                            if (b.isRemote) "${b.name} (remote)" else b.name,
                                            fontWeight = if (b.isCurrent) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    trailingIcon = {
                                        if (b.isCurrent) Icon(Vectors.Check, contentDescription = "Current", modifier = Modifier.size(18.dp))
                                    },
                                    onClick = {
                                        branchMenu = false
                                        if (!b.isCurrent) {
                                            val d = GithubManager.localDir(repo)
                                            task(d, "Switching to ${b.name}…") {
                                                GitOps.checkout(d, b.name, b.isRemote)
                                                "Switched to ${b.name.removePrefix("origin/")}"
                                            }
                                        }
                                    },
                                )
                            }
                            HorizontalDivider()
                            XedDropdownMenuItem(
                                text = { Text("Manage branches") },
                                onClick = {
                                    branchMenu = false
                                    panelTab = 1
                                },
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = {
                                val d = GithubManager.localDir(repo)
                                GithubManager.runBusy("Fetching ${repo.fullName}…") {
                                    val msg = withContext(Dispatchers.IO) { GitOps.fetch(d, GithubManager.credentialsFor(d), GithubManager.monitor()) }
                                    toast(msg)
                                    GitStatus.refresh(d)
                                }
                            },
                            enabled = busy == null,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            Icon(Vectors.Fetch, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(xs("fetch", "Fetch"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { GithubManager.pull(repo) },
                            enabled = busy == null,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) {
                            BadgedBox(badge = { if ((status?.behind ?: 0) > 0) Badge(containerColor = MaterialTheme.colorScheme.primary) }) {
                                Icon(Vectors.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text(xs("pull", "Pull"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Button(onClick = { panelTab = 0 }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                        BadgedBox(badge = { if ((status?.ahead ?: 0) > 0 || status?.unpublished == true) Badge(containerColor = MaterialTheme.colorScheme.greenStatus) }) {
                            Icon(Vectors.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(xs("push", "Push"), maxLines = 1)
                    }
                }
            }
        }

        val tabToShow = panelTab
        if (tabToShow != null && repo != null) GitPanelDialog(repo, tabToShow) { panelTab = null }
    }

    override fun getName(): String = tree.getName()

    override fun getIcon(): Icon = Icon.VectorIcon(Vectors.GitFolder)

    override fun getState(): DrawerTabState = tree.getState()

    override fun isSupported(): Boolean {
        MainScope().launch {
            val usable = withContext(Dispatchers.IO) { root.isDirectory() && root.exists() }
            if (!usable) MainActivity.instance?.drawerViewModel?.removeDrawerTab(this@GitRepoTab, true)
        }
        return true
    }

    override fun onRemoved() = tree.onRemoved()

    override fun equals(other: Any?): Boolean = other is GitRepoTab && other.root == root

    override fun hashCode(): Int = root.hashCode()
}
