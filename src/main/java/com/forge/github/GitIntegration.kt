package com.forge.github

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rk.editor.Editor
import com.rk.editor.XedColorScheme
import com.rk.events.EditorEvent
import com.rk.events.EditorTabEvent
import com.rk.events.EventSubscription
import com.rk.events.Events
import com.rk.events.FileTreeEvent
import com.rk.feature.FeatureRegistry
import com.rk.file.FileDecoration
import com.rk.file.FileDecorationProvider
import com.rk.file.FileDecorationRegistry
import com.rk.file.FileObject
import com.rk.file.FileWrapper
import com.rk.file.FilePropertiesProvider
import com.rk.file.FilePropertiesRegistry
import com.rk.file.FileProperty
import com.rk.git.GitEvent
import com.rk.tabs.editor.EditorTab
import com.rk.theme.gitAdded
import com.rk.theme.gitConflicted
import com.rk.theme.gitModified
import com.rk.utils.toast
import com.rk.utils.withAlpha
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.InlayHintClickEvent
import io.github.rosemoe.sora.lang.styling.ExtraStylesProvider
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintProvider
import io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintsContainer
import io.github.rosemoe.sora.lang.styling.inlayHint.TextInlayHint
import io.github.rosemoe.sora.lang.styling.line.LineAnchorStyle
import io.github.rosemoe.sora.lang.styling.line.LineBackground
import io.github.rosemoe.sora.lang.styling.line.LineGutterBackground
import io.github.rosemoe.sora.text.batchEdit
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.Constants

internal object GitIntegration {
    private val subscriptions = mutableListOf<EventSubscription>()
    private val gutters = java.util.concurrent.ConcurrentHashMap<Editor, ForgeGutterProvider>()
    private val conflicts = java.util.concurrent.ConcurrentHashMap<Editor, ForgeConflictProvider>()

    fun xedGitActive(): Boolean = FeatureRegistry.isEnabled("enable_git")

    fun register() {
        FileDecorationRegistry.register(ForgeFileDecorations)
        FilePropertiesRegistry.register(ForgeFileProperties)

        subscriptions +=
            Events.subscribe<GitEvent.RepositoryInitialized> { ev ->
                withContext(Dispatchers.IO) { useMainAsInitialBranch(File(ev.root.getAbsolutePath())) }
            }
        subscriptions +=
            Events.subscribe<EditorTabEvent.Saved> {
                GitStatus.refreshForPath(it.file.getAbsolutePath())
                gutters.values.forEach { g -> g.requestUpdate() }
            }
        subscriptions +=
            Events.subscribe<FileTreeEvent.TreeSynchronized> { GitStatus.refreshForPath(it.parent.getAbsolutePath()) }
        subscriptions +=
            Events.subscribe<FileTreeEvent.Opened> {
                val root = it.projectRoot.getAbsolutePath()
                withContext(Dispatchers.IO) { useMainAsInitialBranch(File(root)) }
                GitStatus.refreshForPath(root)
            }

        subscriptions +=
            Events.subscribe<EditorEvent.InstanceCreated> { (editor) ->
                val g = ForgeGutterProvider(editor)
                gutters[editor] = g
                editor.registerExtraStylesProvider(g)

                val c = ForgeConflictProvider(editor)
                conflicts[editor] = c
                editor.registerExtraStylesProvider(c)
                editor.registerInlayHintProvider(c)
            }
        subscriptions +=
            Events.subscribe<EditorEvent.InstanceDestroyed> { (editor) ->
                gutters.remove(editor)?.dispose()
                conflicts.remove(editor)?.dispose()
            }
    }

    fun useMainAsInitialBranch(dir: File, branch: String = "main") {
        if (!File(dir, ".git").exists()) return
        runCatching {
                Git.open(dir).use { git ->
                    val repo = git.repository
                    val head = repo.exactRef(Constants.HEAD)
                    val onMaster = head?.isSymbolic == true && head.target.name == Constants.R_HEADS + "master"
                    val unborn = repo.resolve(Constants.HEAD) == null
                    if (!onMaster || !unborn || branch == "master") return@use

                    repo.updateRef(Constants.HEAD).link(Constants.R_HEADS + branch)
                    val config = repo.config
                    if (config.getString("remote", "origin", "url") != null) {
                        config.unsetSection("branch", "master")
                        config.setString("branch", branch, "remote", "origin")
                        config.setString("branch", branch, "merge", Constants.R_HEADS + branch)
                        config.save()
                    }
                }
            }
            .onFailure { ForgeLog.w("Could not switch the new repository to '$branch'", it) }
    }

