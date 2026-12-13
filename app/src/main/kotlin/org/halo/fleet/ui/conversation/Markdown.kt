package org.halo.fleet.ui.conversation

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import kotlin.math.min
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
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.halo.fleet.api.blobReference

/**
 * Markdown as blocks the chat draws natively. Model output is untrusted: raw
 * HTML stays literal text. Only Fleet blobs can show images. Only web
 * pages and email addresses can open outside Fleet.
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
    const val BLOB = "blob"
    const val IMAGE = "image"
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
fun parseMarkdown(text: String, literal: Boolean = false): List<MarkdownBlock> {
    val source = if (literal) literalSource(text) else text
    return Reader(literal, source).blocks(parser.parse(source))
}

private val parser: Parser = Parser.builder()
    .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
    .extensions(
        listOf(
            TablesExtension.create(),
            StrikethroughExtension.create(),
            AutolinkExtension.create(),
            TaskListItemsExtension.create(),
        ),
    )
    .build()

private class Reader(private val literal: Boolean, private val source: String) {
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

    private fun AnnotatedString.Builder.appendInline(parent: Node, onBlockedImage: ((Int, Int) -> Unit)? = null) {
        fun styled(style: SpanStyle, node: Node) {
            pushStyle(style)
            appendInline(node, onBlockedImage)
            pop()
        }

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
                is Link -> appendLink(node)
                is Image -> if (literal) {
                    append("![")
                    appendInline(node)
                    append("](${node.destination})")
                } else {
                    val id = blobReference(node.destination)
                    val alt = altText(node)
                    if (id == null || node.parent is Link) {
                        val start = length
                        append(alt)
                        if (id == null && length > start) onBlockedImage?.invoke(start, length)
                    } else {
                        pushStringAnnotation(MarkdownTags.IMAGE, id)
                        append(alt.ifBlank { "\uFFFC" })
                        pop()
                    }
                }
                is HtmlInline -> append(node.literal)
                is SoftLineBreak -> append(' ')
                is HardLineBreak -> append('\n')
                else -> appendInline(node, onBlockedImage)
            }
        }
    }

    private fun AnnotatedString.Builder.appendLink(node: Link) {
        // The autolink extension also makes Link nodes for bare Fleet URIs.
        val explicit = node.sourceSpans.firstOrNull()?.let { source.getOrNull(it.inputIndex) == '[' } == true
        val id = if (!literal && explicit) blobReference(node.destination) else null
        val tag = when {
            id != null -> MarkdownTags.BLOB
            isOpenable(node.destination) -> MarkdownTags.URL
            else -> return appendInline(node)
        }
        // Link the surrounding label, never a blocked image's fallback text.
        var start = length
        fun linkTo(end: Int) {
            if (start < end) addStringAnnotation(tag, id ?: node.destination, start, end)
        }
        appendInline(node) { before, after ->
            linkTo(before)
            start = after
        }
        linkTo(length)
    }

    private fun altText(image: Image): String = buildString {
        val pending = ArrayDeque<Node>()
        pending.add(image)
        while (pending.isNotEmpty()) {
            when (val node = pending.removeLast()) {
                is Text -> append(node.literal)
                is Code -> append(node.literal)
                is HtmlInline -> append(node.literal)
                is SoftLineBreak -> append(' ')
                is HardLineBreak -> append('\n')
                else -> pending.addAll(node.children().asReversed())
            }
        }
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

/**
 * [text] still streaming, written so that what it has so far reads as it
 * will once the rest arrives and nothing at its end flickers as it is
 * written. Marks left open are closed, a link still being written shows as
 * its text, a table shows from its header row, and a last line of marks
 * alone waits for the words after them. Code being written stays as it is.
 */
fun streamingMarkdown(text: String): String {
    val lines = text.split('\n').toMutableList()
    val last = lines.last()
    val fenced = openFence(lines.subList(0, lines.lastIndex))
    if (fenced != null) {
        // Hide only a fence half written to close the code.
        val marker = last.trim().trimStart('>', ' ')
        if (marker.isEmpty() || marker.length >= fenced.length || marker.any { it != fenced[0] }) return text
        lines.removeAt(lines.lastIndex)
    } else if (last.startsWith("    ") || last.startsWith('\t')) {
        return text
    } else if (fence.matches(last.removePrefix(blockPrefix(last)))) {
        lines.removeAt(lines.lastIndex)
    } else {
        closeInline(lines)
        if (!completeTable(lines) && bareLine.matches(lines.last())) lines.removeAt(lines.lastIndex)
    }
    return lines.joinToString("\n")
}

