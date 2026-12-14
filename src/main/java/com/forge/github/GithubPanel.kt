package com.forge.github

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.activities.main.ui.drawerStateRef
import com.rk.components.InfoBlock
import com.rk.components.SingleInputDialog
import com.rk.components.XedCard
import com.rk.components.XedDropdownMenuItem
import com.rk.components.getDrawerWidth
import com.rk.filetree.FileNameIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun GithubPanel() {
    val signedIn by GithubManager.signedIn.collectAsStateWithLifecycle()
    val adding by GithubManager.addingAccount.collectAsStateWithLifecycle()
    val activeUser by GithubManager.user.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<GhRepo?>(null) }
    var exploring by remember { mutableStateOf(false) }
    var showNotifications by remember { mutableStateOf(false) }
    val explore = remember { ExploreState(scope) }
    val openRepo: (GhRepo) -> Unit = { r ->
        ForgePrefs.addRecentRepo(r)
        showNotifications = false
        selected = r
    }

    LaunchedEffect(signedIn) {
        if (!signedIn) {
            selected = null
            exploring = false
            showNotifications = false
        }
    }
    LaunchedEffect(activeUser?.login) {
        selected = null
        exploring = false
        showNotifications = false
        if (signedIn) ForgeNotifications.refreshCount()
    }
    LaunchedEffect(Unit) { GithubManager.closeDrawer.collect { drawerStateRef.get()?.close() } }

    Box(Modifier.fillMaxSize()) {
        val repo = selected
        when {
            !signedIn || adding -> SignInScreen(adding = adding)
            repo != null -> RepoScreen(repo = repo, onBack = { selected = null })
            exploring -> ExploreScreen(state = explore, onBack = { exploring = false }, onOpen = openRepo)
            showNotifications -> NotificationsScreen(onBack = { showNotifications = false }, onOpenRepo = openRepo)
            else -> RepoListScreen(onOpen = openRepo, onExplore = { exploring = true }, onNotifications = { showNotifications = true })
        }
        DownloadedDialog()
    }
}

