package org.halo.fleet.ui.skills

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import org.halo.fleet.R
import org.halo.fleet.skills.SkillSummary
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold

/** What the skill list does, for its owner to carry out. */
class SkillListActions(
    val onBack: () -> Unit,
    val onOpen: (String) -> Unit,
    val onNewSkill: () -> Unit,
    val onImport: () -> Unit,
    val onRetry: () -> Unit,
)

/**
 * Every skill by name with its description, **New skill**, and **Import
 * from zip** at the end of the list. Returning from a skill focuses its
 * entry, named by [from]. [importing] says how an import is going, and
 * [alert] what the last one came to.
 */
@Composable
fun SkillListScreen(
    state: PageLoad<List<SkillSummary>?>,
    from: String?,
    alert: String?,
    importing: String?,
    actions: SkillListActions,
    modifier: Modifier = Modifier,
) {
    val skills = (state as? PageLoad.Loaded)?.value
    RoleScaffold(
        title = stringResource(R.string.skills_title),
        onBack = actions.onBack,
        modifier = modifier,
        floatingActionButton = {
            if (skills != null) {
                ExtendedFloatingActionButton(
                    onClick = actions.onNewSkill,
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.new_skill)) },
                )
            }
        },
    ) { padding ->
        when {
            state !is PageLoad.Loaded -> PageStatus(state, stringResource(R.string.skills_failed), actions.onRetry, Modifier.padding(padding))
            skills == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyState(R.drawable.ic_menu_book, stringResource(R.string.skills_unavailable))
            }
            else -> SkillEntries(skills, from, alert, importing, padding, actions)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SkillEntries(
    skills: List<SkillSummary>,
    from: String?,
    alert: String?,
    importing: String?,
    padding: PaddingValues,
    actions: SkillListActions,
) {
    val listState = rememberLazyListState()
    val returning = remember { FocusRequester() }
    LaunchedEffect(skills, from) {
        val index = skills.indexOfFirst { it.name == from }
        if (index < 0) return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
        runCatching { returning.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            itemsIndexed(skills, key = { _, skill -> skill.name }, contentType = { _, _ -> "skill" }) { index, skill ->
                SegmentedListItem(
                    onClick = { actions.onOpen(skill.name) },
                    shapes = ListItemDefaults.segmentedShapes(index, skills.size),
                    modifier = if (skill.name == from) Modifier.focusRequester(returning) else Modifier,
                    supportingContent = skill.description.ifEmpty { null }?.let {
                        { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    },
                ) {
                    Text(skill.name)
                }
            }
            if (skills.isEmpty()) {
                item(key = "empty", contentType = "empty") { EmptyState(R.drawable.ic_menu_book, stringResource(R.string.skills_empty)) }
            }
            item(key = "import", contentType = "import") { ImportControl(alert, importing, actions.onImport) }
        }
    }
}

/** **Import from zip**, with how an import is going or what it came to below it. */
@Composable
private fun ImportControl(alert: String?, importing: String?, onImport: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onImport, enabled = importing == null) {
            Icon(painterResource(R.drawable.ic_folder_zip), contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.import_skill))
        }
        val padding = Modifier.padding(horizontal = 12.dp)
        importing?.let { StatusLine(it.ifEmpty { stringResource(R.string.reading_archive) }, padding) }
        alert?.let { AlertLine(it, padding) }
    }
}

/**
 * Asks for a new skill's name, which is checked to be free before its
 * `SKILL.md` opens.
 */
@Composable
fun SkillNameDialog(naming: SkillNaming, onDismiss: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focus.requestFocus() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = !naming.checking),
        title = { Text(stringResource(R.string.new_skill)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.skill_name_help), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    state = naming.name,
                    label = { Text(stringResource(R.string.skill_name)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    readOnly = naming.checking,
                    isError = naming.error != null,
                    supportingText = naming.error?.let { { AlertLine(it) } },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    onKeyboardAction = { naming.submit() },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = naming::submit, enabled = !naming.checking) {
                Text(stringResource(if (naming.checking) R.string.skill_checking else R.string.skill_continue))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
