package com.forge.github

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class GhUser(val login: String, val id: Long, val name: String?, val avatarUrl: String = "")

data class GhRepo(
    val name: String,
    val fullName: String,
    val owner: String,
    val description: String?,
    val isPrivate: Boolean,
    val defaultBranch: String,
    val cloneUrl: String,
    val updatedAt: String,
    val language: String?,
    val htmlUrl: String = "",
    val archived: Boolean = false,
    val canAdmin: Boolean = true,
    val stars: Int = 0,
    val pushedAt: String = "",
    val fork: Boolean = false,
    val parent: String? = null,
)

data class GhPull(
    val number: Int,
    val title: String,
    val state: String,
    val draft: Boolean,
    val merged: Boolean,
    val author: String,
    val head: String,
    val base: String,
    val createdAt: String,
    val htmlUrl: String,
    val body: String,
    val comments: Int,
)

data class GhPullFile(val filename: String, val status: String, val additions: Int, val deletions: Int, val patch: String)

data class GhIssue(
    val number: Int,
    val title: String,
    val state: String,
    val author: String,
    val body: String,
    val comments: Int,
    val labels: List<String>,
    val createdAt: String,
    val htmlUrl: String,
)

data class IssuePage(val issues: List<GhIssue>, val rawCount: Int)

data class GhComment(val author: String, val body: String, val createdAt: String)

data class GhEntry(val name: String, val path: String, val isDir: Boolean)

data class GhAsset(val id: Long, val name: String, val size: Long, val downloadCount: Int, val apiUrl: String)

data class GhRelease(
    val id: Long,
    val tag: String,
    val name: String,
    val body: String,
    val prerelease: Boolean,
    val draft: Boolean,
    val publishedAt: String,
    val author: String,
    val htmlUrl: String,
    val zipballUrl: String,
    val tarballUrl: String,
    val assets: List<GhAsset>,
)

data class GhWorkflow(val id: Long, val name: String, val path: String, val state: String)

data class GhRun(
    val id: Long,
    val workflowName: String,
    val title: String,
    val number: Int,
    val status: String,
    val conclusion: String?,
    val branch: String,
    val event: String,
    val actor: String,
    val createdAt: String,
    val htmlUrl: String,
    val attempt: Int,
)

data class GhStep(val name: String, val status: String, val conclusion: String?)

data class GhJob(val id: Long, val name: String, val status: String, val conclusion: String?, val steps: List<GhStep>, val htmlUrl: String = "")

data class GhArtifact(val id: Long, val name: String, val size: Long, val expired: Boolean, val downloadUrl: String)

data class SearchPage(val repos: List<GhRepo>, val total: Int)

data class DeviceCode(val deviceCode: String, val userCode: String, val verificationUri: String, val interval: Int)

data class GhNotification(
    val id: String,
    val repo: String,
    val title: String,
    val type: String,
    val reason: String,
    val updatedAt: String,
    val unread: Boolean,
    val subjectUrl: String = "",
)

class GithubApiException(val code: Int, message: String) : Exception(message)

object GithubApi {
    private val http =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    private const val API = "https://api.github.com"

