package com.forge.github

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.SvgDecoder
import coil.request.ImageRequest
import coil.size.Size as CoilSize
import com.rk.markdown.MarkdownText

internal data class ReadmeImage(val url: String, val alt: String, val link: String?)

internal sealed interface ReadmeBlock {
    data class Text(val md: String) : ReadmeBlock

    data class Images(val items: List<ReadmeImage>, val centered: Boolean) : ReadmeBlock
}

private val IMAGE_TOKEN =
    Regex(
        listOf(
                """\[!\[([^\]]*)]\(\s*([^)\s]+)[^)]*\)]\(\s*([^)\s]+)[^)]*\)""",
                """<a\b[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>\s*<img\b([^>]*?)/?>\s*</a>""",
                """!\[([^\]]*)]\(\s*([^)\s]+)[^)]*\)""",
                """<img\b([^>]*?)/?>""",
            )
            .joinToString("|") { "(?:$it)" },
        RegexOption.IGNORE_CASE,
    )

private val FENCE = Regex("(?s)(```.*?```|~~~.*?~~~)")
private val HAS_BREAK = Regex("""(?i)</p>|</div>|</center>|<br\s*/?>|\n[ \t]*\n""")
private val ANY_TAG = Regex("<[^>]*>")
private val CENTER_HINT = Regex("""(?i)align\s*=\s*["']?center|<center|text-align:\s*center""")

internal fun parseReadme(raw: String, repo: GhRepo, branch: String, readmePath: String): List<ReadmeBlock> {
    val out = mutableListOf<ReadmeBlock>()
    val dir = readmePath.substringBeforeLast('/', "")

    fun addText(s: String, clean: Boolean = true) {
        val t = (if (clean) cleanHtml(s) else s).trim()
        if (t.isEmpty()) return
        val last = out.lastOrNull()
        if (last is ReadmeBlock.Text) out[out.lastIndex] = ReadmeBlock.Text(last.md + "\n\n" + t) else out += ReadmeBlock.Text(t)
    }

    fun toImage(m: MatchResult): ReadmeImage? {
        val g = m.groupValues
        val (alt, src, link) =
            when {
                m.groups[2] != null -> Triple(g[1], g[2], g[3])
                m.groups[5] != null -> Triple(attr(g[5], "alt"), attr(g[5], "src"), g[4])
                m.groups[7] != null -> Triple(g[6], g[7], "")
                else -> Triple(attr(g[8], "alt"), attr(g[8], "src"), "")
            }
        if (src.isBlank() || src.startsWith("data:", ignoreCase = true)) return null
        return ReadmeImage(
            url = resolveUrl(src.trim(), repo, branch, dir, raw = true),
            alt = alt,
            link = link.trim().takeIf { it.isNotEmpty() && !it.startsWith("#") }?.let { resolveUrl(it, repo, branch, dir, raw = false) },
        )
    }

    fun processText(text: String) {
        var cursor = 0
        val run = mutableListOf<ReadmeImage>()
        var runCentered = false

        fun flush() {
            if (run.isNotEmpty()) out += ReadmeBlock.Images(run.toList(), runCentered)
            run.clear()
        }

        for (m in IMAGE_TOKEN.findAll(text)) {
            val gap = text.substring(cursor, m.range.first)
            val joins = run.isNotEmpty() && !HAS_BREAK.containsMatchIn(gap) && gap.replace(ANY_TAG, "").replace("&nbsp;", " ").isBlank()
            if (run.isNotEmpty() && !joins) flush()
            if (run.isEmpty()) {
                addText(gap)
                runCentered = isCentered(gap)
            }
            toImage(m)?.let { run += it }
            cursor = m.range.last + 1
        }
        flush()
        addText(text.substring(cursor))
    }

    val src = raw.replace(Regex("(?s)<!--.*?-->"), "")
    var at = 0
    for (f in FENCE.findAll(src)) {
        processText(src.substring(at, f.range.first))
        addText(f.value, clean = false)
        at = f.range.last + 1
    }
    processText(src.substring(at))
    return out
}

private fun attr(attrs: String, name: String): String =
    Regex("""(?i)\b$name\s*=\s*["']([^"']*)["']""").find(attrs)?.groupValues?.get(1).orEmpty()

private fun isCentered(before: String): Boolean {
    val tail = before.takeLast(250)
    val lastClose = listOf("</p>", "</div>", "</center>").maxOf { tail.lastIndexOf(it, ignoreCase = true) }
    return CENTER_HINT.containsMatchIn(if (lastClose >= 0) tail.substring(lastClose) else tail)
}

