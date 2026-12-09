package org.halo.fleet.ui.roles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.roles.ToolLookup
import org.halo.fleet.roles.ToolkitTool
import org.halo.fleet.ui.conversation.CopyButton
import org.halo.fleet.ui.conversation.MarkdownBlocks
import org.halo.fleet.ui.form.FocusedPage
import org.halo.fleet.ui.form.PreviewRow
import org.halo.fleet.ui.form.SummaryRow
import org.halo.fleet.ui.trace.ValueView
import org.halo.fleet.ui.trace.monospace
import org.halo.fleet.ui.sheetCatchPoint

/**
 * A role's page: what it is and **New agent**, unless it is hidden, then
 * its setup as rows that each sum up one part, and a preview of its system
 * prompt. Rows open what they sum up: a sheet of details, or a page of
 * tools, toolkits or parameters, each of which opens its own details.
 * [open] is what is open, outermost first, and [lookups] what providers
 * said of the tools and toolkits opened.
 */
@Composable
fun RolePageScreen(
    name: String,
    state: PageLoad<RolePage>,
    open: List<String>,
    lookups: Map<ToolKey, ToolLookup?>,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onNewAgent: () -> Unit,
    onOpen: (String) -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onNewRole: () -> Unit,
    modifier: Modifier = Modifier,
    /** The role's title as the role list gave it, shown until the role itself loads, so the title does not change. */
    knownTitle: String? = null,
) {
    val page = (state as? PageLoad.Loaded)?.value
    RoleScaffold(
        title = page?.title ?: knownTitle ?: if (state is PageLoad.Loading) "" else name,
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
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                item(key = "header", contentType = "header") { Header(page, onNewAgent) }
                setup(page, onOpen)
                prompt(page, onOpen)
            }
        }
    }
    if (page != null) Opened(page, open, lookups, onOpen, onClose)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Header(page: RolePage, onNewAgent: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (page.hidden) HiddenBadge()
        page.description?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!page.hidden) {
            val label = stringResource(R.string.new_agent_with_role)
            Button(onClick = onNewAgent, shapes = ButtonDefaults.shapes(), modifier = Modifier.semantics { contentDescription = label }) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.new_agent))
            }
        }
    }
}

/** A row for each part of the role it has, each summed up in a line. */
private fun LazyListScope.setup(page: RolePage, onOpen: (String) -> Unit) {
    item(key = "setup", contentType = "heading") { SectionHeading(stringResource(R.string.role_group_setup)) }
    val sections = page.sections
    itemsIndexed(sections, key = { _, section -> "section:${section.kind}" }, contentType = { _, _ -> "row" }) { index, section ->
        SummaryRow(
            label = stringResource(section.kind.title),
            summary = sectionSummary(section),
            index = index,
            count = sections.size,
            onClick = { onOpen(sectionKey(section)) },
        )
    }
}

/** What a section's row opens: the details of its one row, or a page of its rows. */
private fun sectionKey(section: RoleSection): String = when (section.kind) {
    SectionKind.Model, SectionKind.Workspace -> section.rows.single().key
    SectionKind.Compaction -> COMPACTION
    else -> "section:${section.kind}"
}

private const val COMPACTION = "compaction"
private const val PROMPT = "prompt"

@Composable
private fun sectionSummary(section: RoleSection): String {
    val rows = section.rows
    return when (section.kind) {
        SectionKind.Model, SectionKind.Workspace -> {
            val row = rows.single() as SelectionRow
            listOfNotNull(row.name.ifEmpty { null }, settingsCount(row.settings)).joinToString(" · ")
        }
        SectionKind.Tools, SectionKind.Toolkits ->
            if (rows.isEmpty()) stringResource(R.string.role_no_tools) else rows.joinToString(", ") { (it as SelectionRow).name }
        SectionKind.Parameters -> rows.joinToString(", ") { (it as ParameterRow).label }
        SectionKind.Compaction -> rows.joinToString(" · ") { (it as PlainRow).let { row -> row.value ?: row.text.orEmpty() } }
    }
}

@Composable
private fun settingsCount(count: Int): String? = count.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.role_settings, it, it) }

