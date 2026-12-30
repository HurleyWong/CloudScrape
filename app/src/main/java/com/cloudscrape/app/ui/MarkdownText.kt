package com.cloudscrape.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cloudscrape.app.ui.theme.CloudShape
import com.cloudscrape.app.ui.theme.CloudSize
import com.cloudscrape.app.ui.theme.CloudSpace
import com.cloudscrape.app.ui.theme.CloudType
import com.cloudscrape.app.ui.theme.cloud

internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletItem(val level: Int, val text: String) : MarkdownBlock
    data class OrderedItem(val level: Int, val number: String, val text: String) : MarkdownBlock
    data class BlockQuote(val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data object Divider : MarkdownBlock
}

internal sealed interface InlineNode {
    data class Text(val text: String) : InlineNode
    data class Bold(val children: List<InlineNode>) : InlineNode
    data class Italic(val children: List<InlineNode>) : InlineNode
    data class BoldItalic(val children: List<InlineNode>) : InlineNode
    data class Strike(val children: List<InlineNode>) : InlineNode
    data class Code(val code: String) : InlineNode
    data class Link(val children: List<InlineNode>, val url: String) : InlineNode
}

private val headingRegex = Regex("""^(#{1,6})\s+(.*?)\s*#*\s*$""")
private val bulletRegex = Regex("""^([ \t]*)[-*+]\s+(.+)$""")
private val orderedRegex = Regex("""^([ \t]*)(\d+)[.)]\s+(.+)$""")
private val dividerRegex = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
private val tableSeparatorRegex = Regex("""^\|?(\s*:?-{3,}:?\s*\|)+\s*:?-{3,}:?\s*\|?$""")

private fun indentLevel(indent: String): Int {
    var spaces = 0
    for (ch in indent) spaces += if (ch == '\t') 4 else 1
    return (spaces / 2).coerceAtMost(3)
}

private fun splitTableCells(line: String): List<String> {
    var trimmed = line.trim()
    if (trimmed.startsWith('|')) trimmed = trimmed.drop(1)
    if (trimmed.endsWith('|')) trimmed = trimmed.dropLast(1)
    return trimmed.split('|').map { it.trim() }
}

private fun isBlockStart(line: String): Boolean {
    val trimmed = line.trim()
    if (trimmed.isEmpty()) return true
    if (trimmed.startsWith("```")) return true
    if (headingRegex.matches(trimmed)) return true
    if (dividerRegex.matches(line)) return true
    if (trimmed.startsWith(">")) return true
    if (bulletRegex.matches(line)) return true
    if (orderedRegex.matches(line)) return true
    return false
}

/**
 * 轻量级零依赖 GitHub Flavored Markdown 块级解析器。
 * 覆盖 Release Notes 常用的标题、多级无序/有序列表、引用、分割线、代码块、表格与段落。
 */
