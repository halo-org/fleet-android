package org.halo.fleet.ui.conversation

import android.content.ClipData
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.halo.fleet.R

/** Draws parsed Markdown. Links open through the screen's [androidx.compose.ui.platform.LocalUriHandler]. */
@Composable
fun MarkdownBlocks(blocks: List<MarkdownBlock>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (block in blocks) MarkdownBlockView(block)
    }
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock) {
    when (block) {
        is MarkdownBlock.Paragraph -> MarkdownText(block.text, bodyStyle())
        is MarkdownBlock.Heading -> MarkdownText(
            block.text,
            headingStyle(block.level),
            Modifier.padding(top = 8.dp).semantics { heading() },
        )
        is MarkdownBlock.Code -> CodeBlock(block.code, block.language)
        is MarkdownBlock.Quote -> {
            val bar = MaterialTheme.colorScheme.primary
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                MarkdownBlocks(
                    block.blocks,
                    Modifier
                        .drawBehind {
                            val width = QUOTE_BAR.toPx()
                            drawRoundRect(bar, size = Size(width, size.height), cornerRadius = CornerRadius(width / 2))
                        }
                        .padding(start = 16.dp),
                )
            }
        }
        is MarkdownBlock.Items -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            block.items.forEachIndexed { index, item -> ListItemView(item, block.start?.let { "${it + index}." }) }
        }
        is MarkdownBlock.Table -> TableView(block)
        MarkdownBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
        // A tag that marks a part of a prompt is set apart from the prose it marks.
        is MarkdownBlock.Tag -> Text(
            block.text,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 0.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Prose, with room between its lines for reading at length. */
@Composable
private fun bodyStyle(): TextStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp)

@Composable
private fun headingStyle(level: Int): TextStyle = when (level) {
    1 -> MaterialTheme.typography.headlineSmall
    2 -> MaterialTheme.typography.titleLarge
    3 -> MaterialTheme.typography.titleMedium
    else -> MaterialTheme.typography.titleSmall
}

@Composable
private fun ListItemView(item: MarkdownBlock.Item, number: String?) {
    Row {
        Box(Modifier.widthIn(min = 24.dp).padding(end = 8.dp), contentAlignment = Alignment.TopEnd) {
            when {
                item.checked != null -> Icon(
                    painterResource(if (item.checked) R.drawable.ic_check_box else R.drawable.ic_check_box_outline_blank),
                    contentDescription = stringResource(if (item.checked) R.string.task_done else R.string.task_not_done),
                    // Sized in sp, so the box grows with the text.
                    modifier = Modifier.padding(top = 3.dp).size(with(LocalDensity.current) { 20.sp.toDp() }),
                    tint = if (item.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text(number ?: "•", style = bodyStyle(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        MarkdownBlocks(item.blocks, Modifier.weight(1f))
    }
}

/** Text with its links, and its inline code on small rounded chips drawn behind it. */
@Composable
private fun MarkdownText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier) {
    val styled = styled(text)
    val codes = remember(text) { text.getStringAnnotations(MarkdownTags.CODE, 0, text.length).map { it.start until it.end } }
    if (codes.isEmpty()) {
        Text(styled, modifier, style = style)
        return
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val chip = MaterialTheme.colorScheme.surfaceContainerHighest
    Text(
        styled,
        modifier.drawBehind { layout?.let { drawCodeChips(it, codes, chip) } },
        style = style,
        onTextLayout = { layout = it },
    )
}

/** A rounded chip behind each line of each range, a little wider than its glyphs. */
private fun DrawScope.drawCodeChips(layout: TextLayoutResult, ranges: List<IntRange>, color: Color) {
    val outset = 3.dp.toPx()
    val inset = 1.dp.toPx()
    val radius = CornerRadius(6.dp.toPx())
    val length = layout.layoutInput.text.length
    for (range in ranges) {
        if (range.isEmpty() || range.last >= length) continue
        for (line in layout.getLineForOffset(range.first)..layout.getLineForOffset(range.last)) {
            val start = max(range.first, layout.getLineStart(line))
            val end = min(range.last + 1, layout.getLineEnd(line, visibleEnd = true))
            if (end <= start) continue
            val left = layout.getHorizontalPosition(start, usePrimaryDirection = true)
            val right = layout.getHorizontalPosition(end, usePrimaryDirection = true).let { if (end == layout.getLineEnd(line, true)) layout.getLineRight(line) else it }
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            drawRoundRect(
                color,
                topLeft = Offset(min(left, right) - outset, top + inset),
                size = Size(abs(right - left) + outset * 2, bottom - top - inset * 2),
                cornerRadius = radius,
            )
        }
    }
}

/** Adds the theme's color to links, which parsing left as annotations. */
@Composable
private fun styled(text: AnnotatedString): AnnotatedString {
    val link = MaterialTheme.colorScheme.primary
    return remember(text, link) { styled(text, link) }
}

private fun styled(text: AnnotatedString, link: Color): AnnotatedString {
    val urls = text.getStringAnnotations(MarkdownTags.URL, 0, text.length)
    if (urls.isEmpty()) return text
    val linkStyles = TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        append(text)
        for (range in urls) addLink(LinkAnnotation.Url(range.item, linkStyles), range.start, range.end)
    }
}

/**
 * Code in a monospace font that scrolls sideways rather than wrapping, under
 * a small header with its language, if given, and **Copy code**.
 */
@Composable
private fun CodeBlock(code: String, language: String?) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    language.orEmpty(),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CopyButton({ code }, stringResource(R.string.copy_code))
            }
            Text(
                code,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, lineHeight = 20.sp),
                softWrap = false,
            )
        }
    }
}