private val SectionKind.title: Int
    get() = when (this) {
        SectionKind.Model -> R.string.role_section_model
        SectionKind.Tools -> R.string.role_section_tools
        SectionKind.Toolkits -> R.string.role_section_toolkits
        SectionKind.Workspace -> R.string.role_section_workspace
        SectionKind.Parameters -> R.string.role_section_parameters
        SectionKind.Compaction -> R.string.role_section_compaction
    }

/** The system prompt's first lines, which open it in full, with Copy. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.prompt(page: RolePage, onOpen: (String) -> Unit) {
    item(key = "prompt:heading", contentType = "heading") { SectionHeading(stringResource(R.string.role_section_system_prompt)) }
    item(key = PROMPT, contentType = "prompt") {
        if (page.systemPrompt.isEmpty()) {
            PreviewRow(stringResource(R.string.role_no_system_prompt), onClick = null, placeholder = true)
        } else {
            PreviewRow(page.promptPreview, onClick = { onOpen(PROMPT) })
        }
    }
}

/**
 * What is open over the page, outermost first. What opens from a page of
 * its own is composed in it, [above] it, so that it shows over it.
 */
@Composable
private fun Opened(page: RolePage, open: List<String>, lookups: Map<ToolKey, ToolLookup?>, onOpen: (String) -> Unit, onClose: () -> Unit) {
    val key = open.firstOrNull() ?: return
    val above: @Composable () -> Unit = { Opened(page, open.drop(1), lookups, onOpen, onClose) }
    when {
        key == PROMPT -> PromptReader(page, onClose, above)
        key.startsWith("section:") -> page.sections.find { "section:${it.kind}" == key }?.let { SectionPage(it, onOpen, onClose, above) }
        else -> {
            OpenedSheet(page, key, lookups, onClose)
            above()
        }
    }
}

/** The details [key] opens in a sheet, as of the model or a tool. */
@Composable
private fun OpenedSheet(page: RolePage, key: String, lookups: Map<ToolKey, ToolLookup?>, onClose: () -> Unit) {
    if (key == COMPACTION) {
        DetailSheet(stringResource(R.string.role_section_compaction), null, onClose) {
            page.sections.find { it.kind == SectionKind.Compaction }?.rows?.forEach { row ->
                row as PlainRow
                Fact(row.label) { Prose(row.value ?: row.text.orEmpty()) }
            }
        }
        return
    }
    val (section, row) = page.sections.firstNotNullOfOrNull { section -> section.rows.find { it.key == key }?.let { section to it } } ?: return
    when (row) {
        is SelectionRow -> {
            val title = if (section.rows.size == 1 && row.lookUp == null) stringResource(section.kind.title) else row.name
            val subtitle = if (title == row.name) null else row.name
            DetailSheet(title, subtitle, onClose, code = title == row.name) {
                SelectionDetails(row, row.lookUp?.let(lookups::get), row.lookUp in lookups)
            }
        }
        is ParameterRow -> DetailSheet(row.label, null, onClose) { ParameterDetails(row) }
        is PlainRow -> Unit
    }
}

/** A section's rows on a page of their own: tools, toolkits or parameters. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SectionPage(section: RoleSection, onOpen: (String) -> Unit, onClose: () -> Unit, above: @Composable () -> Unit) {
    FocusedPage(title = stringResource(section.kind.title), onBack = onClose) { padding ->
        above()
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            if (section.rows.isEmpty()) {
                item(key = "empty") { EmptyNote(stringResource(R.string.role_no_tools)) }
            }
            itemsIndexed(section.rows, key = { _, row -> row.key }, contentType = { _, row -> row::class }) { index, row ->
                val shapes = ListItemDefaults.segmentedShapes(index, section.rows.size)
                when (row) {
                    is SelectionRow -> SegmentedListItem(
                        onClick = { onOpen(row.key) },
                        shapes = shapes,
                        supportingContent = selectionSummary(row)?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                    ) { SelectionName(row) }
                    is ParameterRow -> SegmentedListItem(
                        onClick = { onOpen(row.key) },
                        shapes = shapes,
                        supportingContent = { ParameterSummary(row) },
                    ) { Text(row.label) }
                    is PlainRow -> Unit
                }
            }
        }
    }
}

/** The provider's name for a tool or toolkit, and how many settings it is given. */
@Composable
private fun selectionSummary(row: SelectionRow): String? =
    listOfNotNull(row.facts.firstOrNull()?.second, settingsCount(row.settings)).ifEmpty { null }?.joinToString(" · ")

