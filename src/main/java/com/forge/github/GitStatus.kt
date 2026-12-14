package com.forge.github

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal object GitStatus {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private val _repos = MutableStateFlow<Map<String, RepoStatus>>(emptyMap())
    val repos: StateFlow<Map<String, RepoStatus>> = _repos.asStateFlow()

    private val _failed = MutableStateFlow<Set<String>>(emptySet())
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    private val _paths = MutableStateFlow<Map<String, ChangeKind>>(emptyMap())
    val paths: StateFlow<Map<String, ChangeKind>> = _paths.asStateFlow()

    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _lineDiffs = MutableStateFlow<Map<String, Map<Int, LineDiffKind>>>(emptyMap())
    fun lineDiffs(absolutePath: String): Map<Int, LineDiffKind>? = _lineDiffs.value[absolutePath]

    private val diffJobs = HashMap<String, Job>()
    private val refreshJobs = HashMap<String, Job>()

    fun repoFor(absolutePath: String): File? =
        GithubManager.cloneDirs().firstOrNull {
            absolutePath == it.absolutePath || absolutePath.startsWith(it.absolutePath + File.separator)
        }

    fun refreshForPath(absolutePath: String) {
        repoFor(absolutePath)?.let { refresh(it) }
    }

    fun refreshAll() {
        val live = GithubManager.cloneDirs().map { it.absolutePath }.toSet()
        synchronized(lock) {
            _repos.value = _repos.value.filterKeys { it in live }
            publishPaths()
        }
        GithubManager.cloneDirs().forEach { refresh(it) }
    }

    fun refresh(dir: File) {
        val key = dir.absolutePath
        synchronized(lock) {
            refreshJobs[key]?.cancel()
            refreshJobs[key] =
                scope.launch {
                    delay(120)
                    val st =
                        runCatching { GitOps.status(dir) }
                            .onFailure { ForgeLog.w("Could not read git status of ${dir.name}", it) }
                            .getOrNull()
                    ensureActive()
                    synchronized(lock) {
                        if (st != null) _repos.value = _repos.value + (key to st) else _repos.value = _repos.value - key
                        _failed.value = if (st == null) _failed.value + key else _failed.value - key
                        publishPaths()
                        _version.value = _version.value + 1
                    }
                }
        }
    }

    fun dispose() {
        synchronized(lock) {
            refreshJobs.values.forEach { it.cancel() }
            refreshJobs.clear()
            diffJobs.values.forEach { it.cancel() }
            diffJobs.clear()
            _repos.value = emptyMap()
            _paths.value = emptyMap()
            _failed.value = emptySet()
        }
        _lineDiffs.value = emptyMap()
    }

    private fun publishPaths() {
        _paths.value = _repos.value.values.flatMap { it.changes }.associate { it.absolutePath to it.kind }
    }

    fun requestLineDiff(absolutePath: String, bufferText: String, onDone: () -> Unit) {
        val dir = repoFor(absolutePath) ?: return
        synchronized(lock) {
            diffJobs[absolutePath]?.cancel()
            diffJobs[absolutePath] =
                scope.launch {
                    delay(80)
                    val rel = absolutePath.removePrefix(dir.absolutePath + File.separator)
                    val diffs =
                        runCatching { GitOps.lineDiffs(dir, rel, bufferText) }
                            .onFailure { ForgeLog.w("Could not diff $rel", it) }
                            .getOrNull()
                    ensureActive()
                    if (diffs != null) {
                        _lineDiffs.update { if (diffs.isEmpty()) it - absolutePath else it + (absolutePath to diffs) }
                        onDone()
                    }
                    synchronized(lock) { if (diffJobs[absolutePath] === coroutineContext[Job]) diffJobs.remove(absolutePath) }
                }
        }
    }
}
