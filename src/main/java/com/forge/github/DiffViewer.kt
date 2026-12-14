package com.forge.github

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rk.activities.main.MainActivity
import com.rk.activities.main.ui.drawerStateRef
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DiffTarget(val path: String, val hash: String?)

internal enum class DiffKind {
    Context,
    Added,
    Removed,
}

internal sealed interface DiffRow {
    data class Hunk(val header: String) : DiffRow

    data class Line(val kind: DiffKind, val oldNo: Int?, val newNo: Int?, val text: String) : DiffRow

    data class Note(val text: String) : DiffRow
}

internal data class SidePair(
    val left: DiffRow.Line?,
    val right: DiffRow.Line?,
    val hunk: DiffRow.Hunk? = null,
    val note: DiffRow.Note? = null,
)

private val HUNK_HEADER = Regex("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@(.*)$")

internal fun parseUnifiedDiff(text: String): List<DiffRow> {
    val rows = ArrayList<DiffRow>()
    var inHunk = false
    var oldNo = 0
    var newNo = 0
    for (raw in text.trimEnd('\n', '\r').lineSequence()) {
        val m = HUNK_HEADER.matchEntire(raw)
        if (m != null) {
            inHunk = true
            oldNo = m.groupValues[1].toInt()
            newNo = m.groupValues[2].toInt()
            rows.add(DiffRow.Hunk(raw))
        } else if (raw.startsWith("diff --git")) {
            inHunk = false
        } else if (!inHunk) {
            if (raw.startsWith("Binary files") || raw.startsWith("GIT binary patch")) {
                rows.add(DiffRow.Note("Binary file, no text diff"))
            }
        } else if (raw.startsWith("+")) {
            rows.add(DiffRow.Line(DiffKind.Added, null, newNo, raw.substring(1)))
            newNo++
        } else if (raw.startsWith("-")) {
            rows.add(DiffRow.Line(DiffKind.Removed, oldNo, null, raw.substring(1)))
            oldNo++
        } else if (raw.startsWith("\\")) {
            rows.add(DiffRow.Note("No newline at end of file"))
        } else {
            rows.add(DiffRow.Line(DiffKind.Context, oldNo, newNo, raw.removePrefix(" ")))
            oldNo++
            newNo++
        }
    }
    return rows
}

internal fun toSideBySide(rows: List<DiffRow>): List<SidePair> {
    val out = ArrayList<SidePair>()
    var i = 0
    while (i < rows.size) {
        val r = rows[i]
        if (r is DiffRow.Hunk) {
            out.add(SidePair(null, null, hunk = r))
            i++
        } else if (r is DiffRow.Note) {
            out.add(SidePair(null, null, note = r))
            i++
        } else if (r is DiffRow.Line && r.kind == DiffKind.Context) {
            out.add(SidePair(r, r))
            i++
        } else {
            val removed = ArrayList<DiffRow.Line>()
            val added = ArrayList<DiffRow.Line>()
            while (i < rows.size) {
                val l = rows[i] as? DiffRow.Line ?: break
                if (l.kind == DiffKind.Removed && added.isEmpty()) {
                    removed.add(l)
                } else if (l.kind == DiffKind.Added) {
                    added.add(l)
                } else {
                    break
                }
                i++
            }
            for (k in 0 until maxOf(removed.size, added.size)) {
                out.add(SidePair(removed.getOrNull(k), added.getOrNull(k)))
            }
        }
    }
    return out
}

internal fun openDiffAsText(title: String, content: String) {
    MainActivity.instance?.viewModel?.editorManager?.addPreviewTab(title = title, content = content, extension = "diff")
    MainScope().launch { drawerStateRef.get()?.close() }
}

