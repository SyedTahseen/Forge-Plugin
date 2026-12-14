package com.forge.github

import android.net.Uri
import com.rk.activities.main.MainActivity
import com.rk.file.FileWrapper
import com.rk.utils.toast
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class SearchSort(val label: String, val api: String?) {
    BestMatch("Best match", null),
    Stars("Most stars", "stars"),
    Updated("Recently updated", "updated"),
}

internal data class Downloaded(val file: File, val bytes: Long)

internal const val PAGE_SIZE = 30

internal object GithubTools {
    private fun token(): String = GithubManager.accessToken() ?: throw FriendlyException("Sign in first.")

    private suspend fun <T> guard(what: String, block: suspend (String) -> T): T =
        try {
            block(token())
        } catch (e: GithubApiException) {
            throw GithubManager.explain(e, what)
        }

    fun describe(e: Exception): String {
        if (e is GithubApiException && e.code == 401) GithubManager.fail(e)
        return e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    suspend fun starred(): List<GhRepo> = guard("read your starred repositories") { GithubApi.listStarred(it) }

    suspend fun notifications(all: Boolean = false): List<GhNotification> =
        guard("read your notifications") { GithubApi.listNotifications(it, all) }

    suspend fun subjectState(url: String): String? = guard("read the status of a notification") { GithubApi.subjectState(it, url) }

    suspend fun markNotificationRead(id: String) = guard("mark this notification as read") { GithubApi.markNotificationRead(it, id) }

    suspend fun markAllNotificationsRead() = guard("mark notifications as read") { GithubApi.markAllNotificationsRead(it) }

    suspend fun review(repo: GhRepo, number: Int, event: String, body: String) =
        guard("review this pull request") { GithubApi.submitReview(it, repo.fullName, number, event, body) }

    suspend fun search(query: String, sort: SearchSort, page: Int): SearchPage =
        guard("search GitHub") { GithubApi.searchRepos(it, query, sort.api, page) }

    private val slug = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")

    suspend fun lookup(query: String): GhRepo? {
        val cleaned =
            query
                .trim()
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("www.")
                .removePrefix("github.com/")
                .removeSuffix("/")
                .removeSuffix(".git")
        val parts = cleaned.split('/')
        val candidate =
            if (query.contains("github.com", ignoreCase = true) && parts.size > 2) {
                parts[0] + "/" + parts[1].removeSuffix(".git")
            } else {
                cleaned
            }
        if (!slug.matches(candidate)) return null
        return try {
            guard("open $candidate") { GithubApi.getRepo(it, candidate) }.copy(canAdmin = false)
        } catch (e: FriendlyException) {
            null
        } catch (e: GithubApiException) {
            null
        }
    }

    suspend fun releases(repo: GhRepo, page: Int): List<GhRelease> =
        guard("read the releases of ${repo.fullName}") { GithubApi.listReleases(it, repo.fullName, page, PAGE_SIZE) }

    suspend fun workflows(repo: GhRepo): List<GhWorkflow> =
        guard("read the workflows of ${repo.fullName}") { GithubApi.listWorkflows(it, repo.fullName) }

    suspend fun runs(repo: GhRepo, workflow: GhWorkflow?, page: Int): List<GhRun> =
        guard("read the workflow runs of ${repo.fullName}") {
            GithubApi.listRuns(it, repo.fullName, workflow?.id, page, PAGE_SIZE)
        }

    suspend fun run(repo: GhRepo, runId: Long): GhRun =
        guard("read this workflow run") { GithubApi.getRun(it, repo.fullName, runId) }

    suspend fun jobs(repo: GhRepo, run: GhRun): List<GhJob> =
        guard("read the jobs of this run") { GithubApi.listJobs(it, repo.fullName, run.id) }

    suspend fun artifacts(repo: GhRepo, run: GhRun): List<GhArtifact> =
        guard("read the artifacts of this run") { GithubApi.listArtifacts(it, repo.fullName, run.id) }

    private val ansi = Regex("\u001B\\[[0-9;?]*[A-Za-z]")
    private val timestamp = Regex("^\\uFEFF?\\d{4}-\\d\\d-\\d\\dT[0-9:.]+Z ")

    suspend fun jobLog(repo: GhRepo, job: GhJob): String {
        val raw = guard("read the log of this job") { GithubApi.jobLog(it, repo.fullName, job.id) }
        return withContext(Dispatchers.Default) {
            raw.lineSequence().joinToString("\n") { timestamp.replaceFirst(ansi.replace(it, ""), "") }
        }
    }

    suspend fun rerun(repo: GhRepo, run: GhRun, failedOnly: Boolean) =
        guard("re-run this workflow") { GithubApi.rerun(it, repo.fullName, run.id, failedOnly) }

    suspend fun cancel(repo: GhRepo, run: GhRun) =
        guard("cancel this workflow run") { GithubApi.cancelRun(it, repo.fullName, run.id) }

    suspend fun dispatch(repo: GhRepo, workflow: GhWorkflow, ref: String) {
        try {
            guard("start this workflow") { GithubApi.dispatchWorkflow(it, repo.fullName, workflow.id, ref) }
        } catch (e: GithubApiException) {
            if (e.code == 422) {
                throw FriendlyException(
                    "${workflow.name} can't be started by hand. Its workflow file needs 'on: workflow_dispatch', and " +
                        "the branch '$ref' must exist. GitHub said: ${e.message}"
                )
            }
            throw e
        }
    }

    suspend fun pulls(repo: GhRepo, state: String, page: Int): List<GhPull> =
        guard("read the pull requests of ${repo.fullName}") { GithubApi.listPulls(it, repo.fullName, state, page, PAGE_SIZE) }

    suspend fun pullFiles(repo: GhRepo, pull: GhPull): List<GhPullFile> =
        guard("read the changed files of this pull request") { GithubApi.listPullFiles(it, repo.fullName, pull.number) }

    suspend fun createPull(repo: GhRepo, title: String, body: String, head: String, base: String, draft: Boolean): GhPull =
        guard("open a pull request") { GithubApi.createPull(it, repo.fullName, title, body, head, base, draft) }

    suspend fun mergePull(repo: GhRepo, pull: GhPull, method: String): String =
        guard("merge this pull request") { GithubApi.mergePull(it, repo.fullName, pull.number, method) }

    suspend fun setPullOpen(repo: GhRepo, pull: GhPull, open: Boolean): GhPull =
        guard("change this pull request") { GithubApi.setPullOpen(it, repo.fullName, pull.number, open) }

    suspend fun issues(repo: GhRepo, state: String, page: Int): IssuePage =
        guard("read the issues of ${repo.fullName}") { GithubApi.listIssues(it, repo.fullName, state, page, PAGE_SIZE) }

    suspend fun createIssue(repo: GhRepo, title: String, body: String): GhIssue =
        guard("create an issue") { GithubApi.createIssue(it, repo.fullName, title, body) }

    suspend fun setIssueOpen(repo: GhRepo, issue: GhIssue, open: Boolean): GhIssue =
        guard("change this issue") { GithubApi.setIssueOpen(it, repo.fullName, issue.number, open) }

    suspend fun comments(repo: GhRepo, number: Int): List<GhComment> =
        guard("read the comments") { GithubApi.listComments(it, repo.fullName, number) }

    suspend fun addComment(repo: GhRepo, number: Int, body: String) =
        guard("add a comment") { GithubApi.addComment(it, repo.fullName, number, body) }

    suspend fun createRelease(
        repo: GhRepo,
        tag: String,
        name: String,
        body: String,
        draft: Boolean,
        prerelease: Boolean,
        target: String?,
    ): String =
        guard("create a release") { GithubApi.createRelease(it, repo.fullName, tag, name, body, draft, prerelease, target) }

    private val _downloaded = MutableStateFlow<Downloaded?>(null)
    val downloaded: StateFlow<Downloaded?> = _downloaded.asStateFlow()

    fun clearDownloaded() {
        _downloaded.value = null
    }

    fun downloadsDir(repo: GhRepo): File = File(GithubManager.homeDir(), "Downloads/forge/${repo.name}")

    fun displayPath(file: File): String {
        val home = GithubManager.homeDir().absolutePath
        return if (file.absolutePath.startsWith(home)) "~" + file.absolutePath.removePrefix(home) else file.absolutePath
    }

    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_").trim().trimStart('.').ifBlank { "download" }

    private fun uniqueFile(file: File): File {
        if (!file.exists()) return file
        val base = file.name.substringBeforeLast('.', file.name)
        val ext = file.name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        val (stem, suffix) = if (base.endsWith(".tar")) base.removeSuffix(".tar") to ".tar$ext" else base to ext
        var n = 1
        while (true) {
            val candidate = File(file.parentFile, "$stem ($n)$suffix")
            if (!candidate.exists()) return candidate
            n++
        }
    }

    fun download(repo: GhRepo, url: String, fileName: String) {
        val t = GithubManager.accessToken() ?: return
        GithubManager.runBusy("Downloading ${safeName(fileName)}…") {
            val dest = withContext(Dispatchers.IO) { uniqueFile(File(downloadsDir(repo), safeName(fileName))) }
            try {
                GithubApi.download(t, url, dest) { done, total ->
                    GithubManager.progress(if (total > 0) "${done * 100 / total}%" else formatSize(done))
                    ForgeNotifier.progress(dest.name, done, total)
                }
            } catch (e: GithubApiException) {
                ForgeNotifier.failed(dest.name)
                throw GithubManager.explain(e, "download this file")
            } catch (e: Exception) {
                ForgeNotifier.failed(dest.name)
                throw e
            }
            ForgeNotifier.finished(dest.name, displayPath(dest.parentFile ?: dest))
            _downloaded.value = Downloaded(dest, dest.length())
        }
    }

    fun downloadAsset(repo: GhRepo, asset: GhAsset) = download(repo, asset.apiUrl, asset.name)

    fun downloadArtifact(repo: GhRepo, artifact: GhArtifact) = download(repo, artifact.downloadUrl, "${artifact.name}.zip")

    fun downloadSource(repo: GhRepo, ref: String, tarball: Boolean = false) {
        val kind = if (tarball) "tarball" else "zipball"
        val ext = if (tarball) "tar.gz" else "zip"
        val url = "https://api.github.com/repos/${repo.fullName}/$kind/${Uri.encode(ref)}"
        download(repo, url, "${repo.name}-${ref.replace('/', '-')}.$ext")
    }

    fun downloadReleaseSource(repo: GhRepo, release: GhRelease, tarball: Boolean) {
        val url = if (tarball) release.tarballUrl else release.zipballUrl
        if (url.isBlank()) return
        download(repo, url, "${repo.name}-${release.tag.replace('/', '-')}.${if (tarball) "tar.gz" else "zip"}")
    }

    private val binaryExtensions =
        setOf("zip", "gz", "tgz", "xz", "bz2", "7z", "rar", "tar", "apk", "aab", "xed", "jar", "aar", "so", "exe", "dll",
            "dmg", "deb", "rpm", "iso", "png", "jpg", "jpeg", "gif", "webp", "pdf", "mp3", "mp4", "mkv", "bin", "whl")

    fun isProbablyText(file: File): Boolean = file.extension.lowercase() !in binaryExtensions

    suspend fun openInEditor(file: File) {
        val activity = MainActivity.instance ?: return
        activity.viewModel.editorManager.openFile(fileObject = FileWrapper(file))
    }

    fun showInFileTree(dir: File) {
        val activity = MainActivity.instance ?: return
        activity.drawerViewModel.addFileTreeTab(FileWrapper(dir), save = false)
        toast("Opened ${displayPath(dir)} in the file tree")
    }
}

internal fun formatSize(bytes: Long): String =
    when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
        else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    }

internal fun formatCount(n: Int): String =
    when {
        n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
        n >= 1_000 -> "%.1fk".format(n / 1_000.0)
        else -> "$n"
    }

internal fun formatTime(iso: String): String =
    runCatching {
            val then = java.time.OffsetDateTime.parse(iso).toInstant()
            val age = java.time.Duration.between(then, java.time.Instant.now())
            when {
                age.isNegative || age.toMinutes() < 1 -> "just now"
                age.toMinutes() < 60 -> "${age.toMinutes()}m ago"
                age.toHours() < 24 -> "${age.toHours()}h ago"
                age.toDays() < 7 -> "${age.toDays()}d ago"
                else -> {
                    val local = then.atZone(java.time.ZoneId.systemDefault())
                    val pattern = if (local.year == java.time.Year.now().value) "MMM d" else "MMM d, yyyy"
                    local.format(java.time.format.DateTimeFormatter.ofPattern(pattern))
                }
            }
        }
        .getOrElse { iso.take(10) }
