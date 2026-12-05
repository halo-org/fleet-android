package org.halo.fleet.ui.trace

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.sync.EventPayload
import org.halo.fleet.ui.conversation.BlobImage
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.CopyButton
import org.halo.fleet.ui.conversation.CopyGlyphInset

/**
 * One row of Trace: a dense line that opens in place into its details,
 * which are only built once it opens. Turn ends and compactions are small
 * markers that open the same way.
 */
@Composable
fun TraceRowView(
    row: TraceRow,
    expanded: Boolean,
    images: BlobImages,
    roleTitles: Map<String, String>,
    onToggle: (String) -> Unit,
    onOpenAgent: (String) -> Unit,
    onOpenImage: (String) -> Unit,
    onRawEvents: (TraceRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container by animateColorAsState(
        if (expanded) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "row",
    )
    val motion = MaterialTheme.motionScheme
    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = container) {
        Column {
            if (row.kind == TraceKind.TurnEnd || row.kind == TraceKind.Compaction) {
                MarkerLine(row, expanded, onToggle)
            } else {
                RowLine(row, expanded, onToggle)
            }
            // The details unfold downward from the line, so nothing above it moves.
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Top) + fadeIn(motion.defaultEffectsSpec()),
                exit = shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Top) + fadeOut(motion.fastEffectsSpec()),
            ) {
                RowDetails(row, images, roleTitles, onOpenAgent, onOpenImage, onRawEvents)
            }
        }
    }
}

