package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Document
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

/**
 * Markdown as blocks the chat draws natively. Model output is untrusted: raw
 * HTML stays literal text, images are dropped as Fleet Web's sanitizer drops
 * them, and only `http`, `https` and `mailto` links become links.
 */
@Immutable
sealed interface MarkdownBlock {
    data class Paragraph(val text: AnnotatedString) : MarkdownBlock

    data class Heading(val level: Int, val text: AnnotatedString) : MarkdownBlock

    data class Code(val code: String, val language: String?) : MarkdownBlock

    data class Quote(val blocks: List<MarkdownBlock>) : MarkdownBlock

    /** A list numbered from [start], or bulleted when [start] is null. */
    data class Items(val start: Int?, val items: List<Item>) : MarkdownBlock

    /** A list item, with a check box when [checked] is not null. */
    @Immutable
    data class Item(val checked: Boolean?, val blocks: List<MarkdownBlock>)

    data class Table(val columns: Int, val rows: List<List<Cell>>) : MarkdownBlock

    @Immutable
    data class Cell(val text: AnnotatedString, val header: Boolean, val alignment: Alignment)

    enum class Alignment { Start, Center, End }

    data object Rule : MarkdownBlock

    /** A tag on a line of its own in a prompt, such as `<instructions>`, which marks a part of it. */
    data class Tag(val text: String) : MarkdownBlock
}

/** Annotation tags in [MarkdownBlock] text, styled when drawn since they take theme colors. */
object MarkdownTags {
    const val CODE = "code"
    const val URL = "url"
}

/**
 * Parses [text] as CommonMark with GitHub's tables, strikethrough, autolinks
 * and task lists.
 *
 * With [literal], it reads text a model is given, such as a system prompt, as
 * its author wrote it. Prompts mark their parts with tags of their own, such
 * as `<instructions>`, so tags stay text, a tag on a line of its own stands
 * apart from the paragraphs around it, Markdown between tags still reads as
 * Markdown, and a checkbox or an image keeps its marks. Headings rank two
 * below their place, under the heading of the section they are shown in.
 */
fun parseMarkdown(text: String, literal: Boolean = false): List<MarkdownBlock> =
    Reader(literal).blocks(parser.parse(if (literal) literalSource(text) else text))

private val parser: Parser = Parser.builder()
    .extensions(
        listOf(
            TablesExtension.create(),
            StrikethroughExtension.create(),
            AutolinkExtension.create(),
            TaskListItemsExtension.create(),
        ),
    )
    .build()

private class Reader(private val literal: Boolean) {
    fun blocks(parent: Node): List<MarkdownBlock> = parent.children().mapNotNull(::block)

    private fun block(node: Node): MarkdownBlock? = when (node) {
        is Paragraph -> paragraph(node)
        is Heading -> MarkdownBlock.Heading(if (literal) minOf(node.level + 2, 6) else node.level, inline(node))
        is FencedCodeBlock -> MarkdownBlock.Code(node.literal.removeSuffix("\n"), node.info?.takeIf(String::isNotBlank))
        is IndentedCodeBlock -> MarkdownBlock.Code(node.literal.removeSuffix("\n"), null)
        is HtmlBlock -> MarkdownBlock.Paragraph(AnnotatedString(node.literal.removeSuffix("\n")))
        is BlockQuote -> MarkdownBlock.Quote(blocks(node))
        is BulletList -> MarkdownBlock.Items(null, items(node))
        is OrderedList -> MarkdownBlock.Items(node.markerStartNumber ?: 1, items(node))
        is TableBlock -> table(node)
        is ThematicBreak -> MarkdownBlock.Rule
        else -> null
    }

    private fun paragraph(node: Paragraph): MarkdownBlock? {
        val text = inline(node)
        if (text.isEmpty()) return null
        // A paragraph of a tag alone was a line of its own, set apart by literalSource.
        if (literal && node.parent is Document && tagLine.matches(text.text)) return MarkdownBlock.Tag(text.text)
        return MarkdownBlock.Paragraph(text)
    }

    private fun items(list: Node): List<MarkdownBlock.Item> = list.children().filterIsInstance<ListItem>().map { item ->
        val marker = item.firstChild as? TaskListItemMarker
        if (literal && marker != null) {
            // The box stays as written, before the item's first line.
            val blocks = blocks(item)
            val first = blocks.firstOrNull() as? MarkdownBlock.Paragraph
            val box = if (marker.isChecked) "[x] " else "[ ] "
            val marked = if (first != null) {
                listOf(MarkdownBlock.Paragraph(AnnotatedString(box) + first.text)) + blocks.drop(1)
            } else {
                listOf(MarkdownBlock.Paragraph(AnnotatedString(box.trim()))) + blocks
            }
            MarkdownBlock.Item(null, marked)
        } else {
            MarkdownBlock.Item(marker?.isChecked, blocks(item))
        }
    }