private fun resolveUrl(link: String, repo: GhRepo, branch: String, dir: String, raw: Boolean): String {
    if (link.startsWith("//")) return "https:$link"
    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(link)) return link
    val clean = link.removePrefix("./")
    val full = if (clean.startsWith("/")) clean.removePrefix("/") else listOf(dir, clean).filter { it.isNotEmpty() }.joinToString("/")
    val b = Uri.encode(branch, "/")
    val p = full.split("/").joinToString("/") { if (it.contains('%')) it else Uri.encode(it) }
    return if (raw) "https://raw.githubusercontent.com/${repo.fullName}/$b/$p" else "https://github.com/${repo.fullName}/blob/$b/$p"
}

private fun stripTags(s: String) = ANY_TAG.replace(s, "")

private fun cleanHtml(s: String): String {
    var t = s
    t = Regex("(?i)<br\\s*/?>").replace(t, "\n")
    t =
        Regex("(?is)<h([1-6])\\b[^>]*>(.*?)</h\\1>").replace(t) {
            "\n\n" + "#".repeat(it.groupValues[1].toInt()) + " " + stripTags(it.groupValues[2]).trim() + "\n\n"
        }
    t =
        Regex("""(?is)<a\b[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""").replace(t) {
            val inner = stripTags(it.groupValues[2]).trim()
            if (inner.isEmpty()) "" else "[$inner](${it.groupValues[1]})"
        }
    t = Regex("(?is)<(b|strong)>(.*?)</\\1>").replace(t) { "**" + it.groupValues[2] + "**" }
    t = Regex("(?is)<(i|em)>(.*?)</\\1>").replace(t) { "*" + it.groupValues[2] + "*" }
    t = Regex("(?is)<code>(.*?)</code>").replace(t) { "`" + it.groupValues[1] + "`" }
    t = Regex("(?is)<summary\\b[^>]*>(.*?)</summary>").replace(t) { "\n\n**" + stripTags(it.groupValues[1]).trim() + "**\n\n" }
    t = Regex("(?i)<li\\b[^>]*>").replace(t, "\n- ")
    t = Regex("(?i)</?(p|div|center|details|section|article|table|thead|tbody|tr|td|th|ul|ol|picture)\\b[^>]*>").replace(t, "\n")
    t = Regex("(?i)</?(span|source|kbd|sup|sub|font|small|big|u|li)\\b[^>]*>").replace(t, "")
    t = t.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
    return Regex("\n{3,}").replace(t, "\n\n")
}

@Composable
internal fun ReadmeContent(blocks: List<ReadmeBlock>, modifier: Modifier = Modifier) {
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    val loader = remember { ImageLoader.Builder(context).components { add(SvgDecoder.Factory()) }.build() }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is ReadmeBlock.Text -> MarkdownText(content = block.md, modifier = Modifier.fillMaxWidth())
                is ReadmeBlock.Images -> ReadmeImageRow(block, loader) { runCatching { uri.openUri(it) } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadmeImageRow(block: ReadmeBlock.Images, loader: ImageLoader, onOpen: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = if (block.centered) Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            block.items.forEach { ReadmeImageView(it, available, loader, onOpen) }
        }
    }
}

@Composable
private fun ReadmeImageView(img: ReadmeImage, maxWidth: Dp, loader: ImageLoader, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    var natural by remember(img.url) { mutableStateOf<IntSize?>(null) }
    var failed by remember(img.url) { mutableStateOf(false) }
    if (failed) return

    val n = natural
    if (n == null) {
        AsyncImage(
            model = ImageRequest.Builder(context).data(img.url).size(CoilSize.ORIGINAL).build(),
            contentDescription = null,
            imageLoader = loader,
            modifier = Modifier.size(1.dp),
            onSuccess = { s ->
                val d = s.result.drawable
                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) natural = IntSize(d.intrinsicWidth, d.intrinsicHeight) else failed = true
            },
            onError = { failed = true },
        )
    } else {
        val w = minOf(n.width.dp, maxWidth)
        val h = w * (n.height.toFloat() / n.width)
        val click = if (img.link != null) Modifier.clickable { onOpen(img.link) } else Modifier
        AsyncImage(
            model =
                ImageRequest.Builder(context)
                    .data(img.url)
                    .size(CoilSize((w.value * density).toInt().coerceAtLeast(1), (h.value * density).toInt().coerceAtLeast(1)))
                    .build(),
            contentDescription = img.alt.ifBlank { null },
            imageLoader = loader,
            contentScale = ContentScale.Fit,
            modifier = Modifier.width(w).height(h).then(click),
            onError = { failed = true },
        )
    }
}