@Composable
private fun RowLine(row: TraceRow, expanded: Boolean, onToggle: (String) -> Unit) {
    val label = kindLabel(row.kind)
    val status = statusLabel(row)
    val summary = rowSummary(row)
    val agents = row.children.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.trace_agents, it, it) }
    val outcome = outcome(row, status)
    val description = listOf(label, row.name, status, summary, agents, outcome.takeIf { it != status })
        .filter { !it.isNullOrEmpty() }
        .joinToString(" · ")
    val tone = rowTone(row)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.large)
            .toggleRow(row.key, expanded, description, onToggle)
            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(rowIcon(row)), contentDescription = null, modifier = Modifier.size(18.dp), tint = tone.color())
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            val name = row.name
            Text(
                buildAnnotatedString {
                    if (!name.isNullOrEmpty()) {
                        withStyle(MaterialTheme.typography.labelLarge.toSpanStyle()) { append(name) }
                        if (summary.isNotEmpty()) append("  ")
                    }
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant, fontStyle = if (row.summary.isEmpty()) FontStyle.Italic else null)) {
                        append(summary)
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (outcome != null || agents != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (agents != null) AgentCount(agents)
                    if (outcome != null) {
                        Text(
                            outcome,
                            modifier = Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (row.status == TraceStatus.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Chevron(expanded)
    }
}

/** A turn end or compaction: a quiet rule with its label. */
@Composable
private fun MarkerLine(row: TraceRow, expanded: Boolean, onToggle: (String) -> Unit) {
    val label = rowSummary(row)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(MaterialTheme.shapes.large)
            .toggleRow(row.key, expanded, listOf(kindLabel(row.kind), label).distinct().joinToString(" · "), onToggle)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        if (row.interrupted || row.kind == TraceKind.Compaction) {
            Icon(painterResource(rowIcon(row)), contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun Modifier.toggleRow(key: String, expanded: Boolean, description: String, onToggle: (String) -> Unit): Modifier {
    val action = stringResource(if (expanded) R.string.trace_collapse else R.string.trace_expand)
    val state = stringResource(if (expanded) R.string.trace_expanded else R.string.trace_collapsed)
    return traceFocus(TraceTarget.Row(key))
        .clickable(onClickLabel = action) { onToggle(key) }
        .clearAndSetSemantics {
            contentDescription = description
            stateDescription = state
            onClick(action) { onToggle(key); true }
        }
}

@Composable
private fun Chevron(expanded: Boolean) {
    val turn by animateFloatAsState(if (expanded) 180f else 0f, MaterialTheme.motionScheme.defaultSpatialSpec(), label = "chevron")
    Icon(
        painterResource(R.drawable.ic_expand_more),
        contentDescription = null,
        modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn },
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AgentCount(text: String) {
    val label = stringResource(R.string.trace_agents_created_by_call)
    Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp).semantics { contentDescription = "$label: $text" },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun RowDetails(
    row: TraceRow,
    images: BlobImages,
    roleTitles: Map<String, String>,
    onOpenAgent: (String) -> Unit,
    onOpenImage: (String) -> Unit,
    onRawEvents: (TraceRow) -> Unit,
) {
    val sections = remember(row) { detailSections(row) }
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (row.children.isNotEmpty()) {
            Column {
                SectionLabel(stringResource(R.string.trace_agents_created))
                AgentLinks(row.children, roleTitles, onOpenAgent)
            }
        }
        for (section in sections) Section(row, section, images, onOpenImage)
        Footer(row, onRawEvents)
    }
}

@Composable
private fun Section(row: TraceRow, section: DetailSection, images: BlobImages, onOpenImage: (String) -> Unit) {
    val label = when (section.kind) {
        SectionKind.Arguments -> stringResource(R.string.trace_arguments)
        SectionKind.ArgumentsGenerating -> stringResource(R.string.trace_arguments_generating)
        SectionKind.Result -> stringResource(R.string.trace_result)
        SectionKind.Error -> stringResource(R.string.trace_error)
        SectionKind.StructuredOutput -> stringResource(R.string.trace_structured_output)
        SectionKind.Content -> kindLabel(row.kind)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(label, Modifier.weight(1f))
            section.copy?.let { text ->
                val copy = when (section.kind) {
                    SectionKind.Arguments, SectionKind.ArgumentsGenerating -> R.string.trace_copy_arguments
                    SectionKind.Result, SectionKind.Error -> R.string.trace_copy_result
                    SectionKind.StructuredOutput -> R.string.trace_copy_structured_output
                    SectionKind.Content -> R.string.trace_copy_content
                }
                // Its glyph lines up with the end of the details.
                CopyButton({ text.value }, stringResource(copy), Modifier.offset(x = CopyGlyphInset))
            }
        }
        when (val body = section.body) {
            is SectionBody.Value -> SelectionContainer { ValueView(body.value) }
            is SectionBody.Code -> SelectionContainer { ExcerptText(body.text, code = true, framed = true) }
            is SectionBody.Prose -> SelectionContainer { ExcerptText(body.text, code = false) }
            is SectionBody.Note -> Note(noteText(body.note))
            is SectionBody.RowSummary -> Note(
                body.row.compaction?.let { pluralStringResource(R.plurals.trace_compaction_detail, it.retainedInputs, it.lastEvent, it.retainedInputs) } ?: rowSummary(body.row),
            )
            SectionBody.None -> Unit
        }
        if (section.images.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (id in section.images) BlobImage(id, images, onOpenImage)
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.semantics { heading() },
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Call and model details, and **Raw events**. */
@Composable
private fun Footer(row: TraceRow, onRawEvents: (TraceRow) -> Unit) {
    val parts = buildList {
        row.call?.let {
            add(stringResource(R.string.trace_call, it.id))
            if (it.isAsync) add(stringResource(R.string.trace_async))
        }
        row.providerCall?.let { add(stringResource(R.string.trace_provider_call, it)) }
        (row.event?.payload as? EventPayload.ModelResponse)?.provenance?.modelId?.takeIf { it.isNotEmpty() }?.let(::add)
        row.rawEvents().takeIf { it.isNotEmpty() }?.let { events -> add(stringResource(R.string.trace_events, events.joinToString(", ") { it.cursor })) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer(Modifier.weight(1f)) {
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (row.rawEvents().isNotEmpty()) {
            TextButton(onClick = { onRawEvents(row) }) { Text(stringResource(R.string.trace_raw_events)) }
        } else {
            Box(Modifier.heightIn(min = 40.dp))
        }
    }
}

@Composable
internal fun kindLabel(kind: TraceKind): String = stringResource(
    when (kind) {
        TraceKind.Input -> R.string.your_message
        TraceKind.Text -> R.string.agent_response
        TraceKind.Reasoning -> R.string.trace_reasoning
        TraceKind.Tool -> R.string.trace_tool_call
        TraceKind.ProviderTool -> R.string.trace_provider_tool
        TraceKind.Compaction -> R.string.context_compacted
        TraceKind.TurnEnd -> R.string.trace_turn_ended
        TraceKind.Unknown -> R.string.trace_event
    },
)

@Composable
private fun statusLabel(row: TraceRow): String? {
    val status = row.status
    if (status == null) return if (row.streaming) stringResource(R.string.trace_streaming) else null
    return stringResource(
        when (status) {
            TraceStatus.Generating -> R.string.trace_preparing
            TraceStatus.Running -> R.string.trace_running_on_provider
            TraceStatus.Pending -> R.string.trace_running
            TraceStatus.Stopping -> R.string.trace_stopping
            TraceStatus.Complete -> R.string.trace_completed
            TraceStatus.Error -> R.string.trace_tool_error
            TraceStatus.Unavailable -> R.string.trace_unavailable
            TraceStatus.Provider -> R.string.trace_ran_on_provider
        },
    )
}

/** The row's summary, or its note in words. */
@Composable
internal fun rowSummary(row: TraceRow): String {
    if (row.summary.isNotEmpty()) return row.summary
    return when (row.note) {
        null -> ""
        RowNote.Writing -> stringResource(R.string.trace_writing)
        RowNote.EmptyResponse -> stringResource(R.string.trace_empty_response)
        RowNote.NoVisibleOutput -> stringResource(R.string.trace_no_visible_output)
        RowNote.Thinking -> stringResource(R.string.trace_thinking)
        RowNote.ReasoningHidden -> stringResource(R.string.trace_reasoning_hidden)
        RowNote.NoReasoningText -> stringResource(R.string.trace_no_reasoning)
        RowNote.EmptyMessage -> stringResource(R.string.trace_empty_message)
        RowNote.EarlierCallNotLoaded -> stringResource(R.string.trace_earlier_call, row.call?.id.orEmpty())
        RowNote.TurnCompleted -> stringResource(R.string.trace_turn_completed)
        RowNote.Interrupted -> stringResource(R.string.interrupted)
        RowNote.ContextCompacted -> stringResource(R.string.context_compacted)
    }
}

/** A tool row's result on one line, or its status; a provider tool's status. */
@Composable
private fun outcome(row: TraceRow, status: String?): String? {
    if (row.kind == TraceKind.ProviderTool) return status
    if (row.kind != TraceKind.Tool) return null
    val output = (row.result?.payload as? EventPayload.ToolResult)?.output ?: return status
    val summary = when (val outcome = outputSummary(output)) {
        is Outcome.Text -> outcome.text
        Outcome.Empty -> stringResource(R.string.trace_outcome_empty)
        Outcome.EmptyList -> stringResource(R.string.trace_outcome_empty_list)
        Outcome.EmptyText -> stringResource(R.string.trace_outcome_empty_text)
        Outcome.ToolError -> stringResource(R.string.trace_outcome_tool_error)
        Outcome.NoOutput -> stringResource(R.string.trace_outcome_no_output)
    }
    return if (row.status == TraceStatus.Error) stringResource(R.string.trace_outcome_error, summary) else summary
}

@Composable
private fun noteText(note: SectionNote): String = stringResource(
    when (note) {
        SectionNote.ArgumentsNotLoaded -> R.string.trace_arguments_not_loaded
        SectionNote.WaitingForArguments -> R.string.trace_arguments_waiting
        SectionNote.NoOutput -> R.string.trace_outcome_no_output
        SectionNote.Running -> R.string.trace_result_running
        SectionNote.Stopping -> R.string.trace_result_stopping
        SectionNote.ResultUnavailable -> R.string.trace_unavailable
        SectionNote.ProviderRunning -> R.string.trace_provider_running
        SectionNote.ProviderNoContent -> R.string.trace_provider_no_content
    },
)

private enum class Tone { Quiet, Active, Done, Failed }

private fun rowTone(row: TraceRow): Tone = when (row.status) {
    TraceStatus.Error -> Tone.Failed
    TraceStatus.Generating, TraceStatus.Pending, TraceStatus.Running, TraceStatus.Stopping -> Tone.Active
    TraceStatus.Complete, TraceStatus.Provider -> Tone.Done
    else -> if (row.streaming) Tone.Active else Tone.Quiet
}

@Composable
private fun Tone.color(): Color = when (this) {
    Tone.Quiet -> MaterialTheme.colorScheme.onSurfaceVariant
    Tone.Active -> MaterialTheme.colorScheme.tertiary
    Tone.Done -> MaterialTheme.colorScheme.primary
    Tone.Failed -> MaterialTheme.colorScheme.error
}

private fun rowIcon(row: TraceRow): Int = when {
    row.interrupted -> R.drawable.ic_stop
    row.status == TraceStatus.Generating || row.status == TraceStatus.Pending -> R.drawable.ic_schedule
    row.status == TraceStatus.Stopping -> R.drawable.ic_stop
    row.status == TraceStatus.Complete || row.status == TraceStatus.Provider -> R.drawable.ic_check
    row.status == TraceStatus.Error -> R.drawable.ic_close
    else -> when (row.kind) {
        TraceKind.Input -> R.drawable.ic_arrow_upward
        TraceKind.Text -> R.drawable.ic_spark
        TraceKind.Reasoning -> R.drawable.ic_lightbulb
        TraceKind.ProviderTool -> R.drawable.ic_cloud
        TraceKind.Compaction -> R.drawable.ic_compress
        TraceKind.TurnEnd -> R.drawable.ic_check
        TraceKind.Tool, TraceKind.Unknown -> R.drawable.ic_code
    }
}