    fun unregister() {
        FileDecorationRegistry.unregister(ForgeFileDecorations)
        FilePropertiesRegistry.unregister(ForgeFileProperties)
        subscriptions.forEach { it.unsubscribe() }
        subscriptions.clear()
        gutters.forEach { (editor, p) ->
            editor.unregisterExtraStylesProvider(p)
            p.dispose()
        }
        gutters.clear()
        conflicts.forEach { (editor, p) ->
            editor.unregisterExtraStylesProvider(p)
            editor.unregisterInlayHintProvider(p)
            p.dispose()
        }
        conflicts.clear()
    }
}

@Composable
internal fun ChangeKind.color(): Color =
    when (this) {
        ChangeKind.ADDED,
        ChangeKind.UNTRACKED -> MaterialTheme.colorScheme.gitAdded
        ChangeKind.DELETED -> if (MaterialTheme.colorScheme.background.luminance() < 0.5f) Color(0xFFF85149) else Color(0xFFCF222E)
        ChangeKind.CONFLICTING -> MaterialTheme.colorScheme.gitConflicted
        ChangeKind.MODIFIED,
        ChangeKind.RENAMED -> MaterialTheme.colorScheme.gitModified
    }

private object ForgeFileDecorations : FileDecorationProvider {
    @Composable
    override fun provideDecoration(file: FileObject): FileDecoration? {
        if (GitIntegration.xedGitActive()) return null
        val paths by GitStatus.paths.collectAsStateWithLifecycle()
        val path = file.getAbsolutePath()
        if (path.isEmpty()) return null
        val kind = paths[path]
        if (kind != null) return FileDecoration(color = kind.color())
        val prefix = path + File.separator
        if (paths.keys.any { it.startsWith(prefix) }) return FileDecoration(color = ChangeKind.MODIFIED.color())
        return null
    }
}

private object ForgeFileProperties : FilePropertiesProvider {
    @Composable
    override fun provideProperties(file: FileObject): List<FileProperty> {
        if (GitIntegration.xedGitActive()) return emptyList()
        val paths by GitStatus.paths.collectAsStateWithLifecycle()
        val kind = paths[file.getAbsolutePath()] ?: return emptyList()
        return listOf(
            FileProperty(
                label = "Git status",
                value = kind.name.lowercase().replaceFirstChar { it.uppercase() },
                valueColor = kind.color(),
            )
        )
    }
}

private fun Editor.forgeFilePath(): String? {
    val tab = ownerTab as? EditorTab ?: return null
    val path = (tab.file as? FileWrapper)?.file?.absolutePath ?: return null
    return if (GitStatus.repoFor(path) != null) path else null
}

internal class ForgeGutterProvider(private val editor: Editor) : ExtraStylesProvider {
    private var contentChangeSubscription = editor.subscribeAlways(ContentChangeEvent::class.java) { _ -> requestUpdate() }

    fun requestUpdate() {
        if (GitIntegration.xedGitActive()) return
        val path = editor.forgeFilePath() ?: return
        GitStatus.requestLineDiff(path, editor.text.toString()) { editor.postInvalidate() }
    }

    fun dispose() {
        contentChangeSubscription?.unsubscribe()
        contentChangeSubscription = null
        editor.unregisterExtraStylesProvider(this)
    }

    override fun getExtraStyles(line: Int, styles: MutableList<LineAnchorStyle>) {
        if (GitIntegration.xedGitActive()) return
        val path = editor.forgeFilePath() ?: return
        val diffs = GitStatus.lineDiffs(path) ?: return
        val kind = diffs[line] ?: return
        val colorInt =
            when (kind) {
                LineDiffKind.ADDED -> editor.colorScheme.getColor(XedColorScheme.GIT_MARKER_ADDED)
                LineDiffKind.MODIFIED -> editor.colorScheme.getColor(XedColorScheme.GIT_MARKER_MODIFIED)
                LineDiffKind.DELETED -> editor.colorScheme.getColor(XedColorScheme.GIT_MARKER_DELETED)
            }
        styles.add(LineGutterBackground(line) { colorInt })
    }
}

private enum class ConflictAction(val label: String) {
    ACCEPT_CURRENT("Accept current"),
    ACCEPT_INCOMING("Accept incoming"),
    ACCEPT_BOTH("Accept both"),
}

private class ConflictInlayHint(
    line: Int,
    column: Int,
    val conflict: ForgeConflictProvider.Conflict,
    val action: ConflictAction,
) : TextInlayHint(line, column, action.label)