    private fun table(table: TableBlock): MarkdownBlock.Table {
        val rows = table.children().flatMap { section ->
            section.children().filterIsInstance<TableRow>().map { row ->
                row.children().filterIsInstance<TableCell>().map { cell ->
                    MarkdownBlock.Cell(inline(cell), header = section is TableHead, alignment = cell.alignment.toAlignment())
                }
            }
        }
        return MarkdownBlock.Table(rows.maxOfOrNull { it.size } ?: 0, rows)
    }

    private fun inline(parent: Node): AnnotatedString = AnnotatedString.Builder().apply { appendInline(parent) }.toAnnotatedString()

    private fun AnnotatedString.Builder.appendInline(parent: Node) {
        for (node in parent.children()) {
            when (node) {
                is Text -> append(node.literal)
                is Code -> {
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace))
                    pushStringAnnotation(MarkdownTags.CODE, "")
                    append(node.literal)
                    pop()
                    pop()
                }
                is Emphasis -> styled(SpanStyle(fontStyle = FontStyle.Italic), node)
                is StrongEmphasis -> styled(SpanStyle(fontWeight = FontWeight.Bold), node)
                is Strikethrough -> styled(SpanStyle(textDecoration = TextDecoration.LineThrough), node)
                is Link -> if (isOpenable(node.destination)) {
                    pushStringAnnotation(MarkdownTags.URL, node.destination)
                    appendInline(node)
                    pop()
                } else {
                    appendInline(node)
                }
                // Fleet Web's sanitizer removes images, so model output cannot load anything by itself.
                // A prompt shows them as written.
                is Image -> if (literal) {
                    append("![")
                    appendInline(node)
                    append("](${node.destination})")
                }
                is HtmlInline -> append(node.literal)
                is SoftLineBreak -> append(' ')
                is HardLineBreak -> append('\n')
                else -> appendInline(node)
            }
        }
    }

    private fun AnnotatedString.Builder.styled(style: SpanStyle, node: Node) {
        pushStyle(style)
        appendInline(node)
        pop()
    }
}

private fun TableCell.Alignment?.toAlignment(): MarkdownBlock.Alignment = when (this) {
    TableCell.Alignment.CENTER -> MarkdownBlock.Alignment.Center
    TableCell.Alignment.RIGHT -> MarkdownBlock.Alignment.End
    else -> MarkdownBlock.Alignment.Start
}

// An autolink is a URL or an email address in angle brackets. Anything else in them is a tag.
private val autolink =
    Regex("<(?:[a-zA-Z][a-zA-Z0-9+.-]{1,31}://[^\\s<>]*|mailto:[^\\s<>]+|[\\w.!#$%&'*+/=?^`{|}~-]+@[\\w-]+(?:\\.[\\w-]+)+)>.*")
private val tagLine = Regex("</?[A-Za-z][\\w:.-]*(?:[ \\t][^<>\\n]*)?/?>")
private val tagLineSource = Regex(" {0,3}(</?[A-Za-z][\\w:.-]*(?:[ \\t][^<>\\n]*)?/?>)[ \\t]*")
private val fence = Regex("\\s*(`{3,}|~{3,}).*")

/**
 * [text] made ready for a literal reading. Outside code blocks, a line that
 * starts with a tag has it escaped, so CommonMark cannot start an HTML block
 * there and hide the Markdown inside it, and a line holding only a tag gets
 * blank lines around it, so it stands as a paragraph of its own.
 */
private fun literalSource(text: String): String {
    val lines = text.split('\n')
    val out = StringBuilder(text.length + 16)
    var open: String? = null
    for (line in lines) {
        val marker = fence.matchEntire(line)?.groupValues?.get(1)
        when {
            open != null -> {
                if (marker != null && marker[0] == open[0] && marker.length >= open.length && line.trim() == marker) open = null
                out.append(line).append('\n')
            }
            marker != null -> {
                open = marker
                out.append(line).append('\n')
            }
            else -> {
                val start = line.length - line.trimStart(' ').length
                val opensTag = start <= 3 && line.startsWith("<", start) && !autolink.matches(line.substring(start))
                val escaped = if (opensTag) line.substring(0, start) + "\\" + line.substring(start) else line
                if (opensTag && tagLineSource.matches(line)) out.append('\n').append(escaped).append("\n\n") else out.append(escaped).append('\n')
            }
        }
    }
    return out.removeSuffix("\n").toString()
}

/** Whether a link may leave the app: only web pages and email addresses. */
fun isOpenable(url: String): Boolean {
    val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "http" || scheme == "https" || scheme == "mailto"
}

private fun Node.children(): List<Node> = generateSequence(firstChild) { it.next }.toList()
