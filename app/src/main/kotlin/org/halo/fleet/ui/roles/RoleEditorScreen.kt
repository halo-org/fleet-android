package org.halo.fleet.ui.roles

import org.halo.fleet.ui.toggled
import androidx.compose.ui.platform.LocalHapticFeedback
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
import org.halo.fleet.roles.RoleEdit
import org.halo.fleet.roles.RoleFields
import org.halo.fleet.roles.RoleSettings
import org.halo.fleet.sync.MAX_TITLE_LENGTH
import org.halo.fleet.ui.form.FieldList
import org.halo.fleet.ui.form.locked
import org.halo.fleet.ui.trace.monospace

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
)

/**
 * The role editor, full screen: a field for each setting, and Save in the
 * top app bar. Closing it or going back with unsaved changes asks before
 * discarding them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoleEditorScreen(isNew: Boolean, state: PageLoad<RoleEditing>, actions: RoleEditorActions, modifier: Modifier = Modifier) {
    val editing = (state as? PageLoad.Loaded)?.value
    val edit = editing?.edit
    var askingDiscard by rememberSaveable { mutableStateOf(false) }
    val close = { if (edit?.changed == true) askingDiscard = true else actions.onDiscard() }
    BackHandler(enabled = edit?.changed == true) { askingDiscard = true }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val title = when {
        isNew -> stringResource(R.string.new_role)
        editing?.title != null -> stringResource(R.string.edit_role_named, editing.title)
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
    Scaffold(
        modifier = modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = close) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cancel))
                    }
                },
                actions = { if (edit != null) SaveButton(edit, isNew, actions.onSave, Modifier.focusRequester(saveFocus)) },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = { editing?.let { StatusBar(it, actions.onReload, reloadFocus) } },
    ) { padding ->
        if (editing == null) {
            val failed = (state as? PageLoad.Failed)?.notFound == true
            PageStatus(
                state,
                stringResource(if (failed) R.string.role_not_found else R.string.role_load_failed),
                actions.onRetry,
                Modifier.padding(padding),
            )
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
                EditorForm(editing, isNew, actions)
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
    TextButton(onClick = onSave, enabled = !edit.conflict && !deleting && !edit.saving, modifier = modifier.padding(end = 4.dp)) {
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditorForm(editing: RoleEditing, isNew: Boolean, actions: RoleEditorActions) {
    val edit = editing.edit
    val fields = edit.fields
    val enabled = !edit.locked
    Column(
        Modifier
            .widthIn(max = RoleContentWidth)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (editing.restored) RestoredNotice(actions.onDiscardRestored)
        if (isNew) {
            OutlinedTextField(
                value = fields.name,
                onValueChange = { actions.onEdit(fields.copy(name = it)) },
                label = { Text(stringResource(R.string.role_field_name)) },
                supportingText = { Text(stringResource(R.string.role_field_name_help)) },
                singleLine = true,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = fields.title,
            onValueChange = { actions.onEdit(fields.copy(title = it.take(MAX_TITLE_LENGTH))) },
            label = { Text(stringResource(R.string.role_field_title)) },
            singleLine = true,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = fields.description,
            onValueChange = { actions.onEdit(fields.copy(description = it.take(MAX_DESCRIPTION_LENGTH))) },
            label = { Text(stringResource(R.string.role_field_description)) },
            minLines = 2,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        HiddenSwitch(fields.hidden, enabled) { actions.onEdit(fields.copy(hidden = it)) }
        OutlinedTextField(
            value = fields.systemPrompt,
            onValueChange = { actions.onEdit(fields.copy(systemPrompt = it)) },
            label = { Text(stringResource(R.string.role_section_system_prompt)) },
            minLines = 6,
            enabled = enabled,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        SettingsEditor(editing.settings, enabled, actions)
        if (!isNew) {
            OutlinedButton(
                onClick = actions.onConfirmDelete,
                enabled = !edit.saving && !edit.deleting && edit.operation == null,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.padding(top = 8.dp, bottom = 24.dp),
            ) {
                Text(stringResource(deleteLabel(edit)))
            }
        }
    }
}

private fun deleteLabel(edit: RoleEdit) = when {
    edit.deleting -> R.string.deleting
    edit.deletion != null -> R.string.retry_delete
    else -> R.string.delete_role
}

@Composable
private fun RestoredNotice(onDiscard: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.role_draft_restored), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onDiscard) { Text(stringResource(R.string.discard)) }
        }
    }
}

@Composable
private fun HiddenSwitch(hidden: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(hidden, enabled = enabled, role = Role.Switch) {
                haptics.toggled(it)
                onChange(it)
            }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.role_field_hidden), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.role_field_hidden_help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = hidden, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * The settings as fields or as one JSON object. Switching keeps the view
 * when the other cannot show what this one holds, and says why.
 */
@Composable
private fun SettingsEditor(settings: RoleSettings, enabled: Boolean, actions: RoleEditorActions) {
    val form = settings.form
    LaunchedEffect(form) {
        if (form != null) snapshotFlow { form.edits }.drop(1).collect { actions.onSettingsChanged() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(stringResource(R.string.role_settings), Modifier.weight(1f))
            val asFields = stringResource(R.string.edit_as_fields)
            val asJson = stringResource(R.string.edit_as_json)
            SingleChoiceSegmentedButtonRow {
                SegmentedButton(
                    selected = form != null,
                    onClick = { actions.onShowFields(true) },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = asFields },
                ) { Text(stringResource(R.string.settings_fields)) }
                SegmentedButton(
                    selected = form == null,
                    onClick = { actions.onShowFields(false) },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = asJson },
                ) { Text(stringResource(R.string.settings_json)) }
            }
        }
        settings.problem?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
        }
        if (form != null) {
            FieldList(form, Modifier.fillMaxWidth().locked(!enabled))
        } else {
            OutlinedTextField(
                value = settings.json,
                onValueChange = {
                    settings.json = it
                    actions.onSettingsChanged()
                },
                label = { Text(stringResource(R.string.role_settings)) },
                textStyle = MaterialTheme.typography.bodyMedium.monospace(),
                minLines = 12,
                enabled = enabled,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier)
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
            TextButton(
                onClick = actions.onDelete,
                enabled = !edit.deleting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(deleteLabel(edit)))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissDelete, enabled = !edit.deleting) { Text(stringResource(R.string.cancel)) }
        },
    )
}

private const val MAX_DESCRIPTION_LENGTH = 2000