/** A tool's or toolkit's alias, and whether the role hides it from the model. */
@Composable
private fun SelectionName(row: SelectionRow) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(breakableName(row.name), modifier = Modifier.semantics { contentDescription = row.name })
        if (row.hidden) HiddenBadge()
    }
}

/** Where a parameter points and the value the role sets there, then what it accepts. */
@Composable
private fun ParameterSummary(row: ParameterRow) {
    Column {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(row.path) }
                row.brief?.let { append(" = $it") }
            },
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        row.accepts?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** A name such as provider:model that may wrap after its separators rather than within a word. */
private fun breakableName(name: String) = name.replace(Regex("(?<=[:/])(?=.)"), "\u200B")

/** Details in a sheet, titled [title] with [subtitle] below, that scroll when long. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailSheet(title: String, subtitle: String?, onDismiss: () -> Unit, code: Boolean = false, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.semantics { paneTitle = title },
    ) {
        val scroll = rememberScrollState()
        Column(
            Modifier
                .fillMaxWidth()
                .sheetCatchPoint(scroll)
                .verticalScroll(scroll)
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                val style = MaterialTheme.typography.titleLarge
                Text(breakableName(title), style = if (code) style.monospace() else style, modifier = Modifier.semantics { heading() })
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium.monospace(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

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
    if (row.hidden) Fact(stringResource(R.string.role_hidden_badge)) { Prose(stringResource(R.string.role_tool_hidden)) }
    when (lookup) {
        is ToolLookup.Toolkit -> Fact(stringResource(R.string.role_fact_tools)) { ToolList(lookup.tools) }
        is ToolLookup.Tool -> lookup.tool.title?.takeIf { it.isNotEmpty() && plain(it) != plain(row.name) }?.let {
            Fact(stringResource(R.string.role_fact_title)) { Prose(it) }
        }
        else -> Unit
    }
    row.facts.drop(1).forEach { (label, value) -> Fact(label) { Code(value) } }
    if (row.config.isNotEmpty()) Fact(stringResource(R.string.role_fact_configuration)) { ValueView(row.config) }
    if (row.lookUp == null && row.facts.isEmpty() && row.config.isEmpty()) Prose(stringResource(R.string.role_no_configuration))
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
                if (tool.summary.isNotEmpty()) {
                    Text(tool.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ParameterDetails(row: ParameterRow) {
    row.description?.let { Prose(it) }
    row.name?.let { Fact(stringResource(R.string.role_fact_name)) { Code(it) } }
    Fact(stringResource(R.string.role_fact_sets)) { Code(row.path) }
    row.accepts?.let { Fact(stringResource(R.string.role_fact_accepts)) { Prose(it) } }
    row.schema?.let { Fact(stringResource(R.string.role_fact_schema)) { ValueView(it) } }
    when {
        row.value != null -> Fact(stringResource(R.string.role_fact_value)) { ValueView(row.value) }
        row.brief != null -> Fact(stringResource(R.string.role_fact_value)) { Code(row.brief) }
    }
}

/** The whole system prompt as Markdown, with **Copy system prompt**, which copies it as written. */
@Composable
private fun PromptReader(page: RolePage, onClose: () -> Unit, above: @Composable () -> Unit) {
    FocusedPage(
        title = stringResource(R.string.role_section_system_prompt),
        onBack = onClose,
        containerColor = MaterialTheme.colorScheme.surface,
        actions = { CopyButton({ page.systemPrompt }, stringResource(R.string.copy_system_prompt), iconSize = 24.dp) },
    ) { padding ->
        above()
        val blocks = page.promptBlocks
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(blocks, key = { index, _ -> index }, contentType = { _, block -> block::class }) { _, block ->
                MarkdownBlocks(listOf(block))
            }
        }
    }
}

/** A label over its value, in one column. */
@Composable
private fun Fact(label: String, value: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        value()
    }
}

@Composable
private fun Code(text: String) {
    Text(breakableName(text), style = MaterialTheme.typography.bodyLarge.monospace(), color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun Prose(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun EmptyNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    )
}