@Composable
internal fun FileDiffDialog(dir: File, target: DiffTarget, onOpenedAsText: () -> Unit, onDismiss: () -> Unit) {
    val name = target.path.substringAfterLast('/')
    DiffViewerDialog(
        title = name,
        subtitle = target.path,
        load = { withContext(Dispatchers.IO) { GitOps.diff(dir, target.path, target.hash) } },
        onOpenAsText = { text ->
            openDiffAsText(name, text)
            onDismiss()
            onOpenedAsText()
        },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun DiffViewerDialog(
    title: String,
    subtitle: String? = null,
    load: suspend () -> String,
    onOpenAsText: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var text by remember(title, subtitle) { mutableStateOf<String?>(null) }
    var error by remember(title, subtitle) { mutableStateOf<String?>(null) }
    var split by remember { mutableStateOf(false) }

    LaunchedEffect(title, subtitle) {
        try {
            text = load()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "Could not read the diff: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    val loaded = text
    val rows = remember(loaded) { loaded?.let { parseUnifiedDiff(it) }.orEmpty() }
    val pairs = remember(rows, split) { if (split) toSideBySide(rows) else emptyList() }
    val added = remember(rows) { rows.count { it is DiffRow.Line && it.kind == DiffKind.Added } }
    val removed = remember(rows) { rows.count { it is DiffRow.Line && it.kind == DiffKind.Removed } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                ForgeToolbar(
                    extraLoading = loaded == null && error == null,
                    left = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) { Icon(Vectors.Close, contentDescription = xs("close", "Close")) }
                            Column {
                                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (loaded != null) "+$added  −$removed" + (subtitle?.let { "  •  $it" } ?: "") else (subtitle ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    right = {
                        TextButton(onClick = { split = !split }) { Text(if (split) "Unified" else "Split") }
                        if (onOpenAsText != null && loaded != null) {
                            TextButton(onClick = { onOpenAsText(loaded) }) { Text("Text") }
                        }
                    },
                )
                val problem = error
                when {
                    problem != null ->
                        ForgeEmptyState(Vectors.Branch, "Could not show this diff", problem, Modifier.fillMaxSize())
                    loaded == null -> Box(Modifier.fillMaxSize())
                    rows.isEmpty() -> ForgeEmptyState(Vectors.Branch, "No textual changes", "This file has no line changes to show.", Modifier.fillMaxSize())
                    else -> DiffBody(rows, pairs, split)
                }
            }
        }
    }
}

@Composable
private fun DiffBody(rows: List<DiffRow>, pairs: List<SidePair>, split: Boolean) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)
    val palette = diffPalette()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = maxWidth
        val longest =
            remember(rows) {
                rows
                    .map {
                        when (it) {
                            is DiffRow.Line -> it.text
                            is DiffRow.Hunk -> it.header
                            is DiffRow.Note -> it.text
                        }
                    }
                    .maxByOrNull { it.length }
                    .orEmpty()
            }
        val textWidth =
            remember(longest, style) {
                with(density) { measurer.measure(longest, style, softWrap = false, maxLines = 1).size.width.toDp() }
            }
        val gutter = 38.dp
        val unifiedWidth = maxOf(viewport, gutter * 2 + 30.dp + textWidth + 16.dp)
        val pane = maxOf(viewport / 2, gutter + 12.dp + textWidth + 16.dp)
        val totalWidth = if (split) pane * 2 else unifiedWidth

        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            LazyColumn(Modifier.width(totalWidth).fillMaxHeight()) {
                if (split) {
                    items(pairs) { p -> SplitRow(p, pane, gutter, style, palette) }
                } else {
                    items(rows) { r -> UnifiedRow(r, unifiedWidth, gutter, style, palette) }
                }
            }
        }
    }
}

private class DiffPalette(
    val added: Color,
    val addedGutter: Color,
    val removed: Color,
    val removedGutter: Color,
    val hunk: Color,
    val hunkText: Color,
    val addedMark: Color,
    val removedMark: Color,
    val empty: Color,
    val neutralGutter: Color,
)