@Composable
internal fun ErrorBanner() {
    val error by GithubManager.error.collectAsStateWithLifecycle()
    error?.let { message ->
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(message, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = { GithubManager.clearError() }) {
                Icon(Vectors.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

@Composable
private fun SignInScreen(adding: Boolean) {
    val deviceCode by GithubManager.deviceCode.collectAsStateWithLifecycle()
    val loading by GithubManager.loading.collectAsStateWithLifecycle()
    var token by remember { mutableStateOf("") }
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val minHeight = maxHeight
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minHeight).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Vectors.GitHub, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(28.dp))
            }
            Text(if (adding) "Add account" else "Welcome to Forge", style = MaterialTheme.typography.titleLarge)
            Text(
                "Sign in to browse your repositories, edit files in tabs and push changes.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        ErrorBanner()

        val code = deviceCode
        if (code != null) {
            Text("Enter this code on GitHub:", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            XedCard(Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Text(
                        code.userCode,
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
            }
            Button(
                onClick = {
                    copyText(context, "code", code.userCode)
                    uriHandler.openUri(code.verificationUri)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Copy code & open GitHub")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Waiting for authorization…", style = MaterialTheme.typography.bodyMedium)
            }
            TextButton(onClick = { GithubManager.cancelDeviceFlow() }) { Text(xs("cancel", "Cancel")) }
        } else {
            if (GithubConfig.CLIENT_ID.isNotBlank()) {
                Button(onClick = { GithubManager.startDeviceFlow() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Sign in with GitHub")
                }
                HorizontalDivider()
                Text("Or use a personal access token", style = MaterialTheme.typography.labelLarge)
            }
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Personal access token") },
                shape = RoundedCornerShape(12.dp),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = { GithubManager.signInWithToken(token) },
                enabled = token.isNotBlank() && !loading,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (loading) "Checking…" else "Sign in")
            }
            if (adding) {
                OutlinedButton(onClick = { GithubManager.cancelAddAccount() }, modifier = Modifier.fillMaxWidth()) { Text(xs("cancel", "Cancel")) }
            }
            TextButton(
                onClick = {
                    uriHandler.openUri("https://github.com/settings/tokens/new?scopes=repo,workflow,delete_repo&description=Forge%20Editor")
                }
            ) {
                Text("Get token")
                Spacer(Modifier.width(6.dp))
                Icon(Vectors.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }
    }
    }
}

private sealed interface RepoDialog {
    data object Create : RepoDialog

    data object SignOut : RepoDialog

    data class Edit(val repo: GhRepo) : RepoDialog

    data class RemoveLocal(val repo: GhRepo) : RepoDialog

    data class Delete(val repo: GhRepo) : RepoDialog
}

private enum class RepoAction {
    Edit,
    ToggleArchive,
    RemoveLocal,
    Delete,
}

private fun isValidRepoName(name: String): Boolean =
    name.isNotEmpty() &&
        name != "." &&
        name != ".." &&
        name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' || it == '.' }

@Composable
private fun RepoListScreen(onOpen: (GhRepo) -> Unit, onExplore: () -> Unit, onNotifications: () -> Unit) {
    val user by GithubManager.user.collectAsStateWithLifecycle()
    val avatar by GithubManager.avatar.collectAsStateWithLifecycle()
    val repos by GithubManager.repos.collectAsStateWithLifecycle()
    val loading by GithubManager.loading.collectAsStateWithLifecycle()
    val cloned by GithubManager.cloned.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }
    var starred by remember(user?.login) { mutableStateOf<List<GhRepo>?>(null) }
    var starredFailed by remember(user?.login) { mutableStateOf(false) }
    val reposFailed by GithubManager.reposFailed.collectAsStateWithLifecycle()
    var starredLoading by remember { mutableStateOf(false) }
    var starredReload by remember { mutableIntStateOf(0) }
    val recent by ForgePrefs.recentRepos.collectAsStateWithLifecycle()
    val unread by ForgeNotifications.unread.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<RepoDialog?>(null) }
    val accounts by GithubManager.accounts.collectAsStateWithLifecycle()
    var accountMenu by remember { mutableStateOf(false) }
    var optionsMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val newRepo by GithubManager.newRepo.collectAsStateWithLifecycle()

    LaunchedEffect(newRepo) {
        if (newRepo != null) {
            query = ""
            listState.scrollToItem(0)
            GithubManager.clearNewRepo()
        }
    }

    LaunchedEffect(Unit) { ForgePrefs.loadRecentRepos() }
    LaunchedEffect(filter, user?.login, starredReload) {
        if (filter == 1 && starred == null) {
            starredLoading = true
            starredFailed = false
            try {
                starred = GithubTools.starred()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                starred = emptyList()
                starredFailed = true
                GithubManager.fail(e)
            }
            starredLoading = false
        }
    }

    val source =
        when (filter) {
            1 -> starred.orEmpty()
            2 -> recent
            else -> repos
        }
    val filtered =
        remember(source, query) {
            if (query.isBlank()) source
            else source.filter { it.fullName.contains(query, true) || it.description?.contains(query, true) == true }
        }

    Column(Modifier.fillMaxSize()) {
        ForgeToolbar(
            extraLoading = loading || starredLoading,
            showDivider = false,
            left = {
                Box {
                    TextButton(onClick = { accountMenu = true }) {
                        Box(
                            Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            val picture = avatar
                            if (picture != null) {
                                Image(
                                    bitmap = picture.asImageBitmap(),
                                    contentDescription = "Profile picture",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    Vectors.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        Text(
                            user?.name?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotBlank() }
                                ?: user?.login
                                ?: "Loading account…",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp).widthIn(max = 150.dp),
                        )
                        Icon(Vectors.ChevronDown, contentDescription = "Switch account", modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                        accounts.forEach { a ->
                            val active = a.login == user?.login
                            XedDropdownMenuItem(
                                text = {
                                    Column {
                                        Text("@${a.login}", fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                                        a.name?.takeIf { it.isNotBlank() }?.let {
                                            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                },
                                trailingIcon = { if (active) Icon(Vectors.Check, contentDescription = "Active", modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    accountMenu = false
                                    GithubManager.switchAccount(a.login)
                                },
                            )
                        }
                        HorizontalDivider()
                        XedDropdownMenuItem(
                            text = { Text("Add account") },
                            leadingIcon = { Icon(Vectors.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                accountMenu = false
                                GithubManager.startAddAccount()
                            },
                        )
                    }
                }
            },
            right = {
                IconButton(onClick = onNotifications) {
                    BadgedBox(
                        badge = {
                            if (unread > 0) Badge { Text(if (unread > 99) "99+" else unread.toString()) }
                        }
                    ) {
                        Icon(Vectors.Notifications, contentDescription = "Notifications")
                    }
                }
                Box {
                    IconButton(onClick = { optionsMenu = true }) { Icon(Vectors.Menu, contentDescription = "Menu") }
                    DropdownMenu(expanded = optionsMenu, onDismissRequest = { optionsMenu = false }) {
                        XedDropdownMenuItem(
                            text = { Text("New repository") },
                            leadingIcon = { Icon(Vectors.Add, contentDescription = null, modifier = Modifier.size(20.dp)) },
                            onClick = {
                                optionsMenu = false
                                dialog = RepoDialog.Create
                            },
                        )
                        XedDropdownMenuItem(
                            text = { Text("Search GitHub") },
                            leadingIcon = { Icon(Vectors.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                            onClick = {
                                optionsMenu = false
                                onExplore()
                            },
                        )
                        HorizontalDivider()
                        XedDropdownMenuItem(
                            text = { Text("Sign out") },
                            leadingIcon = { Icon(Vectors.Logout, contentDescription = null, modifier = Modifier.size(20.dp)) },
                            onClick = {
                                optionsMenu = false
                                dialog = RepoDialog.SignOut
                            },
                        )
                    }
                }
            },
        )

        ErrorBanner()
        TokenWarningBanner()
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(xs("search", "Search")) },
            trailingIcon =
                if (query.isNotEmpty()) {
                    { IconButton(onClick = { query = "" }) { Icon(Vectors.Close, contentDescription = "Clear") } }
                } else null,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("All", "Starred", "Recent").forEachIndexed { i, label ->
                FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(label) })
            }
        }
        Text(
            buildString {
                append("${source.size} ${if (source.size == 1) "repository" else "repositories"}")
                val privateCount = source.count { it.isPrivate }
                if (privateCount > 0) append(" · $privateCount private")
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        ForgePullRefresh(
            refreshing = loading || starredLoading,
            onRefresh = {
                if (filter == 1) {
                    starred = null
                    starredReload++
                } else {
                    GithubManager.refreshRepos()
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            val loadFailed = (filter == 0 && reposFailed) || (filter == 1 && starredFailed)
            if (filtered.isEmpty() && loadFailed && !loading) {
                ForgeEmptyState(Vectors.Branch, "Couldn't load repositories", "Pull down to try again.")
            } else if (filtered.isEmpty() && !loading) {
                ForgeEmptyState(
                    Vectors.Branch,
                    if (query.isBlank()) (if (filter == 1) "No starred repositories" else if (filter == 2) "No recent repositories" else "No repositories") else "No matches",
                    if (query.isBlank()) (if (filter == 1) "Repositories you star on GitHub appear here." else if (filter == 2) "Repositories you open appear here." else "Repositories you can access appear here.") else "Nothing matches \"$query\".",
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    items(filtered, key = { it.fullName }) { repo ->
                        RepoRow(
                            repo = repo,
                            isCloned = repo.fullName.lowercase() in cloned,
                            onClick = { onOpen(repo) },
                            onAction = { action ->
                                when (action) {
                                    RepoAction.Edit -> dialog = RepoDialog.Edit(repo)
                                    RepoAction.ToggleArchive -> GithubManager.setArchived(repo, !repo.archived)
                                    RepoAction.RemoveLocal -> dialog = RepoDialog.RemoveLocal(repo)
                                    RepoAction.Delete -> dialog = RepoDialog.Delete(repo)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        RepoDialog.Create ->
            CreateRepoDialog(
                onDismiss = { dialog = null },
                onCreate = { name, description, isPrivate, readme ->
                    dialog = null
                    GithubManager.createRepo(name, description, isPrivate, readme)
                },
            )
        RepoDialog.SignOut ->
            ConfirmDialog(
                title = "Sign out?",
                message = "@${user?.login ?: "This account"} is removed from this device, along with its token. Your other accounts stay signed in, and local clones stay where they are.",
                confirmLabel = "Sign out",
                onDismiss = { dialog = null },
                onConfirm = {
                    dialog = null
                    GithubManager.signOut()
                },
            )
        is RepoDialog.Edit ->
            EditRepoDialog(
                repo = d.repo,
                onDismiss = { dialog = null },
                onSave = { name, description, isPrivate ->
                    dialog = null
                    GithubManager.updateRepo(d.repo, name, description, isPrivate)
                },
            )
        is RepoDialog.RemoveLocal ->
            ConfirmDialog(
                title = "Remove local copy?",
                message =
                    "Deletes ${d.repo.fullName} from this device. Uncommitted changes and unpushed commits are lost. " +
                        "The repository on GitHub is not affected." +
                        GitStatus.repos.value[GithubManager.localDir(d.repo).absolutePath]
                            ?.takeIf { it.changes.isNotEmpty() || it.ahead > 0 || it.unpublished }
                            ?.let { "\n\nThis copy has ${it.changes.size} uncommitted change(s) and ${it.ahead} unpushed commit(s)." }
                            .orEmpty(),
                confirmLabel = "Remove",
                destructive = true,
                onDismiss = { dialog = null },
                onConfirm = {
                    dialog = null
                    GithubManager.removeLocal(d.repo)
                },
            )
        is RepoDialog.Delete ->
            DeleteRepoDialog(
                repo = d.repo,
                onDismiss = { dialog = null },
                onConfirm = {
                    dialog = null
                    GithubManager.deleteRepo(d.repo)
                },
            )
    }
}

@Composable
private fun RepoRow(repo: GhRepo, isCloned: Boolean, onClick: () -> Unit, onAction: (RepoAction) -> Unit) {
    val meta =
        listOfNotNull(repo.language, repo.pushedAt.takeIf { it.isNotBlank() }?.let { "pushed ${formatTime(it)}" })
            .joinToString(" · ")
    RepoListItem(
        repo = repo,
        title = repo.name,
        meta = meta,
        isCloned = isCloned,
        onClick = onClick,
        showPrivateIcon = repo.isPrivate,
    ) { closeMenu ->
        if (repo.canAdmin) {
            XedDropdownMenuItem(
                text = { Text("Edit details") },
                leadingIcon = { Icon(Vectors.Edit, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    closeMenu()
                    onAction(RepoAction.Edit)
                },
            )
            XedDropdownMenuItem(
                text = { Text(if (repo.archived) "Unarchive" else "Archive") },
                leadingIcon = { Icon(Vectors.Archive, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    closeMenu()
                    onAction(RepoAction.ToggleArchive)
                },
            )
        }
        if (isCloned) {
            XedDropdownMenuItem(
                text = { Text("Remove local copy") },
                leadingIcon = { Icon(Vectors.Delete, contentDescription = null, modifier = Modifier.size(20.dp)) },
                onClick = {
                    closeMenu()
                    onAction(RepoAction.RemoveLocal)
                },
            )
        }
        if (repo.canAdmin) {
            XedDropdownMenuItem(
                text = { Text("Delete repository", color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(
                        Vectors.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                },
                onClick = {
                    closeMenu()
                    onAction(RepoAction.Delete)
                },
            )
        }
    }
}

@Composable
private fun SwitchRow(label: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            hint?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CreateRepoDialog(onDismiss: () -> Unit, onCreate: (String, String, Boolean, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(true) }
    var readme by remember { mutableStateOf(true) }
    val trimmed = name.trim()
    val valid = isValidRepoName(trimmed)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New repository") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Repository name") },
                    singleLine = true,
                    isError = trimmed.isNotEmpty() && !valid,
                    supportingText = {
                        if (trimmed.isNotEmpty() && !valid) Text("Use letters, digits, '-', '_' and '.' only")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow("Private", "Only you and people you invite can see it", isPrivate) { isPrivate = it }
                SwitchRow("Add a README", "Creates the first commit so it can be cloned right away", readme) { readme = it }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onCreate(trimmed, description.trim(), isPrivate, readme) }) {
                Text(xs("create", "Create"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(xs("cancel", "Cancel")) } },
    )
}

@Composable
private fun EditRepoDialog(repo: GhRepo, onDismiss: () -> Unit, onSave: (String, String, Boolean) -> Unit) {
    var name by remember { mutableStateOf(repo.name) }
    var description by remember { mutableStateOf(repo.description.orEmpty()) }
    var isPrivate by remember { mutableStateOf(repo.isPrivate) }
    val trimmed = name.trim()
    val valid = isValidRepoName(trimmed)
    val changed = trimmed != repo.name || description.trim() != repo.description.orEmpty() || isPrivate != repo.isPrivate

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit repository") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Repository name") },
                    singleLine = true,
                    isError = trimmed.isNotEmpty() && !valid,
                    supportingText = {
                        if (trimmed.isNotEmpty() && !valid) {
                            Text("Use letters, digits, '-', '_' and '.' only")
                        } else if (trimmed != repo.name) {
                            Text("Renaming also renames the local clone, if any")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(
                    "Private",
                    if (repo.isPrivate && !isPrivate) "Anyone on the internet will be able to see this repository" else null,
                    isPrivate,
                ) {
                    isPrivate = it
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid && changed, onClick = { onSave(trimmed, description.trim(), isPrivate) }) {
                Text(xs("save", "Save"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(xs("cancel", "Cancel")) } },
    )
}

@Composable
private fun DeleteRepoDialog(repo: GhRepo, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    SingleInputDialog(
        title = "Delete repository?",
        inputLabel = "Type ${repo.name} to confirm",
        inputValue = typed,
        onInputValueChange = { typed = it },

        onConfirm = { if (typed == repo.name) onConfirm() },
        onDismiss = onDismiss,
        confirmText = xs("delete", "Delete"),
        confirmEnabled = typed == repo.name,
        message = {
            Text(
                "This permanently deletes ${repo.fullName} on GitHub, with all its code, issues and history. " +
                    "It can't be undone. Any local clone on this device is deleted too.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
    )
}

@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    destructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors =
                    if (destructive) ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    else ButtonDefaults.textButtonColors(),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(xs("cancel", "Cancel")) } },
    )
}

@Composable
internal fun TokenWarningBanner() {
    val warning by GithubManager.tokenWarning.collectAsStateWithLifecycle()
    warning?.let { message ->
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(message, color = MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { GithubManager.clearTokenWarning() }) {
                Icon(Vectors.Close, contentDescription = "Dismiss", tint = MaterialTheme.colorScheme.onTertiaryContainer)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RepoScreen(repo: GhRepo, onBack: () -> Unit) {
    val cloned by GithubManager.cloned.collectAsStateWithLifecycle()
    val isCloned = repo.fullName.lowercase() in cloned
    val busy by GithubManager.busy.collectAsStateWithLifecycle()

    var branches by remember { mutableStateOf(listOf(repo.defaultBranch)) }
    var branch by remember { mutableStateOf(ForgeSession.branch(repo) ?: repo.defaultBranch) }
    var path by remember { mutableStateOf("") }
    var filesReload by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<GhEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var listError by remember { mutableStateOf<String?>(null) }
    var emptyRepo by remember(repo) { mutableStateOf(false) }
    var branchMenu by remember { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<GhEntry?>(null) }
    var showPush by remember { mutableStateOf(false) }
    var section by remember(repo) { mutableIntStateOf(ForgeSession.section(repo)) }
    var sectionLoading by remember(repo) { mutableStateOf(false) }
    val me by GithubManager.user.collectAsStateWithLifecycle()
    var repoMenu by remember { mutableStateOf(false) }
    var confirmFork by remember { mutableStateOf(false) }
    val repoUri = LocalUriHandler.current
    val repoContext = LocalContext.current

    LaunchedEffect(repo) {
        try {
            val names = GithubManager.branches(repo)
            if (names.isNotEmpty()) {
                branches = names
                if (branch !in names) branch = repo.defaultBranch
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ForgeLog.w("Could not load the branches of ${repo.fullName}", e)
        }
    }

    val readmeEntry =
        remember(entries) {
            entries
                .filter { !it.isDir && it.name.matches(README_NAME) }
                .minByOrNull { if (it.name.endsWith(".md", true)) 0 else 1 }
        }
    var readmeBlocks by remember { mutableStateOf<List<ReadmeBlock>?>(null) }
    LaunchedEffect(repo, branch, readmeEntry?.path) {
        readmeBlocks = null
        val e = readmeEntry ?: return@LaunchedEffect
        readmeBlocks =
            try {
                GithubManager.readFile(repo, e.path, branch)?.take(400_000)?.let { withContext(Dispatchers.Default) { parseReadme(it, repo, branch, e.path) } }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Exception) {
                ForgeLog.w("Could not load the README of ${repo.fullName}", error)
                null
            }
    }

    LaunchedEffect(section) { ForgeSession.setSection(repo, section) }
    LaunchedEffect(branch) { ForgeSession.setBranch(repo, branch) }

    LaunchedEffect(repo, branch, path, filesReload) {
        loading = true
        listError = null
        try {
            entries = GithubManager.contents(repo, path, branch)
            emptyRepo = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            entries = emptyList()
            emptyRepo = e is GithubApiException && e.code == 404 && e.message.orEmpty().contains("repository is empty", ignoreCase = true)
            listError = if (emptyRepo) null else GithubTools.describe(e)
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        ForgeToolbar(
            extraLoading = (section == 0 && loading) || sectionLoading,
            left = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Vectors.ArrowBack, contentDescription = "Back") }
                    Text(
                        repo.fullName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()).padding(end = 12.dp),
                    )
                }
            },
            right = {
                Box {
                    IconButton(onClick = { repoMenu = true }) { Icon(Vectors.MoreVert, contentDescription = "Repository actions") }
                    DropdownMenu(expanded = repoMenu, onDismissRequest = { repoMenu = false }) {
                        if (me?.login?.equals(repo.owner, ignoreCase = true) != true) {
                            XedDropdownMenuItem(
                                text = { Text("Fork and clone") },
                                leadingIcon = { Icon(Vectors.Clone, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    repoMenu = false
                                    confirmFork = true
                                },
                            )
                        }
                        if (repo.fork && repo.canAdmin) {
                            XedDropdownMenuItem(
                                text = { Text("Sync fork with original") },
                                leadingIcon = { Icon(Vectors.Refresh, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                onClick = {
                                    repoMenu = false
                                    GithubManager.syncFork(repo, branch)
                                },
                            )
                        }
                        XedDropdownMenuItem(
                            text = { Text("Branch: $branch", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Vectors.Branch, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                repoMenu = false
                                branchMenu = true
                            },
                        )
                        XedDropdownMenuItem(
                            text = { Text("Share link") },
                            leadingIcon = { Icon(Vectors.Share, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                repoMenu = false
                                shareText(repoContext, repo.htmlUrl.ifBlank { "https://github.com/${repo.fullName}" })
                            },
                        )
                        XedDropdownMenuItem(
                            text = { Text("GitHub") },
                            leadingIcon = { Icon(Vectors.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                repoMenu = false
                                repoUri.openUri(repo.htmlUrl.ifBlank { "https://github.com/${repo.fullName}" })
                            },
                        )
                    }
                    DropdownMenu(expanded = branchMenu, onDismissRequest = { branchMenu = false }) {
                        branches.forEach { b ->
                            XedDropdownMenuItem(
                                text = { Text(b, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon =
                                    if (b == branch) {
                                        { Icon(Vectors.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                                    } else null,
                                onClick = {
                                    branch = b
                                    path = ""
                                    branchMenu = false
                                },
                            )
                        }
                    }
                }
            },
        )
        ErrorBanner()

        GitTabBar(
            labels = listOf("Files", "Releases", "Actions", "Pull requests", "Issues"),
            selected = section,
            onSelect = { section = it },
        )
        HorizontalDivider()
        if (section == 0) {
            listError?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }

            ForgePullRefresh(refreshing = loading, onRefresh = { filesReload++ }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (emptyRepo) {
                ForgeEmptyState(Vectors.Folder, "This repository is empty", "Push a first commit and its files appear here.")
            } else {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val measurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val nameStyle = MaterialTheme.typography.bodyMedium
                    val pathStyle = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace)
                    val nameArea = getDrawerWidth() - 61.dp
                    val rowsWidth =
                        remember(entries, path, nameArea) {
                            val longest = entries.maxByOrNull { it.name.length }?.name.orEmpty()
                            val textPx = measurer.measure(longest, nameStyle, softWrap = false, maxLines = 1).size.width
                            val pathPx =
                                if (path.isEmpty()) 0
                                else measurer.measure(path, pathStyle, softWrap = false, maxLines = 1).size.width
                            maxOf(
                                48.dp + maxOf(nameArea, with(density) { textPx.toDp() }),
                                with(density) { pathPx.toDp() } + 32.dp,
                            )
                        }
                    Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                        LazyColumn(Modifier.fillMaxHeight()) {
                            if (path.isNotEmpty()) {
                                item(key = "path") {
                                    Text(
                                        path,
                                        style = pathStyle,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.width(rowsWidth).padding(horizontal = 16.dp, vertical = 8.dp),
                                    )
                                }
                                item {
                                    EntryRow(name = "..", isDir = true, modifier = Modifier.width(rowsWidth)) {
                                        path = path.substringBeforeLast('/', "")
                                    }
                                }
                            }
                            items(entries, key = { it.path }) { entry ->
                                EntryRow(name = entry.name, isDir = entry.isDir, modifier = Modifier.width(rowsWidth)) {
                                    when {
                                        entry.isDir -> path = entry.path
                                        isCloned -> GithubManager.openLocal(repo, entry.path)
                                        else -> pendingFile = entry
                                    }
                                }
                            }
                            val md = readmeBlocks
                            if (readmeEntry != null && md != null) {
                                item(key = "readme") {
                                    Column(Modifier.width(rowsWidth).padding(top = 8.dp)) {
                                        HorizontalDivider()
                                        Text(
                                            readmeEntry.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                        )
                                        HorizontalDivider()
                                        SelectionContainer {
                                            ReadmeContent(md, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
        if (section == 1) Box(Modifier.weight(1f).fillMaxWidth()) { ReleasesTab(repo, branch) { sectionLoading = it } }
        if (section == 2) Box(Modifier.weight(1f).fillMaxWidth()) { ActionsTab(repo, branch) { sectionLoading = it } }
        if (section == 3) Box(Modifier.weight(1f).fillMaxWidth()) { PullsTab(repo, branch) { sectionLoading = it } }
        if (section == 4) Box(Modifier.weight(1f).fillMaxWidth()) { IssuesTab(repo) { sectionLoading = it } }

        HorizontalDivider()
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!isCloned) {
                Button(
                    onClick = { GithubManager.cloneAndOpen(repo, branch) },
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(imageVector = Vectors.Clone, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(xs("clone", "Clone"), maxLines = 1)
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = { GithubManager.openLocal(repo) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Vectors.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(xs("open", "Open"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { GithubManager.pull(repo) },
                        enabled = busy == null,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Icon(Vectors.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(xs("pull", "Pull"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Button(onClick = { showPush = true }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                    Icon(Vectors.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(xs("push", "Push"), maxLines = 1)
                }
            }
        }
    }

    pendingFile?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingFile = null },
            title = { Text("Clone to edit?") },
            text = {
                Text("To edit ${file.name}, ${repo.fullName} is cloned to this device and opened as a project.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingFile = null
                        GithubManager.cloneAndOpen(repo, branch, file.path)
                    }
                ) {
                    Text("Clone & edit")
                }
            },
            dismissButton = { TextButton(onClick = { pendingFile = null }) { Text(xs("cancel", "Cancel")) } },
        )
    }

    if (showPush) GitPanelDialog(repo, startTab = 0) { showPush = false }

    if (confirmFork) {
        ConfirmDialog(
            title = "Fork ${repo.fullName}?",
            message =
                "Creates your own copy of this repository on GitHub and clones it to this device. " +
                    "You can push changes to your fork and open pull requests from it.",
            confirmLabel = "Fork and clone",
            onDismiss = { confirmFork = false },
            onConfirm = {
                confirmFork = false
                GithubManager.forkAndClone(repo)
            },
        )
    }
}

@Composable
private fun EntryRow(name: String, isDir: Boolean, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Row(
        modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileNameIcon(fileName = name, isDirectory = isDir)
        Spacer(Modifier.width(8.dp))
        Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
    }
}

private val README_NAME = Regex("(?i)readme(\\.(md|markdown))?")
