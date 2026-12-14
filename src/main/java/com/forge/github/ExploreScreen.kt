package com.forge.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rk.components.XedDropdownMenuItem
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class ExploreState(private val scope: CoroutineScope) {
    var query by mutableStateOf("")
    var sort by mutableStateOf(SearchSort.BestMatch)
    var results by mutableStateOf<List<GhRepo>>(emptyList())
    var total by mutableStateOf(0)
    var page by mutableStateOf(0)
    var searched by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    private var job: Job? = null
    private var activeQuery = ""
    private var sequence = 0

    val hasMore: Boolean
        get() = results.isNotEmpty() && results.size < total && page * PAGE_SIZE < 1000

    fun search(append: Boolean = false) {
        val q = if (append) activeQuery.ifBlank { query.trim() } else query.trim()
        if (q.isEmpty()) return
        if (append && loading) return
        job?.cancel()
        val id = ++sequence
        val next = if (append) page + 1 else 1
        job =
            scope.launch {
                loading = true
                error = null
                try {
                    val direct = if (append) null else GithubTools.lookup(q)
                    val found = GithubTools.search(q, sort, next)
                    val base = if (append) results else emptyList()
                    var merged = (base + found.repos).distinctBy { it.fullName.lowercase() }
                    if (direct != null) {
                        merged = listOf(direct) + merged.filterNot { it.fullName.equals(direct.fullName, ignoreCase = true) }
                    }
                    results = merged
                    total = maxOf(found.total, merged.size)
                    page = next
                    if (!append) {
                        activeQuery = q
                        ForgePrefs.addSearch(q)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = GithubTools.describe(e)
                    if (!append) {
                        results = emptyList()
                        total = 0
                    }
                } finally {
                    if (id == sequence) {
                        loading = false
                        searched = true
                    }
                }
            }
    }
}

@Composable
internal fun ExploreScreen(state: ExploreState, onBack: () -> Unit, onOpen: (GhRepo) -> Unit) {
    val cloned by GithubManager.cloned.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current
    var sortMenu by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ForgeToolbar(
            extraLoading = state.loading,
            left = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Vectors.ArrowBack, contentDescription = "Back") }
                    Text("Search GitHub", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
        )
        ErrorBanner()

        OutlinedTextField(
            value = state.query,
            onValueChange = { state.query = it },
            placeholder = { Text("Search GitHub") },
            trailingIcon =
                if (state.query.isNotEmpty()) {
                    { IconButton(onClick = { state.query = "" }) { Icon(Vectors.Close, contentDescription = "Clear") } }
                } else null,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions =
                KeyboardActions(
                    onSearch = {
                        focus.clearFocus()
                        state.search()
                    }
                ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )

        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (state.results.isNotEmpty()) "%,d repositories".format(state.total) else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box {
                TextButton(onClick = { sortMenu = true }) {
                    Text(state.sort.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Spacer(Modifier.width(2.dp))
                    Icon(Vectors.ChevronDown, contentDescription = "Sort", modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    SearchSort.entries.forEach { option ->
                        XedDropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                sortMenu = false
                                if (state.sort != option) {
                                    state.sort = option
                                    if (state.searched) state.search()
                                }
                            },
                        )
                    }
                }
            }
        }

        ForgePullRefresh(
            refreshing = state.loading,
            onRefresh = { if (state.searched) state.search() },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            when {
                !state.searched && state.results.isEmpty() ->
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            Vectors.GitHub,
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                        Spacer(Modifier.size(12.dp))
                        Text("Find public repositories", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                        Spacer(Modifier.size(4.dp))
                        Text(
                            "Search by name or topic, or paste owner/repo or a GitHub link.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.size(16.dp))
                        var recents by remember { mutableStateOf(ForgePrefs.recentSearches()) }
                        if (recents.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Recent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(
                                    onClick = {
                                        ForgePrefs.clearSearches()
                                        recents = emptyList()
                                    }
                                ) {
                                    Text("Clear", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            recents.take(5).forEach { recent ->
                                AssistChip(
                                    onClick = {
                                        state.query = recent
                                        focus.clearFocus()
                                        state.search()
                                    },
                                    label = { Text(recent, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                            Spacer(Modifier.size(8.dp))
                        }
                        Text("Try", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf("kotlin editor", "language:rust stars:>1000", "JetBrains/kotlin").forEach { example ->
                            AssistChip(
                                onClick = {
                                    state.query = example
                                    focus.clearFocus()
                                    state.search()
                                },
                                label = { Text(example, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                state.results.isEmpty() && !state.loading ->
                    ForgeEmptyState(Vectors.Search, "No repositories found", "Nothing matches \"${state.query.trim()}\".")
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(state.results, key = { it.fullName }) { repo ->
                            SearchRow(repo, isCloned = repo.fullName.lowercase() in cloned, onClick = { onOpen(repo) })
                        }
                        if (state.hasMore) {
                            item(key = "more") {
                                LoadMoreButton(loading = state.loading, onClick = { state.search(append = true) })
                            }
                        }
                    }
            }
        }
    }
}

@Composable
private fun SearchRow(repo: GhRepo, isCloned: Boolean, onClick: () -> Unit) {
    val meta =
        listOfNotNull(
                "★ ${formatCount(repo.stars)}",
                repo.language,
                repo.updatedAt.takeIf { it.isNotBlank() }?.let { "updated ${formatTime(it)}" },
            )
            .joinToString(" · ")
    RepoListItem(repo = repo, title = repo.fullName, meta = meta, isCloned = isCloned, onClick = onClick)
}
