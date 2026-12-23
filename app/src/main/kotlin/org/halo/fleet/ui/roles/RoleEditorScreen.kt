package org.halo.fleet.ui.roles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.drop
import org.halo.fleet.R
import org.halo.fleet.ui.MenuItem
import org.halo.fleet.ui.MenuGroup
import org.halo.fleet.ui.GroupedMenu
import org.halo.fleet.roles.RoleEdit
import org.halo.fleet.roles.RoleFields
import org.halo.fleet.roles.RoleSettings
import org.halo.fleet.sync.MAX_TITLE_LENGTH
import org.halo.fleet.ui.DeleteButton
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.form.FieldProblem
import org.halo.fleet.form.GroupControl
import org.halo.fleet.ui.form.FieldEditor
import org.halo.fleet.ui.form.WorkspaceEditor
import org.halo.fleet.ui.form.FieldSettingRows
import org.halo.fleet.ui.form.PreviewRow
import org.halo.fleet.form.preview
import org.halo.fleet.ui.form.SummaryRow
import org.halo.fleet.ui.form.SwitchRow
import org.halo.fleet.ui.form.TextEditorPage
import org.halo.fleet.ui.form.TextValueDialog
import org.halo.fleet.ui.trace.monospace
import org.halo.fleet.ui.AfterListToggle

/** What the editor screen does, for its owner to carry out. */
class RoleEditorActions(
    val onEdit: (RoleFields) -> Unit,
    val onSettingsChanged: () -> Unit,
    val onShowFields: (Boolean) -> Unit,
    val onSave: () -> Unit,
    val onReload: () -> Unit,
    val onDiscardRestored: () -> Unit,
    val onDiscard: () -> Unit,
    val onConfirmDelete: () -> Unit,
    val onDismissDelete: () -> Unit,
    val onDelete: () -> Unit,
    val onRetry: () -> Unit,
    /** Opens a new role's editor, offered when the role being edited does not exist. */
    val onNewRole: () -> Unit = {},
)

/**
 * The role editor, full screen: a settings row for each part of the role,
 * each opening its own editor, Save in the top app bar and **Edit as JSON**
 * in its overflow menu. Closing it or going back with unsaved changes asks
 * before discarding them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoleEditorScreen(
    isNew: Boolean,
    state: PageLoad<RoleEditing>,
    actions: RoleEditorActions,
    modifier: Modifier = Modifier,
    /** The role being edited, for saying when it is missing. */
    name: String = "",
    /** The role's title as the role list gave it, shown until the role itself loads. */
    knownTitle: String? = null,
) {
    val editing = (state as? PageLoad.Loaded)?.value
    val edit = editing?.edit
    var askingDiscard by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<EditorPart?>(null) }
    val close = { if (edit?.changed == true) askingDiscard = true else actions.onDiscard() }
    BackHandler(enabled = edit?.changed == true) { askingDiscard = true }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val title = when {
        isNew -> stringResource(R.string.new_role)
        editing?.title != null -> stringResource(R.string.edit_role_named, editing.title)
        knownTitle != null -> stringResource(R.string.edit_role_named, knownTitle)
        else -> stringResource(R.string.edit_role)
    }
    // Keyboard focus that a field loses as the form locks, as while saving, goes to Save, or to Load current version during a conflict.
    val saveFocus = remember { FocusRequester() }
    val reloadFocus = remember { FocusRequester() }
    val formFocused = remember { BooleanArray(1) }
    var focusLost by remember { mutableStateOf(false) }
    LaunchedEffect(focusLost, edit, edit?.saving, edit?.deleting, edit?.conflict) {
        if (!focusLost || edit == null) return@LaunchedEffect
        withFrameNanos {}
        val target = if (edit.conflict) reloadFocus else saveFocus
        if (runCatching { target.requestFocus() }.getOrDefault(false)) focusLost = false
    }
    // Rows stand out from a container behind them, as in Settings.
    val background = MaterialTheme.colorScheme.surfaceContainer
    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = background,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    AfterListToggle {
                        IconButton(onClick = close) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cancel))
                        }
                    }
                },
                actions = {
                    if (editing != null) {
                        SaveButton(editing.edit, isNew, actions.onSave, Modifier.focusRequester(saveFocus))
                        SettingsMenu(editing.settings, !editing.edit.locked, actions, onOpenJson = { open = EditorPart.Json })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background, scrolledContainerColor = background),
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = { editing?.let { StatusBar(it, actions.onReload, reloadFocus) } },
    ) { padding ->
        if (editing == null) {
            PageStatus(state, roleFailedMessage(name, state), actions.onRetry, Modifier.padding(padding), actions.onNewRole)
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .onFocusChanged {
                        if (it.hasFocus) {
                            formFocused[0] = true
                            focusLost = false
                        } else if (formFocused[0]) {
                            formFocused[0] = false
                            focusLost = editing.edit.locked
                        }
                    },
                contentAlignment = Alignment.TopCenter,
            ) {
                EditorForm(editing, isNew, actions, open, onOpen = { open = it })
            }
        }
    }
    if (askingDiscard) {
        AlertDialog(
            onDismissRequest = { askingDiscard = false },
            title = { Text(stringResource(R.string.discard_changes_title)) },
            text = { Text(stringResource(R.string.discard_changes_text)) },
            confirmButton = {
                TextButton(onClick = {
                    askingDiscard = false
                    actions.onDiscard()
                }) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = { TextButton(onClick = { askingDiscard = false }) { Text(stringResource(R.string.keep_editing)) } },
        )
    }
    if (editing?.confirmingDelete == true) DeleteDialog(editing, actions)
}