internal fun parseMarkdownBlocks(markdown: String, stripTitleVersion: String? = null): List<MarkdownBlock> {
    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').lines()
    val blocks = mutableListOf<MarkdownBlock>()
    var i = 0
    while (i < lines.size) {
        val raw = lines[i]
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }

        // Fenced code block
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                codeLines += lines[i]
                i++
            }
            if (i < lines.size) i++
            blocks += MarkdownBlock.CodeBlock(lang, codeLines.joinToString("\n").trimEnd())
            continue
        }

        // Horizontal rule
        if (dividerRegex.matches(raw)) {
            blocks += MarkdownBlock.Divider
            i++
            continue
        }

        // ATX Heading
        headingRegex.matchEntire(trimmed)?.let { m ->
            blocks += MarkdownBlock.Heading(m.groupValues[1].length, m.groupValues[2].trim())
            i++
            continue
        }

        // Table (header row + separator row)
        if ('|' in trimmed && i + 1 < lines.size && tableSeparatorRegex.matches(lines[i + 1].trim())) {
            val headers = splitTableCells(trimmed)
            i += 2
            val rows = mutableListOf<List<String>>()
            while (i < lines.size) {
                val rowLine = lines[i].trim()
                if (rowLine.isEmpty() || '|' !in rowLine) break
                val cells = splitTableCells(rowLine)
                rows += List(headers.size) { idx -> cells.getOrElse(idx) { "" } }
                i++
            }
            blocks += MarkdownBlock.Table(headers, rows)
            continue
        }

        // Blockquote
        if (trimmed.startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                quoteLines += lines[i].trim().removePrefix(">").trimStart()
                i++
            }
            blocks += MarkdownBlock.BlockQuote(quoteLines.joinToString("\n").trim())
            continue
        }

        // Unordered list item (also merge indented continuation lines)
        bulletRegex.matchEntire(raw)?.let { m ->
            val level = indentLevel(m.groupValues[1])
            val parts = mutableListOf(m.groupValues[2].trim())
            i++
            while (i < lines.size && lines[i].isNotBlank() && !isBlockStart(lines[i])) {
                parts += lines[i].trim()
                i++
            }
            blocks += MarkdownBlock.BulletItem(level, parts.joinToString(" "))
            continue
        }

        // Ordered list item
        orderedRegex.matchEntire(raw)?.let { m ->
            val level = indentLevel(m.groupValues[1])
            val num = m.groupValues[2]
            val parts = mutableListOf(m.groupValues[3].trim())
            i++
            while (i < lines.size && lines[i].isNotBlank() && !isBlockStart(lines[i])) {
                parts += lines[i].trim()
                i++
            }
            blocks += MarkdownBlock.OrderedItem(level, num, parts.joinToString(" "))
            continue
        }

        // Paragraph
        val paraLines = mutableListOf(trimmed)
        i++
        while (i < lines.size && lines[i].isNotBlank() && !isBlockStart(lines[i])) {
            if ('|' in lines[i] && i + 1 < lines.size && tableSeparatorRegex.matches(lines[i + 1].trim())) break
            paraLines += lines[i].trim()
            i++
        }
        blocks += MarkdownBlock.Paragraph(paraLines.joinToString(" "))
    }

    // 外层 Callout 标题已展示「vX.Y.Z 更新内容」，若正文首行仅重复「CloudScrape vX.Y.Z」则自动去重。
    if (!stripTitleVersion.isNullOrBlank() && blocks.size > 1) {
        val first = blocks.firstOrNull() as? MarkdownBlock.Heading
        val redundant = Regex("""(?i)^(cloudscrape\s+)?v?${Regex.escape(stripTitleVersion)}$""")
        if (first != null && redundant.matches(first.text.trim())) {
            return blocks.drop(1)
        }
    }
    return blocks
}

private fun isSafeHttpUrl(url: String): Boolean {
    val trimmed = url.trim()
    return trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.startsWith("http://", ignoreCase = true)
}

private fun isWordChar(ch: Char?): Boolean = ch != null && (ch.isLetterOrDigit() || ch == '_')

private fun findClosingMarker(text: String, from: Int, marker: String, wordGuarded: Boolean): Int {
    var pos = from
    while (pos <= text.length - marker.length) {
        if (text[pos] == '\\' && pos + 1 < text.length) {
            pos += 2
            continue
        }
        if (text[pos] == '`') {
            val closeTick = text.indexOf('`', pos + 1)
            if (closeTick > pos) {
                pos = closeTick + 1
                continue
            }
        }
        if (text.startsWith(marker, pos)) {
            val prev = text.getOrNull(pos - 1)
            val next = text.getOrNull(pos + marker.length)
            val validBoundary = !wordGuarded || !isWordChar(next)
            if (prev != ' ' && prev != '\t' && validBoundary) {
                return pos
            }
        }
        pos++
    }
    return -1
}

/**
 * 递归行内 Markdown 解析器，支持嵌套样式（如粗体中包含行内代码 `**`57.42 MiB`**`）。
 */
