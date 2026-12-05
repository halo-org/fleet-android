package org.halo.fleet.ui.roles

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.roles.ToolLookup
import org.halo.fleet.roles.ToolkitTool
import org.halo.fleet.ui.conversation.CopyButton
import org.halo.fleet.ui.conversation.CopyGlyphInset
import org.halo.fleet.ui.conversation.MarkdownBlocks
import org.halo.fleet.ui.trace.ValueView
import org.halo.fleet.ui.trace.monospace

/**
 * A role's page: what it is, **New agent with this role** unless it is
 * hidden, and its model, tools, toolkits, workspace, parameters,
 * compaction and system prompt. [open] says which rows are open, and
 * [lookups] what providers said of the tools and toolkits opened.
 */
@Composable
fun RolePageScreen(
    name: String,
    state: PageLoad<RolePage>,
    open: Map<String, Boolean>,
    lookups: Map<ToolKey, ToolLookup?>,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onNewAgent: () -> Unit,
    onToggle: (RoleRow) -> Unit,
    onRetry: () -> Unit,
    onNewRole: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val page = (state as? PageLoad.Loaded)?.value
    RoleScaffold(
        title = page?.title ?: name,
        subtitle = name,
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (page != null) {
                IconButton(onClick = onEdit) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.edit_role))
                }
            }
        },
    ) { padding ->
        if (page == null) {
            PageStatus(state, roleFailedMessage(name, state), onRetry, Modifier.padding(padding), onNewRole)
            return@RoleScaffold
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding() + 32.dp,
                ),
            ) {
                item(key = "header", contentType = "header") { Header(page, onNewAgent) }
                for (section in page.sections) section(section, open, lookups, onToggle)
                prompt(page)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Header(page: RolePage, onNewAgent: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (page.hidden) HiddenBadge()
        page.description?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        if (!page.hidden) {
            Button(onClick = onNewAgent, shapes = ButtonDefaults.shapes()) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.new_agent_with_role))
            }
        }
    }
}

private fun LazyListScope.section(
    section: RoleSection,
    open: Map<String, Boolean>,
    lookups: Map<ToolKey, ToolLookup?>,
    onToggle: (RoleRow) -> Unit,
) {
    item(key = "section:${section.kind}", contentType = "heading") { SectionHeading(stringResource(section.kind.title)) }
    if (section.rows.isEmpty()) {
        item(key = "empty:${section.kind}", contentType = "empty") { EmptyNote(stringResource(R.string.role_no_tools)) }
        return
    }
    itemsIndexed(section.rows, key = { _, row -> row.key }, contentType = { _, row -> row::class }) { index, row ->
        val shapes = ListItemDefaults.segmentedShapes(index, section.rows.size)
        val opened = open[row.key] == true
        Box(Modifier.padding(bottom = ListItemDefaults.SegmentedGap)) {
            when (row) {
                is SelectionRow -> SelectionRowView(row, opened, row.lookUp?.let(lookups::get), row.lookUp in lookups, shapes, onToggle)
                is ParameterRow -> ParameterRowView(row, opened, shapes, onToggle)
                is PlainRow -> PlainRowView(row, shapes)
            }
        }
    }
}

private val SectionKind.title: Int
    get() = when (this) {
        SectionKind.Model -> R.string.role_section_model
        SectionKind.Tools -> R.string.role_section_tools
        SectionKind.Toolkits -> R.string.role_section_toolkits
        SectionKind.Workspace -> R.string.role_section_workspace
        SectionKind.Parameters -> R.string.role_section_parameters
        SectionKind.Compaction -> R.string.role_section_compaction
    }

/**
 * A row that opens to its details when it has any, with a chevron that turns
 * as it does. The details take the row's whole width below it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpandableRow(
    row: RoleRow,
    opened: Boolean,
    shapes: ListItemShapes,
    onToggle: (RoleRow) -> Unit,
    supporting: (@Composable () -> Unit)?,
    details: @Composable () -> Unit,
    headline: @Composable () -> Unit,
) {
    val state = stringResource(if (opened) R.string.row_expanded else R.string.row_collapsed)
    val trailingContent: (@Composable () -> Unit)? = if (row.opens) {
        { Chevron(opened) }
    } else {
        null
    }
    val colors = ListItemDefaults.segmentedColors(containerColor = Color.Transparent)
    Surface(shape = shapes.shape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
            if (row.opens) {
                SegmentedListItem(
                    onClick = { onToggle(row) },
                    shapes = shapes,
                    modifier = Modifier.semantics { stateDescription = state },
                    colors = colors,
                    trailingContent = trailingContent,
                    supportingContent = supporting,
                    content = headline,
                )
            } else {
                SegmentedListItem(shapes = shapes, colors = colors, trailingContent = trailingContent, supportingContent = supporting, content = headline)
            }
            if (opened && row.opens) {
                Column(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { details() }
            }
        }
    }
}

@Composable
private fun Chevron(opened: Boolean) {
    val turn by animateFloatAsState(if (opened) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "chevron")
    Icon(painterResource(R.drawable.ic_expand_more), contentDescription = null, modifier = Modifier.rotate(turn))
}

@Composable
private fun SelectionRowView(
    row: SelectionRow,
    opened: Boolean,
    lookup: ToolLookup?,
    asked: Boolean,
    shapes: ListItemShapes,
    onToggle: (RoleRow) -> Unit,
) {
    val count = row.settings.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.role_settings, it, it) }
    ExpandableRow(
        row,
        opened,
        shapes,
        onToggle,
        supporting = null,
        details = { SelectionDetails(row, lookup, asked) },
    ) {
        // The count goes under the name when both do not fit on one line.
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    breakableName(row.name),
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = row.name },
                )
                if (row.hidden) HiddenBadge()
            }
            count?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        }
    }
}

/** A name such as provider:model that may wrap after its separators rather than within a word. */
private fun breakableName(name: String) = name.replace(Regex("(?<=[:/])(?=.)"), "\u200B")

