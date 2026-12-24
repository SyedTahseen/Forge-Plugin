package com.forge.github

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.SystemClock
import com.rk.activities.main.MainActivity
import com.rk.activities.main.ui.fileTreeViewModel
import com.rk.file.FileWrapper
import com.rk.file.sandboxHomeDir
import com.rk.filetree.FileTreeTab
import com.rk.utils.toast
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.lib.BatchingProgressMonitor
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider

internal class FriendlyException(message: String) : Exception(message)

object GithubManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private var token: String? = null
    private var book = AccountBook(null, emptyList())
    private var deviceJob: Job? = null

    private val _signedIn = MutableStateFlow(false)
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()

    private val _newRepo = MutableStateFlow<String?>(null)
    val newRepo: StateFlow<String?> = _newRepo.asStateFlow()

    fun clearNewRepo() {
        _newRepo.value = null
    }

    private val _adding = MutableStateFlow(false)
    val addingAccount: StateFlow<Boolean> = _adding.asStateFlow()

    private val _user = MutableStateFlow<GhUser?>(null)
    val user: StateFlow<GhUser?> = _user.asStateFlow()

    private val _closeDrawer = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val closeDrawer: SharedFlow<Unit> = _closeDrawer.asSharedFlow()

    private val _avatar = MutableStateFlow<Bitmap?>(null)
    val avatar: StateFlow<Bitmap?> = _avatar.asStateFlow()

    private val _repos = MutableStateFlow<List<GhRepo>>(emptyList())
    val repos: StateFlow<List<GhRepo>> = _repos.asStateFlow()

    private val _reposFailed = MutableStateFlow(false)
    val reposFailed: StateFlow<Boolean> = _reposFailed.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _deviceCode = MutableStateFlow<DeviceCode?>(null)
    val deviceCode: StateFlow<DeviceCode?> = _deviceCode.asStateFlow()

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val _tokenWarning = MutableStateFlow<String?>(null)
    val tokenWarning: StateFlow<String?> = _tokenWarning.asStateFlow()

    fun clearTokenWarning() {
        _tokenWarning.value = null
    }

    private suspend fun checkScopes(t: String) {
        val scopes =
            try {
                GithubApi.tokenScopes(t)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        if (token != t) return
        _tokenWarning.value =
            when {
                scopes == null -> null
                "repo" !in scopes ->
                    "This token is missing the 'repo' permission, so private repositories, cloning and pushing may fail. " +
                        "Create a new token with 'repo' and 'workflow'."
                "workflow" !in scopes ->
                    "This token has no 'workflow' permission. Starting workflows and pushing changes to .github/workflows won't work."
                else -> null
            }
    }

    private val _cloned = MutableStateFlow<Set<String>>(emptySet())
    val cloned: StateFlow<Set<String>> = _cloned.asStateFlow()

    private val restoreListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == TokenStore.PREFERENCE_KEY) reloadAccounts()
        }

    private fun xedPreferences() = app.getSharedPreferences("Settings", Context.MODE_PRIVATE)

    private fun reloadAccounts() {
        val saved = TokenStore.loadBook(app)
        if (saved == book) return
        book = saved
        _accounts.value = saved.accounts
        val active = saved.activeAccount
        if (active != null) activate(active.login) else clearSession()
    }

    fun init(context: Context) {
        app = context.applicationContext
        book = TokenStore.loadBook(app)
        xedPreferences().registerOnSharedPreferenceChangeListener(restoreListener)
        _accounts.value = book.accounts
        scope.launch {
            withContext(Dispatchers.IO) {
                migrateLegacyClones()
                refreshCloned()
            }
            GitStatus.refreshAll()
        }
        val active = book.activeAccount
        if (active != null) {
            activate(active.login)
            scope.launch {
                try {
                    val u = GithubApi.getUser(active.token)
                    updateAccountProfile(u)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fail(e)
                }
            }
        } else {
            val legacy = TokenStore.loadLegacyToken(app)
            if (legacy != null) {
                scope.launch {
                    try {
                        completeSignIn(legacy)
                        TokenStore.clearLegacy(app)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fail(e)
                    }
                }
            }
        }
    }

    fun dispose() {
        deviceJob?.cancel()
        xedPreferences().unregisterOnSharedPreferenceChangeListener(restoreListener)
        scope.coroutineContext.cancelChildren()
    }

    internal fun credentials() =
        UsernamePasswordCredentialsProvider(_user.value?.login ?: "x-access-token", token ?: "")

    internal fun accountFor(dir: File): Account? {
        val accounts = book.accounts
        if (accounts.size <= 1) return null
        val config = runCatching { Git.open(dir).use { it.repository.config } }.getOrNull() ?: return null
        config.getString("forge", null, "account")?.let { saved ->
            accounts.firstOrNull { it.login.equals(saved, ignoreCase = true) }?.let { return it }
        }
        val url = config.getString("remote", "origin", "url").orEmpty()
        val owner = Regex("github\\.com[/:]([^/]+)/").find(url)?.groupValues?.get(1)
        return accounts.firstOrNull { it.login.equals(owner, ignoreCase = true) }
    }

    internal fun credentialsFor(dir: File): UsernamePasswordCredentialsProvider {
        val a = accountFor(dir) ?: return credentials()
        return UsernamePasswordCredentialsProvider(a.login, a.token)
    }

    internal fun identityFor(dir: File): Pair<String, String> {
        val a = accountFor(dir) ?: book.activeAccount ?: return "Forge" to "plugin@localhost"
        return identityOf(a)
    }

    private fun identityOf(a: Account): Pair<String, String> =
        (a.name?.takeIf { it.isNotBlank() } ?: a.login) to "${a.id}+${a.login}@users.noreply.github.com"

    private fun loadAvatar(u: GhUser) {
        if (u.avatarUrl.isBlank()) return
        scope.launch {
            try {
                val bmp = GithubApi.downloadAvatar(u.avatarUrl)
                if (_user.value?.login == u.login) _avatar.value = bmp
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _avatar.value = null
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    private fun persistBook() {
        _accounts.value = book.accounts
        TokenStore.saveBook(app, book)
    }

    private fun activate(login: String) {
        val a = book.accounts.firstOrNull { it.login == login } ?: return
        book = book.copy(active = a.login)
        persistBook()
        token = a.token
        val u = GhUser(a.login, a.id, a.name, a.avatarUrl)
        _user.value = u
        _avatar.value = null
        _repos.value = emptyList()
        _error.value = null
        _signedIn.value = true
        _tokenWarning.value = null
        loadAvatar(u)
        refreshRepos()
        val checked = a.token
        scope.launch { checkScopes(checked) }
    }

    private fun updateAccountProfile(u: GhUser) {
        val old = book.accounts.firstOrNull { it.login == u.login } ?: return
        val updated = old.copy(id = u.id, name = u.name, avatarUrl = u.avatarUrl)
        if (updated == old) return
        book = book.copy(accounts = book.accounts.map { if (it.login == u.login) updated else it })
        persistBook()
        if (_user.value?.login == u.login) {
            _user.value = u
            loadAvatar(u)
        }
    }

    private suspend fun completeSignIn(newToken: String) {
        val u = GithubApi.getUser(newToken)
        val entry = Account(u.login, newToken, u.id, u.name, u.avatarUrl)
        val existing = book.accounts.indexOfFirst { it.login.equals(u.login, ignoreCase = true) }
        val list =
            if (existing >= 0) book.accounts.toMutableList().also { it[existing] = entry }
            else book.accounts + entry
        book = AccountBook(u.login, list)
        withContext(Dispatchers.IO) { TokenStore.saveBook(app, book) }
        _accounts.value = book.accounts
        _adding.value = false
        activate(u.login)
    }

    fun startAddAccount() {
        _error.value = null
        _adding.value = true
    }

    fun cancelAddAccount() {
        cancelDeviceFlow()
        _error.value = null
        _adding.value = false
    }

    fun switchAccount(login: String) {
        if (login == book.active) return
        activate(login)
    }

    fun removeAccount(login: String) {
        val wasActive = login == book.active
        val rest = book.accounts.filterNot { it.login == login }
        book = AccountBook(if (wasActive) rest.firstOrNull()?.login else book.active, rest)
        persistBook()
        if (!wasActive) return
        val next = book.activeAccount
        if (next != null) {
            activate(next.login)
        } else {
            clearSession()
        }
    }

    private fun clearSession() {
        deviceJob?.cancel()
        token = null
        _user.value = null
        _avatar.value = null
        _repos.value = emptyList()
        _tokenWarning.value = null
        _signedIn.value = false
    }

    fun signInWithToken(pat: String) {
        if (pat.isBlank()) return
        scope.launch {
            _error.value = null
            _loading.value = true
            try {
                completeSignIn(pat.trim())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value =
                    if (e is GithubApiException && e.code == 401) "That token was rejected by GitHub."
                    else e.message
            } finally {
                _loading.value = false
            }
        }
    }

    fun startDeviceFlow() {
        if (GithubConfig.CLIENT_ID.isBlank()) return
        deviceJob?.cancel()
        deviceJob =
            scope.launch {
                _error.value = null
                try {
                    val code = GithubApi.requestDeviceCode(GithubConfig.CLIENT_ID)
                    _deviceCode.value = code
                    completeSignIn(GithubApi.pollForToken(GithubConfig.CLIENT_ID, code))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _error.value = e.message
                } finally {
                    _deviceCode.value = null
                }
            }
    }

    fun cancelDeviceFlow() {
        deviceJob?.cancel()
        _deviceCode.value = null
    }

    fun signOut() {
        book.active?.let { removeAccount(it) }
    }

    fun refreshRepos() {
        val t = token ?: return
        val who = _user.value?.login
        scope.launch {
            _loading.value = true
            _reposFailed.value = false
            try {
                val list = GithubApi.listRepos(t)
                if (_user.value?.login == who) _repos.value = list
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_user.value?.login == who) {
                    _reposFailed.value = true
                    fail(e)
                }
            } finally {
                _loading.value = false
            }
        }
    }

    internal fun accessToken(): String? = token

    internal fun context(): Context = app

    internal fun requestCloseDrawer() {
        _closeDrawer.tryEmit(Unit)
    }

    internal fun homeDir(): File = sandboxHomeDir(app)

    internal fun progress(text: String) {
        _busy.update { if (it != null) "$busyLabel · $text" else null }
    }

    internal fun explain(e: GithubApiException, what: String): Exception {
        val m = e.message.orEmpty()
        return when {
            (e.code == 403 || e.code == 429) && m.contains("rate limit", ignoreCase = true) ->
                FriendlyException("GitHub's rate limit was reached. Wait a minute and try again. GitHub said: $m")
            e.code == 404 ->
                FriendlyException(
                    "GitHub couldn't find that while trying to $what. It may be gone, expired, or hidden from this token."
                )
            e.code == 403 ->
                FriendlyException(
                    "GitHub won't let this token $what. Classic tokens need 'repo' and 'workflow'; fine-grained tokens need " +
                        "the matching repository permissions (Contents, Actions, Pull requests, Issues). GitHub said: $m"
                )
            else -> e
        }
    }

    private fun denied(e: GithubApiException, what: String): Exception =
        if (e.message.orEmpty().contains("blocked", ignoreCase = true)) {
            FriendlyException(
                "GitHub has blocked access to this repository, so it can't $what from here, whatever the token allows. " +
                    "Check the repository on github.com, or contact GitHub Support. GitHub said: ${e.message}"
            )
        } else if (e.code == 403 || e.code == 404) {
            FriendlyException(
                "GitHub won't let this token $what. Classic tokens need the 'repo' scope (and 'delete_repo' to delete); " +
                    "fine-grained tokens need 'Administration: Read and write'. GitHub said: ${e.message}"
            )
        } else {
            e
        }

    private fun replaceRepo(old: GhRepo, updated: GhRepo) {
        _repos.value = _repos.value.map { if (it.fullName == old.fullName) updated else it }
    }

    fun createRepo(name: String, description: String, isPrivate: Boolean, addReadme: Boolean) {
        val t = token ?: return
        runBusy("Creating $name…") {
            val repo =
                try {
                    GithubApi.createRepo(t, name, description, isPrivate, addReadme)
                } catch (e: GithubApiException) {
                    throw denied(e, "create repositories")
                }
            _repos.value = listOf(repo) + _repos.value.filterNot { it.fullName == repo.fullName }
            _newRepo.value = repo.fullName
            toast("Created ${repo.fullName}")
        }
    }

    fun updateRepo(repo: GhRepo, newName: String, description: String, isPrivate: Boolean) {
        val t = token ?: return
        runBusy("Saving ${repo.fullName}…") {
            val updated =
                try {
                    GithubApi.updateRepo(
                        t,
                        repo.fullName,
                        name = newName.takeIf { it != repo.name },
                        description = description,
                        isPrivate = isPrivate,
                    )
                } catch (e: GithubApiException) {
                    throw denied(e, "change this repository")
                }
            var moved = false
            if (updated.name != repo.name) {
                moved = withContext(Dispatchers.IO) { moveLocalClone(repo, updated) }
                refreshClonedAsync()
            }
            replaceRepo(repo, updated)
            toast(
                if (moved) "Saved. Re-open the project from the Forge tab (its folder was renamed)."
                else "Saved"
            )
        }
    }

    fun setArchived(repo: GhRepo, archived: Boolean) {
        val t = token ?: return
        runBusy(if (archived) "Archiving ${repo.fullName}…" else "Unarchiving ${repo.fullName}…") {
            val updated =
                try {
                    GithubApi.updateRepo(t, repo.fullName, archived = archived)
                } catch (e: GithubApiException) {
                    throw denied(e, "archive or unarchive this repository")
                }
            replaceRepo(repo, updated)
            toast(if (archived) "Archived (read-only on GitHub)" else "Unarchived")
        }
    }

    fun deleteRepo(repo: GhRepo) {
        val t = token ?: return
        runBusy("Deleting ${repo.fullName}…") {
            try {
                GithubApi.deleteRepo(t, repo.fullName)
            } catch (e: GithubApiException) {
                throw denied(e, "delete this repository")
            }
            withContext(Dispatchers.IO) { localDir(repo).deleteRecursively() }
            refreshClonedAsync()
            GitStatus.refreshAll()
            _repos.value = _repos.value.filterNot { it.fullName == repo.fullName }
            toast("Deleted ${repo.fullName}")
        }
    }

    fun removeLocal(repo: GhRepo) {
        runBusy("Removing local copy…") {
            withContext(Dispatchers.IO) { localDir(repo).deleteRecursively() }
            refreshClonedAsync()
            GitStatus.refreshAll()
            toast("Local copy removed")
        }
    }

    private fun moveLocalClone(old: GhRepo, new: GhRepo): Boolean {
        val from = localDir(old)
        val to = localDir(new)
        if (!File(from, ".git").exists() || to.exists() || !from.renameTo(to)) return false
        runCatching {
            Git.open(to).use { git ->
                val config = git.repository.config
                config.setString("remote", "origin", "url", new.cloneUrl)
                config.save()
            }
        }
        return true
    }

    suspend fun branches(repo: GhRepo): List<String> =
        token?.let { GithubApi.listBranches(it, repo.fullName) } ?: emptyList()

    suspend fun contents(repo: GhRepo, path: String, branch: String): List<GhEntry> =
        token?.let { GithubApi.listContents(it, repo.fullName, path, branch) } ?: emptyList()

    suspend fun readFile(repo: GhRepo, path: String, branch: String): String? =
        token?.let { GithubApi.readFile(it, repo.fullName, path, branch) }

    private fun baseDir(): File = File(sandboxHomeDir(app), "forge").also { it.mkdirs() }

    @Volatile private var cloneIndex: Map<String, File> = emptyMap()

    fun localDir(repo: GhRepo): File =
        cloneIndex[repo.fullName.lowercase()] ?: defaultDir(repo)

    private fun defaultDir(repo: GhRepo): File {
        val flat = File(baseDir(), repo.name)
        return if (!flat.exists()) flat else File(baseDir(), "${repo.owner}-${repo.name}")
    }

    private fun fullNameOf(url: String?): String? {
        val parts = url?.trim()?.removeSuffix("/")?.removeSuffix(".git")?.split('/', ':') ?: return null
        if (parts.size < 2) return null
        val name = parts[parts.size - 1]
        val owner = parts[parts.size - 2]
        return if (owner.isBlank() || name.isBlank()) null else "$owner/$name"
    }

    private fun originOf(dir: File): String? =
        runCatching { Git.open(dir).use { it.repository.config.getString("remote", "origin", "url") } }.getOrNull()

    private fun migrateLegacyClones() {
        val legacy = File(app.filesDir, "github")
        legacy.listFiles()?.forEach { owner ->
            owner.listFiles()?.forEach { dir ->
                if (!File(dir, ".git").exists()) return@forEach
                val full = fullNameOf(originOf(dir)) ?: "${owner.name}/${dir.name}"
                val ownerName = full.substringBefore('/')
                val repoName = full.substringAfter('/')
                var target = File(baseDir(), repoName)
                if (target.exists()) target = File(baseDir(), "$ownerName-$repoName")
                if (!target.exists()) dir.renameTo(target)
            }
            owner.delete()
        }
        legacy.delete()
    }

    private suspend fun refreshClonedAsync() = withContext(Dispatchers.IO) { refreshCloned() }

    fun refreshCloned() {
        val index = mutableMapOf<String, File>()
        baseDir().listFiles()?.forEach { dir ->
            if (dir.isDirectory && File(dir, ".git").exists()) {
                fullNameOf(originOf(dir))?.let { index[it.lowercase()] = dir }
            }
        }
        cloneIndex = index
        _cloned.value = index.keys
    }

    internal fun report(result: OpResult) {
        if (result.ok) toast(result.message) else _error.value = result.message
    }

    internal suspend fun refreshTree() {
        try {
            fileTreeViewModel.get()?.refreshEverything()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ForgeLog.w("Could not refresh the file tree", e)
        }
    }

    internal fun repoForDir(absolutePath: String): GhRepo? {
        val key = cloneIndex.entries.firstOrNull { it.value.absolutePath == absolutePath }?.key ?: return null
        val owner = key.substringBefore('/')
        val name = key.substringAfter('/')
        return GhRepo(
            name = name,
            fullName = key,
            owner = owner,
            description = null,
            isPrivate = false,
            defaultBranch = "main",
            cloneUrl = "https://github.com/$key.git",
            updatedAt = "",
            language = null,
            htmlUrl = "https://github.com/$key",
            canAdmin = false,
        )
    }

    internal fun cloneDirs(): Collection<File> = cloneIndex.values

    private fun isCloned(repo: GhRepo) = repo.fullName.lowercase() in cloneIndex

    internal fun monitor() =
        object : BatchingProgressMonitor() {
            override fun onUpdate(taskName: String, workCurr: Int) {
                _busy.update { if (it != null) "$busyLabel · $taskName: $workCurr" else null }
            }

            override fun onUpdate(taskName: String, workCurr: Int, workTotal: Int, percentDone: Int) {
                _busy.update { if (it != null) "$busyLabel · $taskName: $percentDone%" else null }
            }

            override fun onEndTask(taskName: String, workCurr: Int) {}

            override fun onEndTask(taskName: String, workCurr: Int, workTotal: Int, percentDone: Int) {}
        }

    private val HTTP_FORBIDDEN = Regex("\\b403\\b")

    internal fun fail(e: Exception) {
        val msg = e.message.orEmpty()
        _error.value =
            when {
                e is FriendlyException -> e.message
                e is GithubApiException && e.code == 401 -> {
                    signOut()
                    "Session expired. Please sign in again."
                }
                msg.contains("not authorized", true) ||
                    msg.contains("authentication", true) ||
                    msg.contains("authorization", true) ||
                    HTTP_FORBIDDEN.containsMatchIn(msg) ->
                    "GitHub rejected the credentials. Make sure your token has the 'repo' scope and write access."
                else -> msg.ifBlank { e.javaClass.simpleName }
            }
    }

    private var busyLabel = ""

    private const val MIN_BUSY_MS = 800L

    internal fun runBusy(message: String, block: suspend () -> Unit) {
        if (_busy.value != null) {
            toast("Please wait, another operation is still running")
            return
        }
        busyLabel = message.removeSuffix("…")
        _busy.value = message
        scope.launch {
            _error.value = null
            val started = SystemClock.elapsedRealtime()
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                withContext(NonCancellable) {
                    val left = MIN_BUSY_MS - (SystemClock.elapsedRealtime() - started)
                    if (left > 0) delay(left)
                    _busy.value = null
                }
            }
        }
    }

    private suspend fun openProject(dir: File, relativeFile: String?) {
        val activity = MainActivity.instance ?: return
        val fileWrapper = FileWrapper(dir)

        val existingTab =
            activity.drawerViewModel.drawerTabs.value
                .filterIsInstance<GitRepoTab>()
                .firstOrNull { it.root == fileWrapper }

        val plainTab =
            activity.drawerViewModel.drawerTabs.value
                .filterIsInstance<FileTreeTab>()
                .firstOrNull { it.root == fileWrapper }

        if (existingTab != null) {
            activity.drawerViewModel.selectDrawerTab(existingTab)
        } else if (plainTab != null) {
            activity.drawerViewModel.selectDrawerTab(plainTab)
        } else {
            val snapshot = withContext(Dispatchers.IO) { fileWrapper.snapshot() }
            activity.drawerViewModel.addDrawerTab(GitRepoTab(FileTreeTab(fileWrapper, snapshot)), save = true)
        }

        if (relativeFile != null) {
            activity.viewModel.editorManager.openFile(
                fileObject = FileWrapper(File(dir, relativeFile)),
                projectRoot = fileWrapper,
            )
        }
        if (relativeFile != null) _closeDrawer.tryEmit(Unit)
    }

    private suspend fun fetchParent(repo: GhRepo): String? {
        val t = token ?: return null
        return try {
            GithubApi.getRepo(t, repo.fullName).parent
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun cloneInternal(repo: GhRepo, branch: String, relativeFile: String?) {
        val dir = localDir(repo)
        if (!isCloned(repo)) {
            val leftovers = dir.list()?.filter { it != ".git" }.orEmpty()
            if (leftovers.isNotEmpty()) {
                throw FriendlyException(
                    "A folder named ${dir.name} already exists in Forge's folder and isn't a clone of ${repo.fullName}. Move or rename it, then clone again."
                )
            }
            val parentName = repo.parent ?: if (repo.fork) fetchParent(repo) else null
            val hasBranches =
                try {
                    branches(repo).isNotEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    true
                }
            try {
                withContext(Dispatchers.IO) {
                    dir.deleteRecursively()
                    dir.parentFile?.mkdirs()
                    Git.cloneRepository()
                        .setURI(repo.cloneUrl)
                        .apply { if (hasBranches) setBranch("refs/heads/$branch") }
                        .setDirectory(dir)
                        .setCredentialsProvider(credentials())
                        .setProgressMonitor(monitor())
                        .call()
                        .close()
                    _user.value?.login?.let { login ->
                        runCatching {
                            Git.open(dir).use { g ->
                                g.repository.config.apply {
                                    setString("forge", null, "account", login)
                                    parentName?.let { p ->
                                        setString("remote", "upstream", "url", "https://github.com/$p.git")
                                        setString("remote", "upstream", "fetch", "+refs/heads/*:refs/remotes/upstream/*")
                                    }
                                    save()
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { dir.deleteRecursively() }
                throw e
            }
            refreshClonedAsync()
        }
        withContext(Dispatchers.IO) {
            GitIntegration.useMainAsInitialBranch(dir, repo.defaultBranch.ifBlank { "main" })
        }
        GitStatus.refresh(dir)
        openProject(dir, relativeFile)
    }

    fun cloneAndOpen(repo: GhRepo, branch: String, relativeFile: String? = null) {
        runBusy("Cloning ${repo.fullName}…") { cloneInternal(repo, branch, relativeFile) }
    }

    fun forkAndClone(repo: GhRepo) {
        val t = token ?: return
        runBusy("Forking ${repo.fullName}…") {
            val forked =
                try {
                    GithubApi.forkRepo(t, repo.fullName)
                } catch (e: GithubApiException) {
                    throw explain(e, "fork this repository")
                }
            progress("waiting for GitHub")
            for (attempt in 0 until 20) {
                val ready =
                    try {
                        GithubApi.listBranches(t, forked.fullName).isNotEmpty()
                    } catch (e: GithubApiException) {
                        false
                    }
                if (ready) break
                delay(2000)
            }
            _repos.value = listOf(forked) + _repos.value.filterNot { it.fullName == forked.fullName }
            _newRepo.value = forked.fullName
            cloneInternal(forked, forked.defaultBranch.ifBlank { "main" }, null)
            toast("Forked and cloned ${forked.fullName}")
        }
    }

    fun syncFork(repo: GhRepo, branch: String) {
        val t = token ?: return
        runBusy("Syncing ${repo.fullName}…") {
            val message =
                try {
                    GithubApi.syncFork(t, repo.fullName, branch)
                } catch (e: GithubApiException) {
                    if (e.code == 409) {
                        throw FriendlyException(
                            "$branch has changes of its own that conflict with the original repository, so GitHub can't sync it automatically. GitHub said: ${e.message}"
                        )
                    }
                    throw explain(e, "sync this fork")
                }
            toast(if (isCloned(repo)) "$message. Pull to get it on this device." else message)
        }
    }

    fun openLocal(repo: GhRepo, relativeFile: String? = null) {
        scope.launch {
            try {
                openProject(localDir(repo), relativeFile)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun pull(repo: GhRepo) {
        runBusy("Pulling ${repo.fullName}…") {
            val dir = localDir(repo)
            val problem =
                withContext(Dispatchers.IO) {
                    GitOps.ensureUpstream(dir)
                    Git.open(dir).use { git ->
                        val r =
                            GitOps.withIdentity(dir, git.repository) {
                                git.pull().setCredentialsProvider(credentialsFor(dir)).setProgressMonitor(monitor()).call()
                            }
                        val merge = r.mergeResult
                        when {
                            r.isSuccessful -> null
                            merge?.mergeStatus == MergeResult.MergeStatus.FAILED ->
                                "Local changes in ${merge?.failingPaths?.keys.orEmpty().take(4).joinToString(", ")} would be overwritten. Commit or discard them first."
                            else -> "Pull finished with conflicts. Resolve them manually in the editor."
                        }
                    }
                }
            GitStatus.refresh(dir)
            refreshTree()
            if (problem == null) toast("Up to date with GitHub") else _error.value = problem
        }
    }
}