@Composable
private fun SaveButton(edit: RoleEdit, isNew: Boolean, onSave: () -> Unit, modifier: Modifier = Modifier) {
    val deleting = edit.deleting || edit.deletion != null
    val label = when {
        edit.saving -> R.string.saving
        edit.operation != null -> R.string.retry_save
        isNew -> R.string.create_role
        else -> R.string.save
    }
    Button(
        onClick = onSave,
        enabled = !edit.conflict && !deleting && !edit.saving,
        shapes = ButtonDefaults.shapes(),
        modifier = modifier,
    ) {
        Text(stringResource(label))
    }
}

/** What the last save, reload or delete came to, kept in view above the keyboard. */
@Composable
private fun StatusBar(editing: RoleEditing, onReload: () -> Unit, reloadFocus: FocusRequester) {
    val message = editing.message ?: return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
            if (editing.edit.conflict) {
                TextButton(onClick = onReload, enabled = !editing.edit.saving, modifier = Modifier.focusRequester(reloadFocus)) {
                    Text(stringResource(R.string.load_current_version))
                }
            }
        }
    }
}

/** Which of the editor's own settings is open in its editor. Settings from the schema open their own. */
private enum class EditorPart { Name, Title, Description, Prompt, Json }

/**
 * The role as settings rows in groups: its basics, its setup, which is
 * the settings as fields or as one JSON object, and its system prompt.
 * Each row opens a focused editor. Delete comes last.
 */
@Composable
private fun EditorForm(editing: RoleEditing, isNew: Boolean, actions: RoleEditorActions, open: EditorPart?, onOpen: (EditorPart?) -> Unit) {
    val edit = editing.edit
    val fields = edit.fields
    val enabled = !edit.locked
    Column(
        Modifier
            .widthIn(max = RoleContentWidth)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        if (editing.restored) RestoredNotice(actions.onDiscardRestored)
        SectionHeading(stringResource(R.string.role_group_basics))
        val basics = if (isNew) 4 else 3
        var index = 0
        val notSet = stringResource(R.string.not_set)
        if (isNew) {
            SummaryRow(
                label = stringResource(R.string.role_field_name),
                summary = fields.name.ifBlank { notSet },
                index = index++,
                count = basics,
                onClick = { onOpen(EditorPart.Name) },
                enabled = enabled,
            )
        }
        SummaryRow(
            label = stringResource(R.string.role_field_title),
            summary = fields.title.ifBlank { notSet },
            index = index++,
            count = basics,
            onClick = { onOpen(EditorPart.Title) },
            enabled = enabled,
        )
        SummaryRow(
            label = stringResource(R.string.role_field_description),
            summary = fields.description.ifBlank { notSet },
            summaryLines = 2,
            index = index++,
            count = basics,
            onClick = { onOpen(EditorPart.Description) },
            enabled = enabled,
        )
        SwitchRow(
            label = stringResource(R.string.role_field_hidden),
            checked = fields.hidden,
            onCheckedChange = { actions.onEdit(fields.copy(hidden = it)) },
            index = index,
            count = basics,
            summary = stringResource(R.string.role_field_hidden_help),
            enabled = enabled,
        )
        SettingsRows(editing.settings, enabled, actions, onOpenJson = { onOpen(EditorPart.Json) })
        SectionHeading(stringResource(R.string.role_section_system_prompt))
        PreviewRow(
            text = preview(fields.systemPrompt).ifEmpty { notSet },
            onClick = { onOpen(EditorPart.Prompt) },
            enabled = enabled,
            placeholder = fields.systemPrompt.isBlank(),
        )
        if (!isNew) {
            TextButton(
                onClick = actions.onConfirmDelete,
                enabled = !edit.saving && !edit.deleting && edit.operation == null,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.padding(top = 24.dp),
            ) {
                Text(stringResource(deleteLabel(edit)))
            }
        }
    }
    when (open) {
        EditorPart.Name -> TextValueDialog(
            title = stringResource(R.string.role_field_name),
            value = fields.name,
            onConfirm = { actions.onEdit(edit.fields.copy(name = it)) },
            onDismiss = { onOpen(null) },
            help = stringResource(R.string.role_field_name_help),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
            ),
        )
        EditorPart.Title -> TextValueDialog(
            title = stringResource(R.string.role_field_title),
            value = fields.title,
            onConfirm = { actions.onEdit(edit.fields.copy(title = it)) },
            onDismiss = { onOpen(null) },
            maxLength = MAX_TITLE_LENGTH,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        EditorPart.Description -> TextValueDialog(
            title = stringResource(R.string.role_field_description),
            value = fields.description,
            onConfirm = { actions.onEdit(edit.fields.copy(description = it)) },
            onDismiss = { onOpen(null) },
            singleLine = false,
            maxLength = MAX_DESCRIPTION_LENGTH,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        )
        EditorPart.Prompt -> PromptEditor(fields.systemPrompt, onChange = { actions.onEdit(edit.fields.copy(systemPrompt = it)) }, onBack = { onOpen(null) })
        EditorPart.Json -> JsonEditor(editing.settings, actions, onBack = { onOpen(null) })
        null -> Unit
    }
}

