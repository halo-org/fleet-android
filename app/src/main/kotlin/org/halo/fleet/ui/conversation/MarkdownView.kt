package org.halo.fleet.ui.conversation

import android.content.ClipData
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.halo.fleet.R

/** Draws parsed Markdown. Links open through the screen's [androidx.compose.ui.platform.LocalUriHandler]. */
@Composable
fun MarkdownBlocks(blocks: List<MarkdownBlock>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (block in blocks) MarkdownBlockView(block)
    }
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock) {
    when (block) {
        is MarkdownBlock.Paragraph -> MarkdownText(block.text, MaterialTheme.typography.bodyLarge)
        is MarkdownBlock.Heading -> MarkdownText(
            block.text,
            headingStyle(block.level),
            Modifier.padding(top = 4.dp).semantics { heading() },
        )
        is MarkdownBlock.Code -> CodeBlock(block.code)
        is MarkdownBlock.Quote -> {
            val bar = MaterialTheme.colorScheme.outlineVariant
            MarkdownBlocks(
                block.blocks,
                Modifier
                    .drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }
                    .padding(start = 15.dp),
            )
        }
        is MarkdownBlock.Items -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            block.items.forEachIndexed { index, item -> ListItemView(item, block.start?.let { "${it + index}." }) }
        }
        is MarkdownBlock.Table -> TableView(block)
        MarkdownBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
        // A tag that marks a part of a prompt is set apart from the prose it marks.
        is MarkdownBlock.Tag -> Text(
            block.text,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 0.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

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
        Box(Modifier.widthIn(min = 24.dp).padding(end = 6.dp), contentAlignment = Alignment.TopEnd) {
            when {
                item.checked != null -> Icon(
                    painterResource(if (item.checked) R.drawable.ic_check_box else R.drawable.ic_check_box_outline_blank),
                    contentDescription = stringResource(if (item.checked) R.string.task_done else R.string.task_not_done),
                    // Sized in sp, so the box grows with the text.
                    modifier = Modifier.padding(top = 2.dp).size(with(LocalDensity.current) { 20.sp.toDp() }),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text(number ?: "•", style = MaterialTheme.typography.bodyLarge)
            }
        }
        MarkdownBlocks(item.blocks, Modifier.weight(1f))
    }
}

@Composable
private fun MarkdownText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier) {
    Text(styled(text), modifier, style = style)
}

/** Adds the theme's colors to inline code and links, which parsing left as annotations. */
@Composable
private fun styled(text: AnnotatedString): AnnotatedString {
    val code = MaterialTheme.colorScheme.surfaceContainerHighest
    val link = MaterialTheme.colorScheme.primary
    return remember(text, code, link) { styled(text, code, link) }
}

private fun styled(text: AnnotatedString, code: Color, link: Color): AnnotatedString {
    val codes = text.getStringAnnotations(MarkdownTags.CODE, 0, text.length)
    val urls = text.getStringAnnotations(MarkdownTags.URL, 0, text.length)
    if (codes.isEmpty() && urls.isEmpty()) return text
    val linkStyles = TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        append(text)
        for (range in codes) addStyle(SpanStyle(background = code), range.start, range.end)
        for (range in urls) addLink(LinkAnnotation.Url(range.item, linkStyles), range.start, range.end)
    }
}

/** Code in a monospace font that scrolls sideways rather than wrapping, with **Copy code**. */
@Composable
private fun CodeBlock(code: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row {
            Text(
                code,
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 8.dp),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                softWrap = false,
            )
            CopyButton(code, stringResource(R.string.copy_code))
        }
    }
}

/** A table whose columns line up, scrolling sideways when it is wider than the message. */
@Composable
private fun TableView(table: MarkdownBlock.Table) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val header = MaterialTheme.colorScheme.surfaceContainer
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Layout(
            content = {
                for (row in table.rows) {
                    for (column in 0 until table.columns) {
                        val cell = row.getOrNull(column)
                        Box(
                            Modifier
                                .drawBehind { if (cell?.header == true) drawRect(header) }
                                .border(0.5.dp, line)
                                .padding(horizontal = 10.dp, vertical = 6.dp),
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

/** Copies [text], then shows a check and says “Copied” for 1.5 s. */
@Composable
fun CopyButton(text: String, label: String, modifier: Modifier = Modifier) {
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
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, text)))
                    copied = true
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    unavailable = true
                }
            }
        },
        modifier = modifier,
    ) {
        Icon(
            painterResource(if (copied) R.drawable.ic_check else R.drawable.ic_content_copy),
            contentDescription = description,
            modifier = Modifier.size(20.dp),
        )
    }
}

private val MAX_CELL_WIDTH = 280.dp
private const val COPIED_MILLIS = 1_500L
