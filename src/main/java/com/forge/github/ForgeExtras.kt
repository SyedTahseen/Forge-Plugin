package com.forge.github

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.rk.utils.toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForgePullRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier, content = content)
}

internal object ForgeSession {
    private val sections = HashMap<String, Int>()
    private val branches = HashMap<String, String>()

    private fun key(repo: GhRepo) = repo.fullName.lowercase()

    fun section(repo: GhRepo): Int = sections[key(repo)] ?: 0

    fun branch(repo: GhRepo): String? = branches[key(repo)]

    fun setSection(repo: GhRepo, value: Int) {
        sections[key(repo)] = value
    }

    fun setBranch(repo: GhRepo, value: String) {
        branches[key(repo)] = value
    }
}

internal object ForgePrefs {
    private const val FILE = "forge_plugin_prefs"
    private const val MAX_REPOS = 15
    private const val MAX_MESSAGES = 12
    private const val MAX_SEARCHES = 8

    private fun prefs() = GithubManager.context().getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private val _recentRepos = MutableStateFlow<List<GhRepo>>(emptyList())
    val recentRepos: StateFlow<List<GhRepo>> = _recentRepos.asStateFlow()
    private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        _recentRepos.value =
            runCatching {
                    val arr = JSONArray(prefs().getString("recent_repos", "[]"))
                    List(arr.length()) { i ->
                        val o = arr.getJSONObject(i)
                        GhRepo(
                            name = o.getString("name"),
                            fullName = o.getString("fullName"),
                            owner = o.getString("owner"),
                            description = if (o.isNull("description")) null else o.optString("description"),
                            isPrivate = o.optBoolean("isPrivate"),
                            defaultBranch = o.optString("defaultBranch", "main"),
                            cloneUrl = o.optString("cloneUrl"),
                            updatedAt = o.optString("updatedAt"),
                            language = if (o.isNull("language")) null else o.optString("language"),
                            htmlUrl = o.optString("htmlUrl"),
                            stars = o.optInt("stars"),
                            canAdmin = o.optBoolean("canAdmin", false),
                        )
                    }
                }
                .getOrDefault(emptyList())
    }

    fun loadRecentRepos() = ensureLoaded()

    fun addRecentRepo(repo: GhRepo) {
        ensureLoaded()
        val next = (listOf(repo) + _recentRepos.value.filterNot { it.fullName.equals(repo.fullName, true) }).take(MAX_REPOS)
        _recentRepos.value = next
        val arr = JSONArray()
        next.forEach { r ->
            arr.put(
                JSONObject()
                    .put("name", r.name)
                    .put("fullName", r.fullName)
                    .put("owner", r.owner)
                    .put("description", r.description ?: JSONObject.NULL)
                    .put("isPrivate", r.isPrivate)
                    .put("defaultBranch", r.defaultBranch)
                    .put("cloneUrl", r.cloneUrl)
                    .put("updatedAt", r.updatedAt)
                    .put("language", r.language ?: JSONObject.NULL)
                    .put("htmlUrl", r.htmlUrl)
                    .put("stars", r.stars)
                    .put("canAdmin", r.canAdmin)
            )
        }
        prefs().edit().putString("recent_repos", arr.toString()).apply()
    }

    private fun readList(key: String): List<String> =
        runCatching {
                val arr = JSONArray(prefs().getString(key, "[]"))
                List(arr.length()) { arr.getString(it) }
            }
            .getOrDefault(emptyList())

    private fun pushToList(key: String, value: String, max: Int) {
        val v = value.trim()
        if (v.isEmpty()) return
        val next = (listOf(v) + readList(key).filterNot { it == v }).take(max)
        prefs().edit().putString(key, JSONArray(next).toString()).apply()
    }

    fun recentMessages(): List<String> = readList("recent_messages")

    fun addMessage(message: String) = pushToList("recent_messages", message.trim().take(500), MAX_MESSAGES)

    fun recentSearches(): List<String> = readList("recent_searches")

    fun addSearch(query: String) = pushToList("recent_searches", query, MAX_SEARCHES)

    fun clearSearches() {
        prefs().edit().remove("recent_searches").apply()
    }
}

internal fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    toast("Copied $label")
}

internal fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

internal object ForgeNotifier {
    private const val CHANNEL = "forge_downloads"
    private const val ID = 7421
    private var lastPercent = -1

    private fun allowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun manager(ctx: Context): NotificationManager {
        val m = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && m.getNotificationChannel(CHANNEL) == null) {
            m.createNotificationChannel(NotificationChannel(CHANNEL, "Forge downloads", NotificationManager.IMPORTANCE_LOW))
        }
        return m
    }

    private fun post(configure: NotificationCompat.Builder.() -> Unit) {
        runCatching {
            val ctx = GithubManager.context()
            if (!allowed(ctx)) return
            val b = NotificationCompat.Builder(ctx, CHANNEL).setOnlyAlertOnce(true)
            b.configure()
            manager(ctx).notify(ID, b.build())
        }
    }

    fun progress(name: String, done: Long, total: Long) {
        val percent = if (total > 0) (done * 100 / total).toInt() else -1
        if (percent == lastPercent && percent >= 0) return
        lastPercent = percent
        post {
            setSmallIcon(android.R.drawable.stat_sys_download)
            setContentTitle("Downloading $name")
            setOngoing(true)
            if (percent >= 0) {
                setProgress(100, percent, false)
                setContentText("$percent%")
            } else {
                setProgress(0, 0, true)
                setContentText(formatSize(done))
            }
        }
    }

    fun finished(name: String, location: String) {
        lastPercent = -1
        post {
            setSmallIcon(android.R.drawable.stat_sys_download_done)
            setContentTitle("Download complete")
            setContentText("$name · $location")
            setOngoing(false)
            setAutoCancel(true)
            setProgress(0, 0, false)
        }
    }

    fun failed(name: String) {
        lastPercent = -1
        post {
            setSmallIcon(android.R.drawable.stat_notify_error)
            setContentTitle("Download failed")
            setContentText(name)
            setOngoing(false)
            setAutoCancel(true)
            setProgress(0, 0, false)
        }
    }
}
