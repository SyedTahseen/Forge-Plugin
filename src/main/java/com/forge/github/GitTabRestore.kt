package com.forge.github

import com.rk.activities.main.MainActivity
import com.rk.filetree.FileTreeTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object GitTabRestore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun start() {
        job?.cancel()
        job =
            scope.launch {
                var waited = 0L
                while (!drawerRestored() && waited < 60_000) {
                    delay(250)
                    waited += 250
                }
                runCatching { GithubManager.refreshCloned() }
                withContext(Dispatchers.Main) { upgrade() }
            }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private fun drawerRestored(): Boolean =
        runCatching { MainActivity.instance?.drawerViewModel?.stateRestored == true }.getOrDefault(false)

    private fun upgrade() {
        val vm = MainActivity.instance?.drawerViewModel ?: return
        val dirs = GithubManager.cloneDirs().map { it.absolutePath }.toSet()
        if (dirs.isEmpty()) return
        var changed = false
        val upgraded =
            vm.drawerTabs.value.map { tab ->
                if (tab is FileTreeTab && runCatching { tab.root.getAbsolutePath() }.getOrNull() in dirs) {
                    changed = true
                    GitRepoTab(tab)
                } else {
                    tab
                }
            }
        if (changed) vm.forcePushDrawerTabs(upgraded)
    }
}