/** The marker of the code fence [lines] leave open, if any. */
private fun openFence(lines: List<String>): String? {
    var open: String? = null
    for (line in lines) {
        if ("```" !in line && "~~~" !in line) continue
        val content = line.removePrefix(blockPrefix(line))
        val marker = fence.matchEntire(content)?.groupValues?.get(1) ?: continue
        open = when {
            open == null -> marker
            marker[0] == open[0] && marker.length >= open.length && content.trimEnd() == marker -> null
            else -> open
        }
    }
    return open
}

/**
 * Makes the rows at the end of [lines] a table already, if they start one:
 * a header row alone gets the delimiter row it awaits, and a delimiter row
 * still being written is completed. A row of nothing but a pipe waits.
 */
private fun completeTable(lines: MutableList<String>): Boolean {
    val end = if (lines.size > 1 && lines.last().isEmpty()) lines.lastIndex - 1 else lines.lastIndex
    var start = end
    while (start > 0 && tableRow.matches(lines[start - 1])) start--
    if (!tableRow.matches(lines[end])) return false
    val columns = cells(lines[start]).size
    if (columns == 0) return false
    val indent = lines[start].takeWhile { it == ' ' }
    if (start == end) {
        if (end < lines.lastIndex) lines.removeAt(lines.lastIndex)
        lines += List(columns) { "---" }.joinToString(" | ", "$indent| ", " |")
        return true
    }
    val delimiter = cells(lines[start + 1])
    if (start + 1 == lines.lastIndex) {
        if (!partialDelimiterRow.matches(lines.last()) || delimiter.size > columns) return false
        lines[lines.lastIndex] = List(columns) { delimiter.getOrNull(it)?.trim()?.takeIf(delimiterCell::matches) ?: "---" }
            .joinToString(" | ", "$indent| ", " |")
        return true
    }
    if (delimiter.size != columns || !delimiter.all { delimiterCell.matches(it.trim()) }) return false
    if (cells(lines.last()).isEmpty() && tableRow.matches(lines.last())) lines.removeAt(lines.lastIndex)
    return true
}

/** The cells of a table [row], between its pipes. */
private fun cells(row: String): List<String> {
    var cells = row.trim().removePrefix("|")
    if (cells.endsWith("|") && !cells.endsWith("\\|")) cells = cells.dropLast(1)
    return if (cells.isBlank()) emptyList() else cells.split(cellPipe)
}

/** Close spans across soft line breaks, but not across blocks or rows of a table. */
private fun closeInline(lines: MutableList<String>) {
    var start = lines.lastIndex
    val last = lines.last().trimEnd()
    lines[start] = last
    if (last.isEmpty()) return
    if (blockPrefix(last).isEmpty() && !last.startsWith('|')) {
        while (start > 0) {
            val before = lines[start - 1]
            if (before.isBlank() || blockPrefix(before).isNotEmpty() || before.startsWith('|') || fence.matches(before)) break
            start--
        }
    }
    val paragraph = if (start == lines.lastIndex) last else lines.subList(start, lines.size).joinToString("\n")
    if (paragraph.none { it in "[*~`" }) return
    val prefix = blockPrefix(paragraph)
    val closed = closeMarks(unlinked(paragraph.substring(prefix.length)))
    lines.subList(start, lines.size).clear()
    lines += (prefix + closed).split('\n')
}

private fun blockPrefix(line: String): String = blockStart.find(line)?.value.orEmpty()

/**
 * [text] with a link still being written as its text alone: its address,
 * if it has begun, and its brackets, which might yet become a link, are
 * left out. Code spans keep their brackets.
 */
private fun unlinked(text: String): String {
    if ('[' !in text) return text
    val out = StringBuilder(text.length)
    val open = ArrayList<Int>()
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c == '\\' -> {
                out.append(text, i, min(i + 2, text.length))
                i += 2
                continue
            }
            c == '`' -> {
                val length = runLength(text, i)
                val close = closingRun(text, i + length, length)
                val next = if (close < 0) text.length else close + length
                out.append(text, i, next)
                i = next
                continue
            }
            c == '[' && text.getOrNull(i - 1)?.isLetterOrDigit() != true -> open += out.length
            c == ']' && open.isNotEmpty() -> {
                val address = if (text.startsWith("(", i + 1)) closingParenthesis(text, i + 2) else null
                when {
                    address == -1 || i + 1 == text.length -> {
                        break
                    }
                    address != null -> {
                        open.removeAt(open.lastIndex)
                        out.append(text, i, address + 1)
                        i = address + 1
                        continue
                    }
                    else -> open.removeAt(open.lastIndex)
                }
            }
        }
        out.append(c)
        i++
    }
    for (bracket in open.asReversed()) {
        if (bracket > 0 && out[bracket - 1] == '!') out.setLength(bracket - 1) else out.deleteAt(bracket)
    }
    return out.toString()
}