internal fun parseInlineMarkdown(text: String): List<InlineNode> {
    if (text.isEmpty()) return emptyList()
    val nodes = mutableListOf<InlineNode>()
    val buf = StringBuilder()

    fun flush() {
        if (buf.isNotEmpty()) {
            nodes += InlineNode.Text(buf.toString())
            buf.clear()
        }
    }

    var i = 0
    while (i < text.length) {
        val ch = text[i]

        // Backslash escape
        if (ch == '\\' && i + 1 < text.length && text[i + 1] in "\\`*_{}[]()#+-.!~|") {
            buf.append(text[i + 1])
            i += 2
            continue
        }

        // Inline code: ``...`` or `...`
        if (ch == '`') {
            val delim = if (text.startsWith("``", i)) "``" else "`"
            val end = text.indexOf(delim, i + delim.length)
            if (end > i + delim.length) {
                flush()
                nodes += InlineNode.Code(text.substring(i + delim.length, end).trim())
                i = end + delim.length
                continue
            }
        }

        // Link: [label](https://...)
        if (ch == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(closeBracket + 2, closeParen).trim()
                    if (isSafeHttpUrl(url)) {
                        flush()
                        nodes += InlineNode.Link(parseInlineMarkdown(label), url)
                        i = closeParen + 1
                        continue
                    }
                }
            }
        }

        // Bold + Italic: ***...***
        if (text.startsWith("***", i)) {
            val end = findClosingMarker(text, i + 3, "***", wordGuarded = false)
            if (end > i + 3) {
                flush()
                nodes += InlineNode.BoldItalic(parseInlineMarkdown(text.substring(i + 3, end)))
                i = end + 3
                continue
            }
        }

        // Bold: **...** or __...__
        if (text.startsWith("**", i)) {
            val end = findClosingMarker(text, i + 2, "**", wordGuarded = false)
            if (end > i + 2) {
                flush()
                nodes += InlineNode.Bold(parseInlineMarkdown(text.substring(i + 2, end)))
                i = end + 2
                continue
            }
        }
        if (text.startsWith("__", i) && !isWordChar(text.getOrNull(i - 1))) {
            val end = findClosingMarker(text, i + 2, "__", wordGuarded = true)
            if (end > i + 2) {
                flush()
                nodes += InlineNode.Bold(parseInlineMarkdown(text.substring(i + 2, end)))
                i = end + 2
                continue
            }
        }

        // Strikethrough: ~~...~~
        if (text.startsWith("~~", i)) {
            val end = findClosingMarker(text, i + 2, "~~", wordGuarded = false)
            if (end > i + 2) {
                flush()
                nodes += InlineNode.Strike(parseInlineMarkdown(text.substring(i + 2, end)))
                i = end + 2
                continue
            }
        }

        // Italic: *...* or _..._ (underscore guarded so snake_case identifiers stay untouched)
        if (ch == '*' && text.getOrNull(i + 1) != ' ' && text.getOrNull(i + 1) != '*') {
            val end = findClosingMarker(text, i + 1, "*", wordGuarded = false)
            if (end > i + 1) {
                flush()
                nodes += InlineNode.Italic(parseInlineMarkdown(text.substring(i + 1, end)))
                i = end + 1
                continue
            }
        }
        if (ch == '_' && !isWordChar(text.getOrNull(i - 1)) && text.getOrNull(i + 1) != ' ' && text.getOrNull(i + 1) != '_') {
            val end = findClosingMarker(text, i + 1, "_", wordGuarded = true)
            if (end > i + 1) {
                flush()
                nodes += InlineNode.Italic(parseInlineMarkdown(text.substring(i + 1, end)))
                i = end + 1
                continue
            }
        }

        buf.append(ch)
        i++
    }
    flush()
    return nodes
}

private data class MarkdownPalette(
    val primaryText: Color,
    val bodyText: Color,
    val mutedText: Color,
    val brandInk: Color,
    val brandAccent: Color,
    val codeBg: Color,
)

private fun AnnotatedString.Builder.appendInlineNodes(
    nodes: List<InlineNode>,
    palette: MarkdownPalette,
) {
    for (node in nodes) {
        when (node) {
            is InlineNode.Text -> append(node.text)
            is InlineNode.Bold -> withStyle(
                SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.primaryText)
            ) { appendInlineNodes(node.children, palette) }
            is InlineNode.Italic -> withStyle(
                SpanStyle(fontStyle = FontStyle.Italic)
            ) { appendInlineNodes(node.children, palette) }
            is InlineNode.BoldItalic -> withStyle(
                SpanStyle(fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic, color = palette.primaryText)
            ) { appendInlineNodes(node.children, palette) }
            is InlineNode.Strike -> withStyle(
                SpanStyle(textDecoration = TextDecoration.LineThrough, color = palette.mutedText)
            ) { appendInlineNodes(node.children, palette) }
            is InlineNode.Code -> withStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.brandInk,
                    background = palette.codeBg,
                )
            ) {
                append("\u2009${node.code}\u2009")
            }
            is InlineNode.Link -> {
                pushLink(
                    LinkAnnotation.Url(
                        url = node.url,
                        styles = TextLinkStyles(
                            style = SpanStyle(
                                color = palette.brandAccent,
                                fontWeight = FontWeight.Medium,
                                textDecoration = TextDecoration.Underline,
                            )
                        )
                    )
                )
                appendInlineNodes(node.children, palette)
                pop()
            }
        }
    }
}