/**
 * A table in a rounded container whose columns line up, with a line between
 * rows. It scrolls sideways inside the container when wider than the message.
 */
@Composable
private fun TableView(table: MarkdownBlock.Table) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val header = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, line),
    ) {
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Layout(
                content = {
                    table.rows.forEachIndexed { rowIndex, row ->
                        val divided = rowIndex < table.rows.lastIndex
                        for (column in 0 until table.columns) {
                            val cell = row.getOrNull(column)
                            val headerCell = row.any { it.header }
                            Box(
                                Modifier
                                    .drawBehind {
                                        if (headerCell) drawRect(header)
                                        if (divided) {
                                            val stroke = 1.dp.toPx()
                                            drawLine(line, Offset(0f, size.height - stroke / 2), Offset(size.width, size.height - stroke / 2), stroke)
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                if (cell != null) {
                                    MarkdownText(
                                        cell.text,
                                        MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = if (cell.header) FontWeight.SemiBold else null,
                                            textAlign = when (cell.alignment) {
                                                MarkdownBlock.Alignment.Start -> TextAlign.Start
                                                MarkdownBlock.Alignment.Center -> TextAlign.Center
                                                MarkdownBlock.Alignment.End -> TextAlign.End
                                            },
                                        ),
                                        Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                },
            ) { cells, _ ->
                val columns = table.columns
                val rows = table.rows.size
                val widest = MAX_CELL_WIDTH.roundToPx()
                val widths = IntArray(columns) { column ->
                    (0 until rows).maxOf { row -> cells[row * columns + column].maxIntrinsicWidth(Constraints.Infinity) }
                        .coerceAtMost(widest)
                }
                val heights = IntArray(rows) { row ->
                    (0 until columns).maxOf { column -> cells[row * columns + column].maxIntrinsicHeight(widths[column]) }
                }
                val placed = cells.mapIndexed { index, cell ->
                    cell.measure(Constraints.fixed(widths[index % columns], heights[index / columns]))
                }
                layout(widths.sum(), heights.sum()) {
                    var y = 0
                    for (row in 0 until rows) {
                        var x = 0
                        for (column in 0 until columns) {
                            placed[row * columns + column].place(x, y)
                            x += widths[column]
                        }
                        y += heights[row]
                    }
                }
            }
        }
    }
}

/** Copies [text], made only when pressed, then shows a check and says “Copied” for 1.5 s. */
@Composable
fun CopyButton(text: () -> String, label: String, modifier: Modifier = Modifier, iconSize: Dp = CopyIconSize) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    var unavailable by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_MILLIS)
            copied = false
        }
    }
    val description = when {
        copied -> stringResource(R.string.copied)
        unavailable -> stringResource(R.string.copy_unavailable)
        else -> label
    }
    IconButton(
        onClick = {
            scope.launch {
                try {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text())))
                    copied = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    unavailable = true
                }
            }
        },
        modifier = modifier,
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        Crossfade(copied, animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(), label = "copied") { done ->
            Icon(
                painterResource(if (done) R.drawable.ic_check else R.drawable.ic_content_copy),
                contentDescription = description,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** A quiet action's glyph, small beside text. */
val CopyIconSize = 18.dp

/** How far a [CopyButton]'s glyph sits in from its edges, to line it up with text. */
val CopyGlyphInset = (48.dp - CopyIconSize) / 2

private val MAX_CELL_WIDTH = 280.dp
private val QUOTE_BAR = 4.dp
private const val COPIED_MILLIS = 1_500L