/** The index of the parenthesis that closes a link's address starting at [from], or -1 while it is unclosed. */
private fun closingParenthesis(text: String, from: Int): Int {
    var depth = 0
    var i = from
    while (i < text.length) {
        when (text[i]) {
            '\\' -> i++
            '(' -> depth++
            ')' -> if (depth == 0) return i else depth--
        }
        i++
    }
    return -1
}

/**
 * [text] with its open emphasis, strong emphasis, strikethrough and code
 * span closed at its end, innermost first. A mark with nothing after it yet
 * waits for what follows it.
 */
private fun closeMarks(text: String): String {
    val out = StringBuilder(text.trimEnd())
    val open = ArrayList<Mark>()
    var i = 0
    while (i < out.length) {
        val c = out[i]
        if (c == '\\') {
            i += 2
            continue
        }
        if (c != '*' && c != '~' && c != '`') {
            i++
            continue
        }
        val length = runLength(out, i)
        if (c == '`') {
            val close = closingRun(out, i + length, length)
            if (close < 0) {
                open += Mark(i, "`".repeat(length))
                break
            }
            i = close + length
            continue
        }
        val before = out.getOrNull(i - 1)
        val after = out.getOrNull(i + length)
        val halfClosed = length == 1 && open.lastOrNull()?.marks == "$c$c"
        if (after == null && (before == null || before.isWhitespace() || halfClosed)) {
            out.setLength(i)
            break
        }
        if (c == '~' && length != 2) {
            i += length
            continue
        }
        var left = length
        if (before != null && !before.isWhitespace()) {
            while (left > 0) {
                val top = open.lastOrNull()
                if (top == null || top.marks[0] != c || top.marks.length > left) break
                open.removeAt(open.lastIndex)
                left -= top.marks.length
            }
        }
        // An asterisk between letters or digits, as in 2*3, is taken to be text.
        val opens = after != null && !after.isWhitespace() && (length > 1 || before == null || !before.isLetterOrDigit())
        if (left > 0 && opens) open += Mark(i + length - left, c.toString().repeat(left))
        i += length
    }
    while (true) {
        out.setLength(out.trimEnd().length)
        val last = open.lastOrNull() ?: break
        if (last.start + last.marks.length < out.length) break
        out.setLength(last.start)
        open.removeAt(open.lastIndex)
    }
    return open.asReversed().joinToString("", out.toString()) { it.marks }
}

/** Marks that open at [start] in a line. */
private class Mark(val start: Int, val marks: String)

private fun runLength(text: CharSequence, start: Int): Int {
    var end = start
    while (end < text.length && text[end] == text[start]) end++
    return end - start
}

/** Where a run of exactly [length] backticks after [from] starts, closing a code span, or -1. */
private fun closingRun(text: CharSequence, from: Int, length: Int): Int {
    var i = from
    while (i < text.length) {
        if (text[i] != '`') {
            i++
            continue
        }
        val run = runLength(text, i)
        if (run == length) return i
        i += run
    }
    return -1
}

private val tableRow = Regex(" {0,3}\\|.*")
private val partialDelimiterRow = Regex(" {0,3}\\|[ \\t:|-]*")
private val delimiterCell = Regex(":?-+:?")
private val cellPipe = Regex("(?<!\\\\)\\|")
private val blockStart = Regex("^[ \\t]*(?:>[ \\t]*|(?:[-*+]|\\d{1,9}[.)]|#{1,6})[ \\t]+)*+(?:\\[[ xX]][ \\t]+)?")

/** A line of marks alone, such as `-` under a paragraph, which would make it a heading until words follow. */
private val bareLine = Regex("[-*+>#=_~`|: \\t]+|[ \\t]*\\d{1,9}[.)]")

/** Whether a link may leave the app: only web pages and email addresses. */
fun isOpenable(url: String): Boolean {
    val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "http" || scheme == "https" || scheme == "mailto"
}

private fun Node.children(): List<Node> = generateSequence(firstChild) { it.next }.toList()