@Composable
private fun rememberInlineAnnotated(text: String, palette: MarkdownPalette): AnnotatedString =
    remember(text, palette) {
        buildAnnotatedString {
            appendInlineNodes(parseInlineMarkdown(text), palette)
        }
    }

/**
 * 面向更新日志与说明卡片的 OpenUI 风格 Markdown 渲染组件。
 */
@Composable
internal fun ReleaseNotesMarkdown(
    markdown: String,
    version: String? = null,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown, version) { parseMarkdownBlocks(markdown, version) }
    val colors = cloud
    val palette = remember(colors) {
        MarkdownPalette(
            primaryText = colors.text,
            bodyText = colors.body,
            mutedText = colors.meta,
            brandInk = colors.brand.ink,
            brandAccent = colors.brand.accent,
            codeBg = colors.brand.accent.copy(alpha = 0.11f),
        )
    }
    val bodyStyle: TextStyle = CloudType.metadata.copy(lineHeight = 20.sp)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val topGap = if (index == 0) 0.dp else 4.dp
                    val style = when {
                        block.level <= 2 -> CloudType.listTitle.copy(fontWeight = FontWeight.SemiBold)
                        else -> CloudType.filter.copy(fontWeight = FontWeight.SemiBold)
                    }
                    val color = if (block.level <= 2) colors.text else colors.brand.ink
                    Text(
                        text = rememberInlineAnnotated(block.text, palette),
                        style = style,
                        color = color,
                        modifier = Modifier.padding(top = topGap),
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = rememberInlineAnnotated(block.text, palette),
                        style = bodyStyle,
                        color = colors.body,
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    val startPad = (block.level * 14).dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = startPad),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 7.dp, end = 8.dp)
                                .size(if (block.level == 0) 5.dp else 4.5.dp)
                                .then(
                                    if (block.level == 0) {
                                        Modifier.background(colors.brand.accent, CircleShape)
                                    } else {
                                        Modifier.border(1.2.dp, colors.brand.ink.copy(alpha = 0.65f), CircleShape)
                                    }
                                )
                        )
                        Text(
                            text = rememberInlineAnnotated(block.text, palette),
                            style = bodyStyle,
                            color = colors.body,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.OrderedItem -> {
                    val startPad = (block.level * 14).dp
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = startPad),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = "${block.number}.",
                            style = bodyStyle.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.brand.ink,
                            modifier = Modifier
                                .widthIn(min = 18.dp)
                                .padding(end = 6.dp),
                        )
                        Text(
                            text = rememberInlineAnnotated(block.text, palette),
                            style = bodyStyle,
                            color = colors.body,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.BlockQuote -> {
                    val barColor = colors.brand.accent.copy(alpha = 0.55f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawRect(barColor, Offset.Zero, Size(2.dp.toPx(), size.height))
                            }
                            .padding(start = 10.dp, top = 2.dp, bottom = 2.dp)
                    ) {
                        Text(
                            text = rememberInlineAnnotated(block.text, palette),
                            style = bodyStyle.copy(fontStyle = FontStyle.Italic),
                            color = colors.meta,
                        )
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CloudShape.tag)
                            .background(colors.surface.copy(alpha = 0.85f), CloudShape.tag)
                            .border(CloudSize.hairline, colors.cardBorder, CloudShape.tag)
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = CloudSpace.sm, vertical = 6.dp)
                    ) {
                        Text(
                            text = block.code,
                            style = CloudType.badge.copy(
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                            ),
                            color = colors.text,
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CloudShape.chip)
                            .background(colors.surface.copy(alpha = 0.7f), CloudShape.chip)
                            .border(CloudSize.hairline, colors.cardBorder, CloudShape.chip)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(colors.brand.accent.copy(alpha = 0.08f))
                                .padding(horizontal = CloudSpace.sm, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm),
                        ) {
                            block.headers.forEach { cell ->
                                Text(
                                    text = rememberInlineAnnotated(cell, palette),
                                    style = CloudType.badge.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.text,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        block.rows.forEach { row ->
                            Hairline()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = CloudSpace.sm, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(CloudSpace.sm),
                            ) {
                                row.forEach { cell ->
                                    Text(
                                        text = rememberInlineAnnotated(cell, palette),
                                        style = CloudType.badge,
                                        color = colors.body,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }

                MarkdownBlock.Divider -> {
                    Hairline(Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}
