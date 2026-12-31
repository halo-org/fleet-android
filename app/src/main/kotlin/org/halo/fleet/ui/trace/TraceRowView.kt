package org.halo.fleet.ui.trace

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.sync.EventPayload

/**
 * One row of Trace: a dense line that opens the row's details elsewhere,
 * beside Trace or in a sheet, and shows as [selected] while they are open.
 * Turn ends and compactions are small markers that open the same way.
 */
@Composable
fun TraceRowView(
    row: TraceRow,
    selected: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "row",
    )
    Surface(modifier = modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = container) {
        if (row.kind == TraceKind.TurnEnd || row.kind == TraceKind.Compaction) {
            MarkerLine(row, selected, onSelect)
        } else {
            RowLine(row, selected, onSelect)
        }
    }
}

@Composable
private fun RowLine(row: TraceRow, selected: Boolean, onSelect: (String) -> Unit) {
    val label = kindLabel(row)
    val status = statusLabel(row)
    val summary = rowSummary(row)
    val agents = subagentCount(row.subagents)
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
            .selectRow(row.key, selected, description, onSelect)
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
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
                    if (agents != null) SubagentCount(agents, selected = selected)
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
    }
}

/** A turn end or compaction: a quiet rule with its label. */
@Composable
private fun MarkerLine(row: TraceRow, selected: Boolean, onSelect: (String) -> Unit) {
    val label = rowSummary(row)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(MaterialTheme.shapes.large)
            .selectRow(row.key, selected, listOf(kindLabel(row), label).distinct().joinToString(" · "), onSelect)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
        if (row.note != RowNote.TurnCompleted) {
            Icon(painterResource(rowIcon(row)), contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun Modifier.selectRow(key: String, selected: Boolean, description: String, onSelect: (String) -> Unit): Modifier {
    val action = stringResource(R.string.trace_show_details)
    return traceFocus(TraceTarget.Row(key))
        .clickable(onClickLabel = action) { onSelect(key) }
        .clearAndSetSemantics {
            contentDescription = description
            this.selected = selected
            onClick(action) { onSelect(key); true }
        }
}

/** How many agents a call has created, as “3 subagents”, or null for none. */
@Composable
internal fun subagentCount(count: Long): String? =
    if (count <= 0) null else pluralStringResource(R.plurals.trace_subagents, count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), count)

/**
 * A call's count of the agents it created, set apart from its outcome. Its
 * background reaches a little above and below its text without taking room,
 * so a row is as tall with a count as without, and stays still when one arrives.
 */
@Composable
internal fun SubagentCount(text: String, modifier: Modifier = Modifier, selected: Boolean = false) {
    // A selected row already has the count's color, so the count stands out from it.
    val color = if (selected) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.secondaryContainer
    Text(
        text,
        modifier = modifier
            .drawBehind {
                val outset = COUNT_OUTSET.toPx()
                drawRoundRect(color, Offset(0f, -outset), Size(size.width, size.height + 2 * outset), CornerRadius(COUNT_CORNER.toPx()))
            }
            .padding(horizontal = 6.dp),
        // Figures of one width, so a growing count does not shift the outcome beside it by a hair.
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        overflow = TextOverflow.Ellipsis,
        maxLines = 1,
    )
}

private val COUNT_OUTSET = 1.dp
private val COUNT_CORNER = 6.dp

/** What the row is, as its label and screen readers name it. */
@Composable
internal fun kindLabel(row: TraceRow): String = stringResource(
    if (row.sentBy != null) R.string.task_message else when (row.kind) {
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
internal fun statusLabel(row: TraceRow): String? {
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
        RowNote.ToolRequested -> stringResource(R.string.trace_tool_requested)
        RowNote.Interrupted -> stringResource(R.string.interrupted)
        RowNote.Refused -> stringResource(R.string.request_refused)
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
internal fun noteText(note: SectionNote): String = stringResource(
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

/** The color of the row's icon, which says how its work is going. */
@Composable
internal fun rowIconTint(row: TraceRow): Color = rowTone(row).color()

@Composable
private fun Tone.color(): Color = when (this) {
    Tone.Quiet -> MaterialTheme.colorScheme.onSurfaceVariant
    Tone.Active -> MaterialTheme.colorScheme.tertiary
    Tone.Done -> MaterialTheme.colorScheme.primary
    Tone.Failed -> MaterialTheme.colorScheme.error
}

internal fun rowIcon(row: TraceRow): Int = when {
    row.note == RowNote.Interrupted -> R.drawable.ic_stop
    row.note == RowNote.Refused -> R.drawable.ic_close
    row.status == TraceStatus.Generating || row.status == TraceStatus.Pending -> R.drawable.ic_schedule
    row.status == TraceStatus.Stopping -> R.drawable.ic_stop
    row.status == TraceStatus.Complete || row.status == TraceStatus.Provider -> R.drawable.ic_check
    row.status == TraceStatus.Error -> R.drawable.ic_close
    row.sentBy != null -> R.drawable.ic_dot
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
