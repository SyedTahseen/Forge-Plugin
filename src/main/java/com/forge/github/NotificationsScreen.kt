package com.forge.github

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rk.components.InfoBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal object ForgeNotifications {
    private val _unread = MutableStateFlow(0)
    val unread: StateFlow<Int> = _unread.asStateFlow()

    fun set(count: Int) {
        _unread.value = count.coerceAtLeast(0)
    }

    suspend fun refreshCount() {
        try {
            set(GithubTools.notifications().count { it.unread })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ForgeLog.w("Could not count unread notifications", e)
        }
    }
}

private fun typeLabel(type: String): String =
    when (type) {
        "PullRequest" -> "Pull request"
        "Issue" -> "Issue"
        "Commit" -> "Commit"
        "Release" -> "Release"
        "CheckSuite" -> "Check suite"
        "Discussion" -> "Discussion"
        else -> type.ifBlank { "Notification" }
    }

@Composable
internal fun NotificationsScreen(onBack: () -> Unit, onOpenRepo: (GhRepo) -> Unit) {
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<GhNotification>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var showAll by remember { mutableStateOf(false) }
    val states = remember { mutableStateMapOf<String, String>() }

    LaunchedEffect(reload, showAll) {
        loading = true
        error = null
        try {
            items = GithubTools.notifications(all = showAll)
            ForgeNotifications.set(items.count { it.unread })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = GithubTools.describe(e)
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        ForgeToolbar(
            extraLoading = loading,
            left = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Vectors.ArrowBack, contentDescription = "Back") }
                    Text("Notifications", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            right = {
                IconButton(
                    enabled = items.any { it.unread },
                    onClick = {
                        scope.launch {
                            try {
                                GithubTools.markAllNotificationsRead()
                                items = items.map { it.copy(unread = false) }
                                ForgeNotifications.set(0)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = GithubTools.describe(e)
                            }
                        }
                    },
                ) {
                    Icon(Vectors.Check, contentDescription = "Mark all as read")
                }
            },
        )
        ErrorBanner()
        error?.let { InfoBlock(text = it, warning = true, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !showAll, onClick = { showAll = false }, label = { Text("Unread") })
            FilterChip(selected = showAll, onClick = { showAll = true }, label = { Text("All") })
        }

        ForgePullRefresh(refreshing = loading, onRefresh = { reload++ }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (items.isEmpty() && !loading && error != null) {
                ForgeEmptyState(Vectors.Notifications, "Couldn't load notifications", "Pull down to try again.")
            } else if (items.isEmpty() && !loading) {
                ForgeEmptyState(
                    Vectors.Notifications,
                    if (showAll) "No notifications" else "You're all caught up",
                    if (showAll) "Nothing in your recent notifications." else "Unread mentions and review requests appear here. Pick All to see read ones.",
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(items, key = { it.id }) { n ->
                        LaunchedEffect(n.id) {
                            if ((n.type == "PullRequest" || n.type == "Issue") && n.subjectUrl.isNotBlank() && n.id !in states) {
                                try {
                                    GithubTools.subjectState(n.subjectUrl)?.let { states[n.id] = it }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    ForgeLog.w("Could not read the status of a notification", e)
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    scope.launch {
                                        if (n.unread) {
                                            items = items.map { if (it.id == n.id) it.copy(unread = false) else it }
                                            ForgeNotifications.set(items.count { it.unread })
                                            runCatching { GithubTools.markNotificationRead(n.id) }
                                                .onFailure { ForgeLog.w("Could not mark a notification as read", it) }
                                        }
                                        try {
                                            GithubTools.lookup(n.repo)?.let(onOpenRepo)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            error = GithubTools.describe(e)
                                        }
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                Modifier.padding(top = 6.dp)
                                    .size(8.dp)
                                    .background(if (n.unread) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent, CircleShape)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                when (states[n.id]) {
                                    "open" -> ForgeChip("Open", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                                    "merged" -> ForgeChip("Merged", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                                    "closed" -> ForgeChip("Closed", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                                    else -> Unit
                                }
                                Text(
                                    n.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (n.unread) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    listOf(n.repo, typeLabel(n.type), n.reason.replace('_', ' '), formatTime(n.updatedAt))
                                        .filter { it.isNotBlank() }
                                        .joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
