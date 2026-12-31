package org.halo.fleet.ui.conversation

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.withSaveLayer
import androidx.compose.ui.layout.Layout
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.halo.fleet.R

/**
 * Draws parsed Markdown. Links open through the screen's
 * [androidx.compose.ui.platform.LocalUriHandler]. Markdown first shown
 * [streaming] fades in the text and blocks it gains while it shows.
 */
@Composable
fun MarkdownBlocks(blocks: List<MarkdownBlock>, modifier: Modifier = Modifier, streaming: Boolean = false) {
    val stream = remember { if (streaming) Stream() else null }
    CompositionLocalProvider(LocalStream provides stream) {
        BlockColumn(blocks, inItem = false, depth = 0, modifier)
    }
    if (stream != null) SideEffect { stream.shown = true }
}

/** Markdown that streams in, and whether it has shown yet, after which what it gains fades in. */
private class Stream {
    var shown = false
}

private val LocalStream = staticCompositionLocalOf<Stream?> { null }

/** [blocks] spaced by [MarkdownRhythm], with nothing above the first or below the last. */
@Composable
private fun BlockColumn(blocks: List<MarkdownBlock>, inItem: Boolean, depth: Int, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    Column(modifier) {
        blocks.forEachIndexed { index, block ->
            val space = MarkdownRhythm.between(blocks.getOrNull(index - 1), block, inItem)
            MarkdownBlockView(block, depth, if (space.value > 0f) Modifier.padding(top = with(density) { space.toDp() }) else Modifier)
        }
    }
}

/**
 * The one spacing scale for rendered Markdown: paragraphs a line's gap
 * apart, headings closer to what they head than to what came before, list
 * items close together, and blocks with their own shape a little further
 * from their neighbours. It is in sp, so it grows with the text.
 */
internal object MarkdownRhythm {
    val Paragraph = 12.sp
    val Block = 16.sp
    val Item = 6.sp
    val BelowHeading = 8.sp

    fun aboveHeading(level: Int): TextUnit = when (level) {
        1 -> 24.sp
        2 -> 20.sp
        else -> 16.sp
    }

    /** The space above [block] after [previous], or none when it comes first. */
    fun between(previous: MarkdownBlock?, block: MarkdownBlock, inItem: Boolean): TextUnit = when {
        previous == null -> 0.sp
        block is MarkdownBlock.Heading -> aboveHeading(block.level)
        previous is MarkdownBlock.Heading -> BelowHeading
        inItem -> Item
        block.standsApart || previous.standsApart -> Block
        else -> Paragraph
    }