    private fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key)

    private fun execute(request: Request): String =
        http.newCall(request).execute().use { resp ->
            val body = resp.body.string()
            if (!resp.isSuccessful) {
                val msg = runCatching { parseError(body) }.getOrNull().orEmpty()
                throw GithubApiException(resp.code, msg.ifBlank { "GitHub error ${resp.code}" })
            }
            body
        }

    private fun get(token: String, url: String): String =
        execute(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()
        )

    private fun parseError(body: String): String {
        val j = JSONObject(body)
        val base = j.optString("message")
        val arr = j.optJSONArray("errors") ?: return base
        val detail =
            (0 until arr.length())
                .mapNotNull { i ->
                    arr.optJSONObject(i)?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: arr.optString(i).takeIf { it.isNotBlank() && !it.startsWith("{") }
                }
                .joinToString("; ")
        return if (detail.isBlank()) base else "$base: $detail"
    }

    private fun send(token: String, method: String, url: String, json: JSONObject? = null): String {
        val builder =
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
        val body = (json?.toString() ?: "{}").toRequestBody("application/json".toMediaType())
        when (method) {
            "POST" -> builder.post(body)
            "PATCH" -> builder.patch(body)
            "PUT" -> builder.put(body)
            "DELETE" -> builder.delete()
            else -> error("Unsupported method $method")
        }
        return execute(builder.build())
    }

    private fun parseRepo(r: JSONObject) =
        GhRepo(
            name = r.getString("name"),
            fullName = r.getString("full_name"),
            owner = r.getJSONObject("owner").getString("login"),
            description = r.str("description"),
            isPrivate = r.optBoolean("private"),
            defaultBranch = r.optString("default_branch", "main"),
            cloneUrl = r.getString("clone_url"),
            updatedAt = r.optString("updated_at"),
            pushedAt = if (r.isNull("pushed_at")) "" else r.optString("pushed_at"),
            language = r.str("language"),
            htmlUrl = r.optString("html_url"),
            archived = r.optBoolean("archived"),
            canAdmin = r.optJSONObject("permissions")?.optBoolean("admin", true) ?: true,
            stars = r.optInt("stargazers_count"),
            fork = r.optBoolean("fork"),
            parent = r.optJSONObject("parent")?.optString("full_name")?.takeIf { it.isNotBlank() },
        )

    suspend fun requestDeviceCode(clientId: String): DeviceCode =
        withContext(Dispatchers.IO) {
            val form = FormBody.Builder().add("client_id", clientId).add("scope", GithubConfig.SCOPES).build()
            val json =
                JSONObject(
                    execute(
                        Request.Builder()
                            .url("https://github.com/login/device/code")
                            .header("Accept", "application/json")
                            .post(form)
                            .build()
                    )
                )
            DeviceCode(
                deviceCode = json.getString("device_code"),
                userCode = json.getString("user_code"),
                verificationUri = json.getString("verification_uri"),
                interval = json.optInt("interval", 5),
            )
        }

    suspend fun pollForToken(clientId: String, code: DeviceCode): String {
        var interval = code.interval.coerceAtLeast(5)
        while (true) {
            delay(interval * 1000L)
            val json =
                withContext(Dispatchers.IO) {
                    val form =
                        FormBody.Builder()
                            .add("client_id", clientId)
                            .add("device_code", code.deviceCode)
                            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                            .build()
                    JSONObject(
                        execute(
                            Request.Builder()
                                .url("https://github.com/login/oauth/access_token")
                                .header("Accept", "application/json")
                                .post(form)
                                .build()
                        )
                    )
                }
            json.str("access_token")?.takeIf { it.isNotBlank() }?.let { return it }
            when (json.optString("error")) {
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5
                "expired_token" -> throw GithubApiException(400, "The code expired. Start sign-in again.")
                "access_denied" -> throw GithubApiException(403, "Authorization was denied.")
                else -> throw GithubApiException(400, json.optString("error_description", "Sign-in failed."))
            }
        }
    }

    suspend fun tokenScopes(token: String): Set<String>? =
        withContext(Dispatchers.IO) {
            val request =
                Request.Builder()
                    .url("$API/user")
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/vnd.github+json")
                    .build()
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    null
                } else {
                    resp.header("X-OAuth-Scopes")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
                }
            }
        }

    suspend fun getUser(token: String): GhUser =
        withContext(Dispatchers.IO) {
            val j = JSONObject(get(token, "$API/user"))
            GhUser(j.getString("login"), j.getLong("id"), j.str("name"), j.optString("avatar_url"))
        }

    suspend fun listRepos(token: String): List<GhRepo> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<GhRepo>()
            for (page in 1..10) {
                val arr = JSONArray(get(token, "$API/user/repos?per_page=100&sort=pushed&page=$page"))
                for (i in 0 until arr.length()) result += parseRepo(arr.getJSONObject(i))
                if (arr.length() < 100) break
            }
            result
        }

    suspend fun listBranches(token: String, fullName: String): List<String> =
        withContext(Dispatchers.IO) {
            val names = mutableListOf<String>()
            for (page in 1..5) {
                val arr = JSONArray(get(token, "$API/repos/$fullName/branches?per_page=100&page=$page"))
                for (i in 0 until arr.length()) names += arr.getJSONObject(i).getString("name")
                if (arr.length() < 100) break
            }
            names
        }

    suspend fun listContents(token: String, fullName: String, path: String, ref: String): List<GhEntry> =
        withContext(Dispatchers.IO) {
            val encodedPath = Uri.encode(path, "/")
            val url = "$API/repos/$fullName/contents/$encodedPath?ref=${Uri.encode(ref)}"
            val arr = JSONArray(get(token, url))
            List(arr.length()) {
                    val e = arr.getJSONObject(it)
                    GhEntry(e.getString("name"), e.getString("path"), e.getString("type") == "dir")
                }
                .sortedWith(compareByDescending<GhEntry> { it.isDir }.thenBy { it.name.lowercase() })
        }

    suspend fun readFile(token: String, fullName: String, path: String, ref: String): String =
        withContext(Dispatchers.IO) {
            val url = "$API/repos/$fullName/contents/${Uri.encode(path, "/")}?ref=${Uri.encode(ref)}"
            execute(
                Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/vnd.github.raw+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .build()
            )
        }

    suspend fun createRepo(
        token: String,
        name: String,
        description: String?,
        isPrivate: Boolean,
        autoInit: Boolean,
    ): GhRepo =
        withContext(Dispatchers.IO) {
            val json = JSONObject().put("name", name).put("private", isPrivate).put("auto_init", autoInit)
            if (!description.isNullOrBlank()) json.put("description", description)
            parseRepo(JSONObject(send(token, "POST", "$API/user/repos", json)))
        }

    suspend fun updateRepo(
        token: String,
        fullName: String,
        name: String? = null,
        description: String? = null,
        isPrivate: Boolean? = null,
        archived: Boolean? = null,
    ): GhRepo =
        withContext(Dispatchers.IO) {
            val json = JSONObject()
            name?.let { json.put("name", it) }
            description?.let { json.put("description", it) }
            isPrivate?.let { json.put("private", it) }
            archived?.let { json.put("archived", it) }
            parseRepo(JSONObject(send(token, "PATCH", "$API/repos/$fullName", json)))
        }

    suspend fun deleteRepo(token: String, fullName: String) {
        withContext(Dispatchers.IO) { send(token, "DELETE", "$API/repos/$fullName") }
    }

    private fun JSONObject.strOrEmpty(key: String): String = if (isNull(key)) "" else optString(key)

    suspend fun searchRepos(token: String, query: String, sort: String?, page: Int): SearchPage =
        withContext(Dispatchers.IO) {
            val order = if (sort != null) "&sort=$sort&order=desc" else ""
            val j = JSONObject(get(token, "$API/search/repositories?q=${Uri.encode(query)}&per_page=30&page=$page$order"))
            val items = j.optJSONArray("items") ?: JSONArray()
            SearchPage(
                repos = List(items.length()) { parseRepo(items.getJSONObject(it)).copy(canAdmin = false) },
                total = j.optInt("total_count"),
            )
        }

    suspend fun listStarred(token: String): List<GhRepo> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<GhRepo>()
            for (page in 1..5) {
                val arr = JSONArray(get(token, "$API/user/starred?per_page=100&page=$page"))
                for (i in 0 until arr.length()) result += parseRepo(arr.getJSONObject(i))
                if (arr.length() < 100) break
            }
            result
        }

    suspend fun listNotifications(token: String, all: Boolean): List<GhNotification> =
        withContext(Dispatchers.IO) {
            val arr = JSONArray(get(token, "$API/notifications?per_page=50" + if (all) "&all=true" else ""))
            List(arr.length()) {
                val n = arr.getJSONObject(it)
                val subject = n.optJSONObject("subject")
                GhNotification(
                    id = n.getString("id"),
                    repo = n.optJSONObject("repository")?.optString("full_name").orEmpty(),
                    title = subject?.optString("title").orEmpty(),
                    type = subject?.optString("type").orEmpty(),
                    reason = n.optString("reason"),
                    updatedAt = n.optString("updated_at"),
                    unread = n.optBoolean("unread", true),
                    subjectUrl = subject?.optString("url").orEmpty(),
                )
            }
        }

    suspend fun subjectState(token: String, url: String): String? =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("$API/")) return@withContext null
            val j = JSONObject(get(token, url))
            when {
                j.optBoolean("merged") || !j.isNull("merged_at") -> "merged"
                else -> j.optString("state").takeIf { it.isNotBlank() }
            }
        }

    suspend fun markNotificationRead(token: String, id: String) {
        withContext(Dispatchers.IO) { send(token, "PATCH", "$API/notifications/threads/$id") }
    }

    suspend fun markAllNotificationsRead(token: String) {
        withContext(Dispatchers.IO) { send(token, "PUT", "$API/notifications") }
    }

    suspend fun submitReview(token: String, fullName: String, number: Int, event: String, body: String) {
        withContext(Dispatchers.IO) {
            send(
                token,
                "POST",
                "$API/repos/$fullName/pulls/$number/reviews",
                JSONObject().put("event", event).apply { if (body.isNotBlank()) put("body", body) },
            )
        }
    }

    suspend fun getRepo(token: String, fullName: String): GhRepo =
        withContext(Dispatchers.IO) { parseRepo(JSONObject(get(token, "$API/repos/$fullName"))) }

    suspend fun listReleases(token: String, fullName: String, page: Int, perPage: Int): List<GhRelease> =
        withContext(Dispatchers.IO) {
            val arr = JSONArray(get(token, "$API/repos/$fullName/releases?per_page=$perPage&page=$page"))
            List(arr.length()) {
                val r = arr.getJSONObject(it)
                val assets = r.optJSONArray("assets") ?: JSONArray()
                GhRelease(
                    id = r.getLong("id"),
                    tag = r.optString("tag_name"),
                    name = r.strOrEmpty("name"),
                    body = r.strOrEmpty("body"),
                    prerelease = r.optBoolean("prerelease"),
                    draft = r.optBoolean("draft"),
                    publishedAt = r.strOrEmpty("published_at").ifBlank { r.strOrEmpty("created_at") },
                    author = r.optJSONObject("author")?.optString("login").orEmpty(),
                    htmlUrl = r.optString("html_url"),
                    zipballUrl = r.strOrEmpty("zipball_url"),
                    tarballUrl = r.strOrEmpty("tarball_url"),
                    assets =
                        List(assets.length()) { i ->
                            val a = assets.getJSONObject(i)
                            GhAsset(
                                id = a.getLong("id"),
                                name = a.optString("name"),
                                size = a.optLong("size"),
                                downloadCount = a.optInt("download_count"),
                                apiUrl = a.optString("url"),
                            )
                        },
                )
            }
        }

    suspend fun listWorkflows(token: String, fullName: String): List<GhWorkflow> =
        withContext(Dispatchers.IO) {
            val arr = JSONObject(get(token, "$API/repos/$fullName/actions/workflows?per_page=100")).optJSONArray("workflows") ?: JSONArray()
            List(arr.length()) {
                val w = arr.getJSONObject(it)
                GhWorkflow(w.getLong("id"), w.optString("name"), w.optString("path"), w.optString("state"))
            }
        }

    private fun parseRun(r: JSONObject) =
        GhRun(
            id = r.getLong("id"),
            workflowName = r.strOrEmpty("name"),
            title = r.strOrEmpty("display_title").ifBlank { r.strOrEmpty("name") },
            number = r.optInt("run_number"),
            status = r.optString("status"),
            conclusion = r.str("conclusion"),
            branch = r.strOrEmpty("head_branch"),
            event = r.optString("event"),
            actor = r.optJSONObject("actor")?.optString("login").orEmpty(),
            createdAt = r.optString("created_at"),
            htmlUrl = r.optString("html_url"),
            attempt = r.optInt("run_attempt", 1),
        )

    suspend fun listRuns(token: String, fullName: String, workflowId: Long?, page: Int, perPage: Int): List<GhRun> =
        withContext(Dispatchers.IO) {
            val base =
                if (workflowId != null) "$API/repos/$fullName/actions/workflows/$workflowId/runs"
                else "$API/repos/$fullName/actions/runs"
            val arr = JSONObject(get(token, "$base?per_page=$perPage&page=$page")).optJSONArray("workflow_runs") ?: JSONArray()
            List(arr.length()) { parseRun(arr.getJSONObject(it)) }
        }

    suspend fun getRun(token: String, fullName: String, runId: Long): GhRun =
        withContext(Dispatchers.IO) { parseRun(JSONObject(get(token, "$API/repos/$fullName/actions/runs/$runId"))) }

    suspend fun listJobs(token: String, fullName: String, runId: Long): List<GhJob> =
        withContext(Dispatchers.IO) {
            val arr = JSONObject(get(token, "$API/repos/$fullName/actions/runs/$runId/jobs?per_page=100")).optJSONArray("jobs") ?: JSONArray()
            List(arr.length()) {
                val j = arr.getJSONObject(it)
                val steps = j.optJSONArray("steps") ?: JSONArray()
                GhJob(
                    id = j.getLong("id"),
                    name = j.optString("name"),
                    status = j.optString("status"),
                    conclusion = j.str("conclusion"),
                    htmlUrl = j.optString("html_url"),
                    steps =
                        List(steps.length()) { i ->
                            val s = steps.getJSONObject(i)
                            GhStep(s.optString("name"), s.optString("status"), s.str("conclusion"))
                        },
                )
            }
        }

    suspend fun listArtifacts(token: String, fullName: String, runId: Long): List<GhArtifact> =
        withContext(Dispatchers.IO) {
            val arr = JSONObject(get(token, "$API/repos/$fullName/actions/runs/$runId/artifacts?per_page=100")).optJSONArray("artifacts") ?: JSONArray()
            List(arr.length()) {
                val a = arr.getJSONObject(it)
                GhArtifact(
                    id = a.getLong("id"),
                    name = a.optString("name"),
                    size = a.optLong("size_in_bytes"),
                    expired = a.optBoolean("expired"),
                    downloadUrl = a.optString("archive_download_url"),
                )
            }
        }

    suspend fun forkRepo(token: String, fullName: String): GhRepo =
        withContext(Dispatchers.IO) { parseRepo(JSONObject(send(token, "POST", "$API/repos/$fullName/forks"))) }

    suspend fun syncFork(token: String, fullName: String, branch: String): String =
        withContext(Dispatchers.IO) {
            val body = send(token, "POST", "$API/repos/$fullName/merge-upstream", JSONObject().put("branch", branch))
            runCatching { JSONObject(body).optString("message") }.getOrDefault("").ifBlank { "Fork synced" }
        }

    suspend fun createRelease(
        token: String,
        fullName: String,
        tag: String,
        name: String,
        body: String,
        draft: Boolean,
        prerelease: Boolean,
        target: String?,
    ): String =
        withContext(Dispatchers.IO) {
            val json =
                JSONObject()
                    .put("tag_name", tag)
                    .put("name", name)
                    .put("body", body)
                    .put("draft", draft)
                    .put("prerelease", prerelease)
            if (!target.isNullOrBlank()) json.put("target_commitish", target)
            JSONObject(send(token, "POST", "$API/repos/$fullName/releases", json)).optString("html_url")
        }

    private fun parsePull(r: JSONObject) =
        GhPull(
            number = r.getInt("number"),
            title = r.strOrEmpty("title"),
            state = r.optString("state"),
            draft = r.optBoolean("draft"),
            merged = r.optBoolean("merged") || !r.isNull("merged_at"),
            author = r.optJSONObject("user")?.optString("login").orEmpty(),
            head = r.optJSONObject("head")?.optString("ref").orEmpty(),
            base = r.optJSONObject("base")?.optString("ref").orEmpty(),
            createdAt = r.optString("created_at"),
            htmlUrl = r.optString("html_url"),
            body = r.strOrEmpty("body"),
            comments = r.optInt("comments"),
        )

    suspend fun listPulls(token: String, fullName: String, state: String, page: Int, perPage: Int): List<GhPull> =
        withContext(Dispatchers.IO) {
            val arr = JSONArray(get(token, "$API/repos/$fullName/pulls?state=$state&per_page=$perPage&page=$page"))
            List(arr.length()) { parsePull(arr.getJSONObject(it)) }
        }

    suspend fun listPullFiles(token: String, fullName: String, number: Int): List<GhPullFile> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<GhPullFile>()
            for (page in 1..3) {
                val arr = JSONArray(get(token, "$API/repos/$fullName/pulls/$number/files?per_page=100&page=$page"))
                for (i in 0 until arr.length()) {
                    val f = arr.getJSONObject(i)
                    result +=
                        GhPullFile(
                            filename = f.optString("filename"),
                            status = f.optString("status"),
                            additions = f.optInt("additions"),
                            deletions = f.optInt("deletions"),
                            patch = f.strOrEmpty("patch"),
                        )
                }
                if (arr.length() < 100) break
            }
            result
        }

    suspend fun createPull(
        token: String,
        fullName: String,
        title: String,
        body: String,
        head: String,
        base: String,
        draft: Boolean,
    ): GhPull =
        withContext(Dispatchers.IO) {
            val json = JSONObject().put("title", title).put("body", body).put("head", head).put("base", base).put("draft", draft)
            parsePull(JSONObject(send(token, "POST", "$API/repos/$fullName/pulls", json)))
        }

    suspend fun mergePull(token: String, fullName: String, number: Int, method: String): String =
        withContext(Dispatchers.IO) {
            val body = send(token, "PUT", "$API/repos/$fullName/pulls/$number/merge", JSONObject().put("merge_method", method))
            runCatching { JSONObject(body).optString("message") }.getOrDefault("").ifBlank { "Merged" }
        }

    suspend fun setPullOpen(token: String, fullName: String, number: Int, open: Boolean): GhPull =
        withContext(Dispatchers.IO) {
            parsePull(
                JSONObject(send(token, "PATCH", "$API/repos/$fullName/pulls/$number", JSONObject().put("state", if (open) "open" else "closed")))
            )
        }

    private fun parseIssue(r: JSONObject): GhIssue {
        val labels = r.optJSONArray("labels") ?: JSONArray()
        return GhIssue(
            number = r.getInt("number"),
            title = r.strOrEmpty("title"),
            state = r.optString("state"),
            author = r.optJSONObject("user")?.optString("login").orEmpty(),
            body = r.strOrEmpty("body"),
            comments = r.optInt("comments"),
            labels = List(labels.length()) { labels.optJSONObject(it)?.optString("name").orEmpty() }.filter { it.isNotBlank() },
            createdAt = r.optString("created_at"),
            htmlUrl = r.optString("html_url"),
        )
    }

    suspend fun listIssues(token: String, fullName: String, state: String, page: Int, perPage: Int): IssuePage =
        withContext(Dispatchers.IO) {
            val arr = JSONArray(get(token, "$API/repos/$fullName/issues?state=$state&per_page=$perPage&page=$page"))
            val issues = mutableListOf<GhIssue>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (!o.has("pull_request")) issues += parseIssue(o)
            }
            IssuePage(issues, arr.length())
        }

    suspend fun createIssue(token: String, fullName: String, title: String, body: String): GhIssue =
        withContext(Dispatchers.IO) {
            val json = JSONObject().put("title", title)
            if (body.isNotBlank()) json.put("body", body)
            parseIssue(JSONObject(send(token, "POST", "$API/repos/$fullName/issues", json)))
        }

    suspend fun setIssueOpen(token: String, fullName: String, number: Int, open: Boolean): GhIssue =
        withContext(Dispatchers.IO) {
            parseIssue(
                JSONObject(send(token, "PATCH", "$API/repos/$fullName/issues/$number", JSONObject().put("state", if (open) "open" else "closed")))
            )
        }

    suspend fun listComments(token: String, fullName: String, number: Int): List<GhComment> =
        withContext(Dispatchers.IO) {
            val arr = JSONArray(get(token, "$API/repos/$fullName/issues/$number/comments?per_page=100"))
            List(arr.length()) {
                val c = arr.getJSONObject(it)
                GhComment(c.optJSONObject("user")?.optString("login").orEmpty(), c.strOrEmpty("body"), c.optString("created_at"))
            }
        }

    suspend fun addComment(token: String, fullName: String, number: Int, body: String) {
        withContext(Dispatchers.IO) {
            send(token, "POST", "$API/repos/$fullName/issues/$number/comments", JSONObject().put("body", body))
        }
    }

    suspend fun jobLog(token: String, fullName: String, jobId: Long): String =
        withContext(Dispatchers.IO) { get(token, "$API/repos/$fullName/actions/jobs/$jobId/logs") }

    suspend fun rerun(token: String, fullName: String, runId: Long, failedOnly: Boolean) {
        withContext(Dispatchers.IO) {
            send(token, "POST", "$API/repos/$fullName/actions/runs/$runId/" + if (failedOnly) "rerun-failed-jobs" else "rerun")
        }
    }

    suspend fun cancelRun(token: String, fullName: String, runId: Long) {
        withContext(Dispatchers.IO) { send(token, "POST", "$API/repos/$fullName/actions/runs/$runId/cancel") }
    }

    suspend fun dispatchWorkflow(token: String, fullName: String, workflowId: Long, ref: String) {
        withContext(Dispatchers.IO) {
            send(token, "POST", "$API/repos/$fullName/actions/workflows/$workflowId/dispatches", JSONObject().put("ref", ref))
        }
    }

    suspend fun download(token: String?, url: String, dest: File, onProgress: (done: Long, total: Long) -> Unit) {
        withContext(Dispatchers.IO) {
            val accept = if (url.contains("/releases/assets/")) "application/octet-stream" else "application/vnd.github+json"
            val builder = Request.Builder().url(url).header("Accept", accept)
            if (token != null && url.startsWith(API)) {
                builder.header("Authorization", "Bearer $token").header("X-GitHub-Api-Version", "2022-11-28")
            }
            val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val msg = runCatching { parseError(resp.body.string()) }.getOrNull().orEmpty()
                    throw GithubApiException(resp.code, msg.ifBlank { "Download failed (HTTP ${resp.code})" })
                }
                val body = resp.body
                val total = body.contentLength()
                dest.parentFile?.mkdirs()
                val part = File(dest.parentFile, dest.name + ".part")
                try {
                    body.byteStream().use { input ->
                        part.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            var reported = 0L
                            while (true) {
                                ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                if (done - reported >= 256 * 1024) {
                                    onProgress(done, total)
                                    reported = done
                                }
                            }
                            onProgress(done, total)
                        }
                    }
                    if (!part.renameTo(dest)) throw GithubApiException(0, "Could not save ${dest.name}")
                } catch (e: Throwable) {
                    part.delete()
                    throw e
                }
            }
        }
    }

    suspend fun downloadAvatar(avatarUrl: String): Bitmap =
        withContext(Dispatchers.IO) {
            val url = avatarUrl + (if ('?' in avatarUrl) "&" else "?") + "s=160"
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw GithubApiException(resp.code, "Could not load avatar")
                val bytes = resp.body.bytes()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw GithubApiException(0, "Bad avatar image")
            }
        }
}
