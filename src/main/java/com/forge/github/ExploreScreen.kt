package com.forge.github

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    private var sequence = 0

    val hasMore: Boolean
        get() = results.isNotEmpty() && results.size < total && page * PAGE_SIZE < 1000

    fun search(append: Boolean = false) {
        val q = query.trim()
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

    Column(Modifier.fillMaxSize()) {
        ForgeToolbar(
            extraLoading = state.loading,
            left = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    Text("Explore GitHub", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                    { IconButton(onClick = { state.query = "" }) { Icon(Icons.Outlined.Close, contentDescription = "Clear") } }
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
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SearchSort.entries.forEach { option ->
                FilterChip(
                    selected = state.sort == option,
                    onClick = {
                        state.sort = option
                        if (state.searched) state.search()
                    },
                    label = { Text(option.label) },
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                !state.searched && state.results.isEmpty() ->
                    ForgeEmptyState(
                        Vectors.GitHub,
                        "Search public repositories",
                        "Type a name or topic. owner/repo or a github.com link opens that repository directly. " +
                            "Qualifiers work too, e.g. language:kotlin stars:>100.",
                    )
                state.results.isEmpty() && !state.loading ->
                    ForgeEmptyState(Icons.Outlined.Search, "No repositories found", "Nothing matches \"${state.query.trim()}\".")
                else ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        item(key = "count") {
                            Text(
                                "%,d repositories".format(state.total),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        items(state.results, key = { it.fullName }) { repo ->
                            SearchRow(repo, isCloned = repo.fullName.lowercase() in cloned, onClick = { onOpen(repo) })
                        }
                        if (state.hasMore) {
                            item(key = "more") {
                                TextButton(
                                    enabled = !state.loading,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { state.search(append = true) },
                                ) {
                                    Text(if (state.loading) "Loading…" else "Load more")
                                }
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
                repo.updatedAt.take(10).takeIf { it.isNotBlank() }?.let { "updated $it" },
            )
            .joinToString(" · ")
    RepoListItem(repo = repo, title = repo.fullName, meta = meta, isCloned = isCloned, onClick = onClick)
}