    private val MarkdownBlock.standsApart: Boolean
        get() = this is MarkdownBlock.Code || this is MarkdownBlock.Table || this is MarkdownBlock.Quote || this == MarkdownBlock.Rule
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock, depth: Int, modifier: Modifier) {
    when (block) {
        is MarkdownBlock.Paragraph -> MarkdownText(block.text, bodyStyle(), modifier)
        is MarkdownBlock.Heading -> MarkdownText(block.text, headingStyle(block.level), modifier.semantics { heading() })
        is MarkdownBlock.Code -> CodeBlock(block.code, block.language, modifier.appearing())
        is MarkdownBlock.Quote -> {
            val bar = MaterialTheme.colorScheme.outlineVariant
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                BlockColumn(
                    block.blocks,
                    inItem = false,
                    depth = depth,
                    modifier = modifier
                        .appearing()
                        .drawBehind {
                            val width = QUOTE_BAR.toPx()
                            drawRoundRect(bar, size = Size(width, size.height), cornerRadius = CornerRadius(width / 2))
                        }
                        .padding(start = 16.dp),
                )
            }
        }
        is MarkdownBlock.Items -> ItemList(block, depth, modifier)
        is MarkdownBlock.Table -> TableView(block, modifier.appearing())
        MarkdownBlock.Rule -> HorizontalDivider(modifier.appearing(), color = MaterialTheme.colorScheme.outlineVariant)
        // A tag that marks a part of a prompt is set apart from the prose it marks.
        is MarkdownBlock.Tag -> Text(
            block.text,
            modifier,
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace, letterSpacing = 0.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Prose, at one and a half times its size between lines for reading at length. */
@Composable
private fun bodyStyle(): TextStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp)

@Composable
private fun headingStyle(level: Int): TextStyle = when (level) {
    1 -> MaterialTheme.typography.headlineSmall
    2 -> MaterialTheme.typography.titleLarge
    3 -> MaterialTheme.typography.titleMedium
    else -> MaterialTheme.typography.titleSmall
}

/**
 * A list whose markers share one column as wide as its widest marker, so
 * the items' text lines up. Nested lists indent by that column, and their
 * bullets change shape with depth.
 */
@Composable
private fun ItemList(list: MarkdownBlock.Items, depth: Int, modifier: Modifier) {
    val style = bodyStyle()
    val markers = remember(list) { list.items.indices.map { index -> list.start?.let { "${it + index}." } } }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val tasks = list.items.any { it.checked != null }
    val widest = remember(markers, style, density, tasks) {
        with(density) {
            val text = markers.maxOf { measurer.measure(it ?: BULLETS[0], style).size.width }.toDp()
            if (tasks) maxOf(text, CHECK_BOX.toDp()) else text
        }
    }
    val column = maxOf(widest, MARKER_MIN_WIDTH) + MARKER_GAP
    val bullet = BULLETS[depth % BULLETS.size]
    Column(modifier) {
        list.items.forEachIndexed { index, item ->
            ListItemView(
                item,
                marker = markers[index] ?: bullet,
                column = column,
                depth = depth,
                modifier = (if (index > 0) Modifier.padding(top = with(density) { MarkdownRhythm.Item.toDp() }) else Modifier).appearing(),
            )
        }
    }
}

@Composable
private fun ListItemView(item: MarkdownBlock.Item, marker: String, column: Dp, depth: Int, modifier: Modifier) {
    Layout(modifier = modifier, content = {
        Box(Modifier.width(column).padding(end = MARKER_GAP), contentAlignment = Alignment.TopEnd) {
            when {
                item.checked != null -> Icon(
                    painterResource(if (item.checked) R.drawable.ic_check_box else R.drawable.ic_check_box_outline_blank),
                    contentDescription = stringResource(if (item.checked) R.string.task_done else R.string.task_not_done),
                    // Sized in sp, so the box grows with the text, and centred on the first line.
                    modifier = Modifier.padding(top = with(LocalDensity.current) { 2.sp.toDp() }).size(with(LocalDensity.current) { CHECK_BOX.toDp() }),
                    tint = if (item.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> Text(marker, style = bodyStyle(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        BlockColumn(item.blocks, inItem = true, depth = depth + 1, Modifier.fillMaxWidth())
    }) { children, constraints ->
        val marker = children[0].measure(constraints.copy(minWidth = 0))
        // Deep nesting or a long ordered marker can otherwise leave no space for the text.
        val below = constraints.maxWidth - marker.width < 96.dp.roundToPx()
        val indent = if (below) 0 else marker.width
        val body = children[1].measure(constraints.offset(horizontal = -indent))
        val top = if (below) marker.height else 0
        layout(constraints.maxWidth, maxOf(marker.height, top + body.height)) {
            marker.placeRelative(0, 0)
            body.placeRelative(indent, top)
        }
    }
}

/** The conversation's authenticated loader and viewer. No external URI handler sees a blob. */
@Immutable
internal class MarkdownImages(val images: BlobImages, val open: (OpenedGallery) -> Unit)

internal val LocalMarkdownImages = staticCompositionLocalOf<MarkdownImages?> { null }

@Composable
private fun MarkdownText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier) {
    val references = LocalMarkdownImages.current
    val images = remember(text) { text.getStringAnnotations(MarkdownTags.IMAGE, 0, text.length) }
    if (images.isEmpty()) {
        StyledText(text, style, modifier)
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var start = 0
        for (image in images) {
            val before = text.subSequence(start, image.start)
            if (before.isNotBlank()) StyledText(before, style)
            val alt = text.text.substring(image.start, image.end).takeUnless { it == "\uFFFC" }
            if (references == null) {
                Text(alt ?: stringResource(R.string.attached_image), style = style)
            } else LoneImage(
                image.item,
                references.images,
                MaterialTheme.shapes.large,
                onClick = { references.open(OpenedGallery(listOf(GalleryItem(image.item)), 0)) },
                alt = alt,
                maxWidth = 320.dp,
                maxHeight = 280.dp,
            )
            start = image.end
            while (start < text.length && text[start].isWhitespace()) start++
        }
        val after = text.subSequence(start, text.length)
        if (after.isNotBlank()) StyledText(after, style)
    }
}

/** Text with its links, and its inline code on small rounded chips drawn behind it. */
@Composable
private fun StyledText(text: AnnotatedString, style: TextStyle, modifier: Modifier = Modifier) {
    val styled = styled(text)
    val codes = remember(text) { text.getStringAnnotations(MarkdownTags.CODE, 0, text.length).map { it.start until it.end } }
    val reveal = rememberReveal(text.text)
    if (codes.isEmpty() && reveal == null) {
        Text(styled, modifier, style = style)
        return
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val chip = MaterialTheme.colorScheme.surfaceContainerHighest
    Text(
        styled,
        modifier
            .reveal(reveal) { layout }
            .drawBehind { layout?.let { drawCodeChips(it, codes, chip) } },
        style = style,
        onTextLayout = { layout = it },
    )
}

/**
 * Fades in a block that shows after the streaming Markdown it is part of
 * first showed, as [Reveal] fades in text.
 */
@Composable
private fun Modifier.appearing(): Modifier {
    val stream = LocalStream.current
    val alpha = remember { if (stream?.shown == true) Animatable(0f) else null } ?: return this
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(alpha) { alpha.animateTo(1f, spec) }
    return graphicsLayer { this.alpha = alpha.value }
}

/** The [Reveal] of [text] in streaming Markdown, or null when it does not stream. */
@Composable
private fun rememberReveal(text: String): Reveal? {
    val stream = LocalStream.current ?: return null
    val scope = rememberCoroutineScope()
    val reveal = remember { Reveal(scope, appearing = stream.shown) }
    SideEffect { reveal.show(text) }
    return reveal
}

/**
 * Fades in what a streaming text gains, each part from the first frame it
 * shows. A paragraph already there when the reply first shows needs no
 * fade of its own. One [appearing] later starts from empty.
 */
private class Reveal(private val scope: CoroutineScope, appearing: Boolean) {
    private var shown: String? = if (appearing) "" else null
    private var parts by mutableStateOf(emptyList<Part>())
    private var frame by mutableLongStateOf(0L)
    private var duration = REVEAL_NANOS
    private var animation: Job? = null

    /** A range of text fading in since the frame it was [born], or not yet shown when that is negative. */
    private data class Part(val start: Int, val end: Int, val born: Long = -1)

    /** Shows [text], fading in whatever follows what it has in common with the text before it. */
    fun show(text: String) {
        val previous = shown
        shown = text
        if (previous == null || previous == text) return
        val scale = scope.coroutineContext[MotionDurationScale]
        if (scale?.scaleFactor == 0f) {
            parts = emptyList()
            return
        }
        val kept = text.commonPrefixWith(previous).length
        val fading = parts.mapNotNull { if (it.start >= kept) null else it.copy(end = min(it.end, kept)) }
        parts = if (text.length > kept) fading + Part(kept, text.length) else fading
        if (parts.isEmpty() || animation?.isActive == true) return
        animation = scope.launch {
            while (parts.isNotEmpty()) withFrameNanos { now ->
                duration = (REVEAL_NANOS * (scale?.scaleFactor ?: 1f)).toLong()
                if (duration == 0L) parts = emptyList() else step(now)
            }
        }
    }

    private fun step(now: Long) {
        frame = now
        val current = parts
        if (current.any { it.born < 0 || now - it.born >= duration }) {
            parts = current.mapNotNull { part ->
                when {
                    part.born < 0 -> part.copy(born = now)
                    now - part.born >= duration -> null
                    else -> part
                }
            }
        }
    }

    private fun alpha(part: Part): Float =
        if (part.born < 0) 0f else FastOutSlowInEasing.transform(((frame - part.born).toFloat() / duration).coerceIn(0f, 1f))

    /**
     * Keep the paths until the layout or the ranges change. Draw all the
     * fading words in one layer, masking each at its own pace, so a burst
     * of tokens doesn't redraw a long paragraph once per token per frame.
     */
    fun CacheDrawScope.draw(layout: TextLayoutResult?): DrawResult {
        val parts = parts
        if (layout == null || parts.isEmpty()) return onDrawWithContent { drawContent() }
        val length = layout.layoutInput.text.length
        val fading = parts.mapNotNull { part ->
            val end = min(part.end, length)
            if (part.start < end) layout.getPathForRange(part.start, end) to part else null
        }
        val area = Path().apply { for ((path, _) in fading) addPath(path) }
        val bounds = area.getBounds()
        val paint = Paint()
        return onDrawWithContent {
            clipPath(area, ClipOp.Difference) { this@onDrawWithContent.drawContent() }
            clipPath(area) {
                drawContext.canvas.withSaveLayer(bounds, paint) {
                    this@onDrawWithContent.drawContent()
                    for ((path, part) in fading) drawPath(path, Color.Black, alpha = 1f - alpha(part), blendMode = BlendMode.DstOut)
                }
            }
        }
    }
}

/** Draws text with [reveal] fading in what it gains, given its [layout]. */
private fun Modifier.reveal(reveal: Reveal?, layout: () -> TextLayoutResult?): Modifier =
    if (reveal == null) this else drawWithCache { with(reveal) { draw(layout()) } }

private const val REVEAL_NANOS = 200_000_000L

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
    val references = LocalMarkdownImages.current
    return remember(text, link, references) { styled(text, link, references) }
}

private fun styled(text: AnnotatedString, link: Color, references: MarkdownImages?): AnnotatedString {
    val urls = text.getStringAnnotations(MarkdownTags.URL, 0, text.length)
    val blobs = text.getStringAnnotations(MarkdownTags.BLOB, 0, text.length)
    if (urls.isEmpty() && blobs.isEmpty()) return text
    val linkStyles = TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline))
    return buildAnnotatedString {
        append(text)
        for (range in urls) addLink(LinkAnnotation.Url(range.item, linkStyles), range.start, range.end)
        if (references != null) for (range in blobs) {
            val link = LinkAnnotation.Clickable(range.item, linkStyles) {
                references.open(OpenedGallery(listOf(GalleryItem(range.item)), 0, link = true))
            }
            addLink(link, range.start, range.end)
        }
    }
}

/**
 * Code in a monospace font that scrolls sideways rather than wrapping, with
 * **Copy code**. A language, if given, heads it; without one, the code
 * starts at the top, so no empty row opens the block.
 */
@Composable
private fun CodeBlock(code: String, language: String?, modifier: Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        if (language == null) {
            UnlabeledCode(code)
        } else {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        language,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    CopyButton({ code }, stringResource(R.string.copy_code))
                }
                CodeText(code)
            }
        }
    }
}

/**
 * [code] with **Copy code** beside its first line, or below it when the
 * button would leave the code too narrow to read.
 */
@Composable
private fun UnlabeledCode(code: String) {
    Layout(
        content = {
            CodeText(code)
            CopyButton({ code }, stringResource(R.string.copy_code))
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val button = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val beside = width - button.width >= MIN_CODE_WIDTH.roundToPx()
        val codeWidth = if (beside) width - button.width else width
        val text = measurables[0].measure(Constraints.fixedWidth(codeWidth))
        if (beside) {
            val top = ((button.height - CODE_LINE_HEIGHT.roundToPx()) / 2).coerceAtLeast(0)
            layout(width, maxOf(button.height, top + text.height)) {
                text.place(0, top)
                button.place(codeWidth, 0)
            }
        } else {
            val top = 16.dp.roundToPx()
            layout(width, top + text.height + button.height) {
                text.place(0, top)
                button.place((width - button.width).coerceAtLeast(0), top + text.height)
            }
        }
    }
}

@Composable
private fun CodeText(code: String) {
    val reveal = rememberReveal(code)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        code,
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            .reveal(reveal) { layout },
        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, lineHeight = CODE_LINE_HEIGHT),
        softWrap = false,
        onTextLayout = { layout = it },
    )
}

private val CODE_LINE_HEIGHT = 20.sp

/** The narrowest code beside its copy button, padding included. */
private val MIN_CODE_WIDTH = 96.dp

/**
 * A table on a rounded surface whose columns line up, with a line between
 * rows. It scrolls sideways inside the container when wider than the message.
 */
@Composable
private fun TableView(table: MarkdownBlock.Table, modifier: Modifier) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val header = MaterialTheme.colorScheme.surfaceContainerHigh
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                    val width = widths[index % columns]
                    val height = heights[index / columns]
                    // A single enormous cell may not fit a packed fixed height. Let it measure
                    // naturally; row placement still uses the tallest cell's intrinsic height.
                    cell.measure(if (height > 65_534) Constraints.fixedWidth(width) else Constraints.fixed(width, height))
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
                if (clipboard.copy(label, text())) copied = true else unavailable = true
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
private val MARKER_MIN_WIDTH = 12.dp
private val MARKER_GAP = 8.dp
private val CHECK_BOX = 20.sp
private val BULLETS = listOf("•", "◦", "▪")
private val QUOTE_BAR = 4.dp
private const val COPIED_MILLIS = 1_500L