@Composable
private fun diffPalette(): DiffPalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return if (dark) {
        DiffPalette(
            added = Color(0xFF2EA043).copy(alpha = 0.15f),
            addedGutter = Color(0xFF2EA043).copy(alpha = 0.30f),
            removed = Color(0xFFF85149).copy(alpha = 0.15f),
            removedGutter = Color(0xFFF85149).copy(alpha = 0.30f),
            hunk = Color(0xFF388BFD).copy(alpha = 0.15f),
            hunkText = Color(0xFF58A6FF),
            addedMark = Color(0xFF3FB950),
            removedMark = Color(0xFFF85149),
            empty = Color(0xFF8B949E).copy(alpha = 0.10f),
            neutralGutter = Color(0xFF8B949E).copy(alpha = 0.08f),
        )
    } else {
        DiffPalette(
            added = Color(0xFFE6FFEC),
            addedGutter = Color(0xFFCCFFD8),
            removed = Color(0xFFFFEBE9),
            removedGutter = Color(0xFFFFD7D5),
            hunk = Color(0xFFDDF4FF),
            hunkText = Color(0xFF0969DA),
            addedMark = Color(0xFF1A7F37),
            removedMark = Color(0xFFCF222E),
            empty = Color(0xFFF6F8FA),
            neutralGutter = Color(0xFFF6F8FA),
        )
    }
}

private fun DiffPalette.line(kind: DiffKind?): Color =
    when (kind) {
        DiffKind.Added -> added
        DiffKind.Removed -> removed
        else -> Color.Transparent
    }

private fun DiffPalette.gutter(kind: DiffKind?): Color =
    when (kind) {
        DiffKind.Added -> addedGutter
        DiffKind.Removed -> removedGutter
        else -> neutralGutter
    }

@Composable
private fun LineNumber(n: Int?, width: Dp, style: TextStyle, background: Color) {
    Text(
        n?.toString().orEmpty(),
        style = style,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
        textAlign = TextAlign.End,
        maxLines = 1,
        modifier = Modifier.width(width).background(background).padding(end = 6.dp),
    )
}

@Composable
private fun HunkRow(header: String, width: Dp, style: TextStyle, palette: DiffPalette) {
    Text(
        header,
        style = style,
        color = palette.hunkText,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.width(width).background(palette.hunk).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun NoteRow(text: String, width: Dp, style: TextStyle) {
    Text(
        text,
        style = style.copy(fontFamily = FontFamily.Default),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.width(width).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun UnifiedRow(row: DiffRow, width: Dp, gutter: Dp, style: TextStyle, palette: DiffPalette) {
    when (row) {
        is DiffRow.Hunk -> HunkRow(row.header, width, style, palette)
        is DiffRow.Note -> NoteRow(row.text, width, style)
        is DiffRow.Line -> {
            val marker =
                when (row.kind) {
                    DiffKind.Added -> "+"
                    DiffKind.Removed -> "-"
                    DiffKind.Context -> " "
                }
            val markColor =
                when (row.kind) {
                    DiffKind.Added -> palette.addedMark
                    DiffKind.Removed -> palette.removedMark
                    DiffKind.Context -> Color.Transparent
                }
            val gutterColor = palette.gutter(row.kind)
            Row(Modifier.width(width).background(palette.line(row.kind)), verticalAlignment = Alignment.Top) {
                LineNumber(row.oldNo, gutter, style, gutterColor)
                LineNumber(row.newNo, gutter, style, gutterColor)
                Text(marker, style = style, color = markColor, modifier = Modifier.padding(start = 6.dp))
                Text(row.text, style = style, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 4.dp, end = 12.dp))
            }
        }
    }
}

@Composable
private fun SplitRow(pair: SidePair, pane: Dp, gutter: Dp, style: TextStyle, palette: DiffPalette) {
    val h = pair.hunk
    val n = pair.note
    if (h != null) {
        HunkRow(h.header, pane * 2, style, palette)
        return
    }
    if (n != null) {
        NoteRow(n.text, pane * 2, style)
        return
    }
    Row(Modifier.width(pane * 2)) {
        SplitCell(pair.left, pane, gutter, style, palette, left = true)
        SplitCell(pair.right, pane, gutter, style, palette, left = false)
    }
}

@Composable
private fun SplitCell(line: DiffRow.Line?, pane: Dp, gutter: Dp, style: TextStyle, palette: DiffPalette, left: Boolean) {
    val background = if (line == null) palette.empty else palette.line(line.kind)
    val gutterColor = if (line == null) palette.empty else palette.gutter(line.kind)
    Row(Modifier.width(pane).background(background), verticalAlignment = Alignment.Top) {
        LineNumber(if (left) line?.oldNo else line?.newNo, gutter, style, gutterColor)
        Text(line?.text.orEmpty(), style = style, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp, end = 12.dp))
    }
}