internal class ForgeConflictProvider(private val editor: Editor) : ExtraStylesProvider, InlayHintProvider {
    data class Conflict(val startLine: Int, val middleLine: Int, val endLine: Int)

    private var conflicts = mutableListOf<Conflict>()
    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private var updateJob: Job? = null

    private val contentChangeSubscription = editor.subscribeAlways(ContentChangeEvent::class.java) { requestUpdate() }

    private val inlayHintClickSubscription =
        editor.subscribeAlways(InlayHintClickEvent::class.java) { event ->
            (event.inlayHint as? ConflictInlayHint)?.let { handleAction(it) }
        }

    init {
        requestUpdate()
    }

    private fun requestUpdate() {
        updateJob?.cancel()
        updateJob =
            scope.launch {
                delay(50.milliseconds)
                if (GitIntegration.xedGitActive() || editor.forgeFilePath() == null) {
                    if (conflicts.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            conflicts = mutableListOf()
                            editor.invalidateInlayHints()
                        }
                    }
                    return@launch
                }

                val text = editor.text
                val found = mutableListOf<Conflict>()
                var start = -1
                var middle = -1
                for (i in 0 until text.lineCount) {
                    val line = runCatching { text.getLineString(i) }.getOrNull() ?: break
                    if (line.startsWith("<<<<<<<")) {
                        start = i
                        middle = -1
                    } else if (line.startsWith("=======") && start != -1) {
                        middle = i
                    } else if (line.startsWith(">>>>>>>") && start != -1 && middle != -1) {
                        found.add(Conflict(start, middle, i))
                        start = -1
                        middle = -1
                    }
                }
                withContext(Dispatchers.Main) {
                    conflicts = found
                    editor.invalidateInlayHints()
                }
            }
    }

    override fun provideInlayHints(container: InlayHintsContainer) {
        if (conflicts.isEmpty()) return
        val text = editor.text
        val lineCount = text.lineCount
        for (c in conflicts) {
            if (c.startLine >= lineCount) continue
            val col = text.getColumnCount(c.startLine)
            container.add(ConflictInlayHint(c.startLine, col, c, ConflictAction.ACCEPT_CURRENT))
            container.add(ConflictInlayHint(c.startLine, col + 1, c, ConflictAction.ACCEPT_INCOMING))
            container.add(ConflictInlayHint(c.startLine, col + 2, c, ConflictAction.ACCEPT_BOTH))
        }
    }

    private fun handleAction(hint: ConflictInlayHint) {
        val c = hint.conflict
        val text = editor.text
        if (c.endLine >= text.lineCount) return

        fun removeLines(from: Int, to: Int) {
            if (to + 1 < text.lineCount) {
                text.delete(from, 0, to + 1, 0)
            } else if (from > 0) {
                text.delete(from - 1, text.getColumnCount(from - 1), to, text.getColumnCount(to))
            } else {
                text.delete(0, 0, to, text.getColumnCount(to))
            }
        }

        text.batchEdit {
            when (hint.action) {
                ConflictAction.ACCEPT_CURRENT -> {
                    removeLines(c.middleLine, c.endLine)
                    removeLines(c.startLine, c.startLine)
                }
                ConflictAction.ACCEPT_INCOMING -> {
                    removeLines(c.endLine, c.endLine)
                    removeLines(c.startLine, c.middleLine)
                }
                ConflictAction.ACCEPT_BOTH -> {
                    removeLines(c.endLine, c.endLine)
                    removeLines(c.middleLine, c.middleLine)
                    removeLines(c.startLine, c.startLine)
                }
            }
        }
        scope.launch(Dispatchers.Main) { toast(hint.action.label) }
    }

    override fun getExtraStyles(line: Int, styles: MutableList<LineAnchorStyle>) {
        if (GitIntegration.xedGitActive()) return
        val c = conflicts.find { line in it.startLine..it.endLine } ?: return
        val added = editor.colorScheme.getColor(XedColorScheme.GIT_MARKER_ADDED)
        val modified = editor.colorScheme.getColor(XedColorScheme.GIT_MARKER_MODIFIED)
        val color =
            when {
                line == c.startLine -> added
                line < c.middleLine -> added withAlpha 0.4f
                line == c.middleLine -> return
                line < c.endLine -> modified withAlpha 0.4f
                else -> modified
            }
        styles.add(LineBackground(line) { color })
    }

    fun dispose() {
        contentChangeSubscription.unsubscribe()
        inlayHintClickSubscription.unsubscribe()
        updateJob?.cancel()
        scope.cancel()
        editor.unregisterExtraStylesProvider(this)
        editor.unregisterInlayHintProvider(this)
    }
}