/** The system prompt over the whole window, to write on. */
@Composable
internal fun PromptEditor(prompt: String, onChange: (String) -> Unit, onBack: () -> Unit) {
    TextEditorPage(
        title = stringResource(R.string.role_section_system_prompt),
        value = prompt,
        onValueChange = onChange,
        onBack = onBack,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
}

/** The settings as one JSON object over the whole window. */
@Composable
private fun JsonEditor(settings: RoleSettings, actions: RoleEditorActions, onBack: () -> Unit) {
    TextEditorPage(
        title = stringResource(R.string.role_settings),
        value = settings.json,
        onValueChange = {
            settings.json = it
            actions.onSettingsChanged()
        },
        onBack = onBack,
        textStyle = MaterialTheme.typography.bodyMedium.monospace(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
    )
}

private fun deleteLabel(edit: RoleEdit) = when {
    edit.deleting -> R.string.deleting
    edit.deletion != null -> R.string.retry_delete
    else -> R.string.delete_role
}

@Composable
private fun RestoredNotice(onDiscard: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.padding(top = 8.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.role_draft_restored), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onDiscard) { Text(stringResource(R.string.discard)) }
        }
    }
}

/**
 * The setup: a row for each setting the fields give, or one for the JSON
 * object, with why the view could not change above them.
 */
@Composable
private fun SettingsRows(settings: RoleSettings, enabled: Boolean, actions: RoleEditorActions, onOpenJson: () -> Unit) {
    val form = settings.form
    LaunchedEffect(form) {
        if (form != null) snapshotFlow { form.edits }.drop(1).collect { actions.onSettingsChanged() }
    }
    SectionHeading(stringResource(R.string.role_group_setup))
    settings.problem?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Assertive },
        )
    }
    if (form != null) {
        FieldSettingRows(form, Modifier.fillMaxWidth(), enabled = enabled, editor = { field, close ->
            val control = field.control
            if (field.name == "workspace" && control is GroupControl) {
                val saved = try {
                    field.read() as? JsonObject
                } catch (_: FieldProblem) {
                    null
                }
                WorkspaceEditor(settings.workspaceDraft, settings.workspaces, saved, role = true, onClose = close) { value ->
                    if (value == null) field.reset() else {
                        control.set(value, explicit = true)
                        field.input()
                    }
                    actions.onSettingsChanged()
                    close()
                }
            } else FieldEditor(field, close)
        })
    } else {
        SummaryRow(
            label = stringResource(R.string.role_settings_json),
            summary = settings.json,
            summaryLines = 3,
            summaryStyle = MaterialTheme.typography.bodyMedium.monospace(),
            index = 0,
            count = 1,
            onClick = onOpenJson,
            enabled = enabled,
        )
    }
}

/** **Edit as JSON** or **Edit as fields**, in the overflow menu. */
@Composable
private fun SettingsMenu(settings: RoleSettings, enabled: Boolean, actions: RoleEditorActions, onOpenJson: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more_options))
        }
        GroupedMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val fields = settings.form != null
            MenuGroup(0, 1) {
                MenuItem(
                    text = stringResource(if (fields) R.string.edit_as_json else R.string.edit_as_fields),
                    icon = if (fields) R.drawable.ic_code else R.drawable.ic_tune,
                    index = 0,
                    count = 1,
                    enabled = enabled,
                    onClick = {
                        expanded = false
                        actions.onShowFields(!fields)
                        // The JSON opens at once. When the fields cannot be left, the problem shows instead.
                        if (fields && settings.form == null) onOpenJson()
                    },
                )
            }
        }
    }
}

@Composable
private fun DeleteDialog(editing: RoleEditing, actions: RoleEditorActions) {
    val edit = editing.edit
    val title = editing.title ?: edit.name.orEmpty()
    AlertDialog(
        onDismissRequest = actions.onDismissDelete,
        properties = DialogProperties(dismissOnBackPress = !edit.deleting, dismissOnClickOutside = !edit.deleting),
        title = { Text(stringResource(R.string.delete_role_title, title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.delete_role_text, edit.name.orEmpty()))
                editing.deleteMessage?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    )
                }
            }
        },
        confirmButton = {
            DeleteButton(stringResource(deleteLabel(edit)), actions.onDelete, enabled = !edit.deleting)
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissDelete, enabled = !edit.deleting) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private const val MAX_DESCRIPTION_LENGTH = 2000