/**
 * What a tool's or toolkit's provider says of it, then the names it goes
 * by, the provider's title or tools, and its configuration.
 */
@Composable
private fun SelectionDetails(row: SelectionRow, lookup: ToolLookup?, asked: Boolean) {
    if (row.lookUp != null) {
        val about = when {
            asked && lookup == null -> stringResource(R.string.loading)
            lookup is ToolLookup.Failed -> stringResource(R.string.role_tools_failed)
            lookup is ToolLookup.Unknown -> stringResource(R.string.role_provider_unknown, lookup.provider)
            lookup is ToolLookup.Missing -> stringResource(R.string.role_tool_missing)
            lookup is ToolLookup.Tool -> lookup.tool.description?.ifEmpty { null }
            else -> null
        }
        about?.let { Prose(it) }
    }
    row.facts.firstOrNull()?.let { (label, value) -> Fact(label) { Code(value) } }
    when (lookup) {
        is ToolLookup.Toolkit -> Fact(stringResource(R.string.role_fact_tools)) { ToolList(lookup.tools) }
        is ToolLookup.Tool -> lookup.tool.title?.takeIf { it.isNotEmpty() && plain(it) != plain(row.name) }?.let {
            Fact(stringResource(R.string.role_fact_title)) { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        else -> Unit
    }
    row.facts.drop(1).forEach { (label, value) -> Fact(label) { Code(value) } }
    if (row.config.isNotEmpty()) Fact(stringResource(R.string.role_fact_configuration)) { ValueView(row.config) }
}

/** A title that only repeats the name in other letters adds nothing to it. */
private fun plain(text: String) = text.lowercase().replace(Regex("[\\s_-]"), "")

@Composable
private fun ToolList(tools: List<ToolkitTool>) {
    if (tools.isEmpty()) {
        Prose(stringResource(R.string.role_no_tools))
        return
    }
    val runs = stringResource(R.string.role_tool_runs)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (tool in tools) {
            Column {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(tool.alias) }
                        if (tool.alias != tool.name) {
                            append(" → ")
                            withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(tool.name) }
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = if (tool.alias != tool.name) {
                        Modifier.semantics { contentDescription = "${tool.alias} $runs ${tool.name}" }
                    } else {
                        Modifier
                    },
                )
                if (tool.summary.isNotEmpty()) Text(tool.summary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ParameterRowView(row: ParameterRow, opened: Boolean, shapes: ListItemShapes, onToggle: (RoleRow) -> Unit) {
    ExpandableRow(
        row,
        opened,
        shapes,
        onToggle,
        supporting = {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(row.path) }
                    row.brief?.let { append(" = $it") }
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        details = { ParameterDetails(row) },
    ) {
        Text(row.label)
    }
}

@Composable
private fun ParameterDetails(row: ParameterRow) {
    row.description?.let { Prose(it) }
    row.name?.let { Fact(stringResource(R.string.role_fact_name)) { Code(it) } }
    row.accepts?.let { Fact(stringResource(R.string.role_fact_accepts)) { Text(it, style = MaterialTheme.typography.bodyMedium) } }
    row.schema?.let { Fact(stringResource(R.string.role_fact_schema)) { ValueView(it) } }
    row.value?.let { Fact(stringResource(R.string.role_fact_value)) { ValueView(it) } }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlainRowView(row: PlainRow, shapes: ListItemShapes) {
    SegmentedListItem(
        shapes = shapes,
        modifier = Modifier.fillMaxWidth(),
        trailingContent = row.value?.let { { Text(it, style = MaterialTheme.typography.bodyLarge) } },
        supportingContent = row.text?.let { { Text(it, style = MaterialTheme.typography.bodyMedium) } },
    ) {
        Text(row.label)
    }
}

/** A label over its value, in one column. */
@Composable
private fun Fact(label: String, value: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        value()
    }
}

@Composable
private fun Code(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium.monospace(), color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun Prose(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun EmptyNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    )
}

/** The system prompt as Markdown, a block to an item, with **Copy system prompt**, which copies it as written. */
private fun LazyListScope.prompt(page: RolePage) {
    item(key = "prompt:heading", contentType = "heading") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionHeading(stringResource(R.string.role_section_system_prompt), Modifier.weight(1f))
            if (page.systemPrompt.isNotEmpty()) {
                CopyButton({ page.systemPrompt }, stringResource(R.string.copy_system_prompt), Modifier.padding(top = 16.dp).offset(x = CopyGlyphInset))
            }
        }
    }
    val blocks = page.promptBlocks
    if (blocks.isEmpty()) {
        item(key = "prompt:empty", contentType = "empty") { EmptyNote(stringResource(R.string.role_no_system_prompt)) }
        return
    }
    itemsIndexed(blocks, key = { index, _ -> "prompt:$index" }, contentType = { _, block -> block::class }) { index, block ->
        val first = index == 0
        val last = index == blocks.lastIndex
        val corner = 20.dp
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(
                topStart = if (first) corner else 0.dp,
                topEnd = if (first) corner else 0.dp,
                bottomStart = if (last) corner else 0.dp,
                bottomEnd = if (last) corner else 0.dp,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            MarkdownBlocks(
                listOf(block),
                Modifier.padding(start = 20.dp, end = 20.dp, top = if (first) 18.dp else 5.dp, bottom = if (last) 18.dp else 5.dp),
            )
        }
    }
}
