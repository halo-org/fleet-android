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
}

/** Annotation tags in [MarkdownBlock] text, styled when drawn since they take theme colors. */
object MarkdownTags {
    const val CODE = "code"
    const val URL = "url"
}

/** Parses [text] as CommonMark with GitHub's tables, strikethrough, autolinks and task lists. */
fun parseMarkdown(text: String): List<MarkdownBlock> = blocks(parser.parse(text))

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

private fun blocks(parent: Node): List<MarkdownBlock> = parent.children().mapNotNull(::block)

private fun block(node: Node): MarkdownBlock? = when (node) {
    is Paragraph -> MarkdownBlock.Paragraph(inline(node)).takeIf { it.text.isNotEmpty() }
    is Heading -> MarkdownBlock.Heading(node.level, inline(node))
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

private fun items(list: Node): List<MarkdownBlock.Item> = list.children().filterIsInstance<ListItem>().map { item ->
    val marker = item.firstChild as? TaskListItemMarker
    MarkdownBlock.Item(marker?.isChecked, blocks(item))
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

private fun TableCell.Alignment?.toAlignment(): MarkdownBlock.Alignment = when (this) {
    TableCell.Alignment.CENTER -> MarkdownBlock.Alignment.Center
    TableCell.Alignment.RIGHT -> MarkdownBlock.Alignment.End
    else -> MarkdownBlock.Alignment.Start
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
            is Image -> Unit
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

/** Whether a link may leave the app: only web pages and email addresses. */
fun isOpenable(url: String): Boolean {
    val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "http" || scheme == "https" || scheme == "mailto"
}

private fun Node.children(): List<Node> = generateSequence(firstChild) { it.next }.toList()
