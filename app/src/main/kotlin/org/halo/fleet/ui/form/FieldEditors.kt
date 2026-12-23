package org.halo.fleet.ui.form

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.MenuItem
import org.halo.fleet.ui.MenuGroup
import org.halo.fleet.ui.GroupedMenu
import org.halo.fleet.form.ChoiceControl
import org.halo.fleet.form.EntriesControl
import org.halo.fleet.form.Entry
import org.halo.fleet.form.Field
import org.halo.fleet.form.FieldForm
import org.halo.fleet.form.GroupControl
import org.halo.fleet.form.OptionsControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.ToggleControl
import org.halo.fleet.form.owns
import org.halo.fleet.form.parts
import org.halo.fleet.form.problemInside
import org.halo.fleet.form.summary

/**
 * Saved secrets that a form keeps unless something new is typed: those
 * [named] can be marked for removal with [remove], which [isRemoved] tells.
 */
class SavedSecrets(val named: Set<String>, val isRemoved: (String) -> Boolean, val remove: (String, Boolean) -> Unit)

/**
 * A field as a settings row: its title and its value in a line, or its
 * problem. A switch toggles in its row. Anything else opens its editor
 * with [onOpen]. A saved secret says whether it is kept, replaced or
 * removed, without showing it.
 */
@Composable
fun FieldSettingRow(
    field: Field,
    index: Int,
    count: Int,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    secrets: SavedSecrets? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
) {
    val control = field.control
    if (control is ToggleControl) {
        SwitchRow(
            label = field.title,
            checked = control.checked,
            onCheckedChange = control::toggle,
            index = index,
            count = count,
            modifier = modifier,
            summary = field.description,
            enabled = enabled,
            containerColor = containerColor,
        )
    } else {
        val secret = secrets?.takeIf { field.name in it.named }
        SummaryRow(
            label = field.title,
            summary = when {
                secret == null -> field.summary
                secret.isRemoved(field.name) -> stringResource(R.string.secret_removed)
                field.empty -> stringResource(R.string.secret_kept)
                else -> stringResource(R.string.secret_changed)
            },
            index = index,
            count = count,
            onClick = onOpen,
            modifier = modifier,
            enabled = enabled,
            problem = field.problemInside,
            containerColor = containerColor,
        )
    }
}

/**
 * The [fields] of a form, all of them unless given, as one group of
 * settings rows, each opening its editor. When the form asks for focus on
 * one of them, its row takes it. [secrets] are offered for removal in
 * their editors.
 */
@Composable
fun FieldSettingRows(
    form: FieldForm,
    modifier: Modifier = Modifier,
    editor: @Composable (Field, () -> Unit) -> Unit = { field, close -> FieldEditor(field, close) },
    fields: List<Field> = form.fields,
    enabled: Boolean = true,
    secrets: SavedSecrets? = null,
    containerColor: Color = MaterialTheme.colorScheme.surface,
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val rows = remember(fields) { fields.associateWith { FocusRequester() } }
    LaunchedEffect(form.focusRequest, open) {
        val request = form.focusRequest ?: return@LaunchedEffect
        if (open != null) return@LaunchedEffect
        val row = fields.find { it.owns(request.target) }?.let(rows::get) ?: return@LaunchedEffect
        withFrameNanos { }
        if (runCatching { row.requestFocus() }.getOrDefault(false)) form.focused(request)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        fields.forEachIndexed { index, field ->
            key(field) {
                FieldSettingRow(
                    field,
                    index,
                    fields.size,
                    onOpen = { open = field.name },
                    modifier = Modifier.focusRequester(rows.getValue(field)),
                    enabled = enabled,
                    secrets = secrets,
                    containerColor = containerColor,
                )
            }
        }
    }
    fields.find { it.name == open }?.let { field ->
        val secret = secrets?.takeIf { field.name in it.named }
        val control = field.control
        if (secret != null && control is TextControl && !control.multiline) {
            SecretDialog(field, control, secret, onClose = { open = null })
        } else {
            editor(field) { open = null }
        }
    }
}

/**
 * Moves focus where [form] asks, once what is to take it is laid out, such
 * as the field with a problem or a new entry.
 */
@Composable
fun FocusRequests(form: FieldForm) {
    LaunchedEffect(form.focusRequest) {
        val request = form.focusRequest ?: return@LaunchedEffect
        // What takes focus attaches in the frame after it is shown.
        withFrameNanos { }
        if (runCatching { request.target.requestFocus() }.getOrDefault(false)) form.focused(request)
    }
}

/** Whether a field is edited in a dialog: one value, rather than long text, a group or a list. */
val Field.editsInDialog: Boolean
    get() = when (val control = control) {
        is ChoiceControl, is OptionsControl -> true
        is TextControl -> !control.multiline
        else -> false
    }

/**
 * The editor of [field]: a dialog for one value, which Cancel puts back,
 * or a page for long text, a group or a list, which edits in place.
 */
@Composable
fun FieldEditor(field: Field, onClose: () -> Unit) {
    when (val control = field.control) {
        is ChoiceControl -> ChoiceDialog(field, control, onClose)
        is OptionsControl -> ValueDialog(field, onClose) { OptionsList(control) }
        is TextControl -> if (control.multiline) {
            TextPage(field, control, onClose)
        } else {
            ValueDialog(field, onClose) {
                TextControlField(field, control, Modifier.fillMaxWidth())
                FieldHint(field)
            }
        }
        is GroupControl -> FieldPage(field, onClose) { padding ->
            PageColumn(padding) {
                PageDescription(field)
                FieldStack(control.fields)
            }
        }
        is EntriesControl -> EntriesPage(field, control, onClose)
        is ToggleControl -> Unit
    }
}

/** A dialog for one value, with Reset while there is one to leave out, Cancel, which puts it back, and OK. */
@Composable
private fun ValueDialog(field: Field, onClose: () -> Unit, content: @Composable () -> Unit) {
    val restore = remember(field) { field.snapshot() }
    val cancel = {
        restore()
        onClose()
    }
    FocusRequests(field.form)
    LaunchedEffect(field) {
        // A text field takes focus at once, so the keyboard comes up as in system settings.
        if (field.control is TextControl) {
            withFrameNanos { }
            runCatching { field.focus.requestFocus() }
        }
    }
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(field.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                field.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                content()
                FieldProblem(field)
            }
        },
        confirmButton = {
            TextButton(onClick = { if (field.check()) onClose() }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            Row {
                if (field.resettable) ResetButton(field)
                TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/**
 * A saved secret: a new value to replace it, or **Remove saved value**,
 * which leaves the field as it is but removes the secret on saving. Cancel
 * puts both back.
 */
@Composable
private fun SecretDialog(field: Field, control: TextControl, secrets: SavedSecrets, onClose: () -> Unit) {
    val restore = remember(field) { field.snapshot() }
    val wasRemoved = remember(field) { secrets.isRemoved(field.name) }
    val removed = secrets.isRemoved(field.name)
    val cancel = {
        restore()
        if (secrets.isRemoved(field.name) != wasRemoved) secrets.remove(field.name, wasRemoved)
        onClose()
    }
    FocusRequests(field.form)
    LaunchedEffect(field) {
        if (!removed) {
            withFrameNanos { }
            runCatching { field.focus.requestFocus() }
        }
    }
    val toggleLabel = stringResource(if (removed) R.string.keep_saved_value_of else R.string.remove_saved_value_of, field.title)
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text(field.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                field.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                TextControlField(field, control, Modifier.fillMaxWidth().locked(removed))
                FieldProblem(field)
                TextButton(
                    onClick = { secrets.remove(field.name, !removed) },
                    colors = if (removed) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.semantics { contentDescription = toggleLabel },
                ) {
                    Text(stringResource(if (removed) R.string.keep_saved_value else R.string.remove_saved_value))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (removed || field.empty || field.check()) onClose() }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/** One of the values, or the default, as radio buttons. Choosing one closes the dialog. */
@Composable
private fun ChoiceDialog(field: Field, control: ChoiceControl, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(field.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                field.description?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp))
                }
                Column(Modifier.selectableGroup()) {
                    ChoiceOption(control.defaultLabel, control.selected == -1) {
                        control.select(-1)
                        onClose()
                    }
                    control.labels.forEachIndexed { index, label ->
                        ChoiceOption(label, control.selected == index) {
                            control.select(index)
                            onClose()
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ChoiceOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
}

/** Any of the values, as checkboxes. */
@Composable
private fun OptionsList(control: OptionsControl) {
    Column {
        control.labels.forEachIndexed { index, label ->
            val checked = control.isChecked(index)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(checked, role = Role.Checkbox) { control.check(index, it) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
            }
        }
    }
}

/** Long text, a list with an item to a line, or JSON, over the whole window. Leaving it checks what was typed. */
@Composable
private fun TextPage(field: Field, control: TextControl, onClose: () -> Unit) {
    val close = {
        if (!field.empty) field.check()
        onClose()
    }
    FieldPage(field, close, containerColor = MaterialTheme.colorScheme.surface) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PageDescription(field, inset = false)
            TextControlField(field, control, Modifier.fillMaxWidth().heightIn(min = 240.dp))
            FieldHint(field)
            FieldProblem(field)
        }
    }
}

/** A page for a field, titled with it, with Reset in its overflow menu while it holds a value to leave out. */
@Composable
private fun FieldPage(
    field: Field,
    onClose: () -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    content: @Composable (PaddingValues) -> Unit,
) {
    FocusedPage(
        title = field.title,
        onBack = onClose,
        containerColor = containerColor,
        actions = { if (field.resettable) ResetMenu(field) },
    ) { padding ->
        FocusRequests(field.form)
        content(padding)
    }
}

@Composable
private fun PageColumn(padding: PaddingValues, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) { content() }
}

@Composable
private fun PageDescription(field: Field, inset: Boolean = true) {
    val modifier = if (inset) Modifier.padding(horizontal = 16.dp, vertical = 8.dp) else Modifier
    field.description?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
    }
}

/**
 * Objects in a list or by name as rows, each opening its own page, with
 * Add, which opens the new one.
 */
@Composable
private fun EntriesPage(field: Field, control: EntriesControl, onClose: () -> Unit) {
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    FieldPage(field, onClose, containerColor = MaterialTheme.colorScheme.surfaceContainer) { padding ->
        PageColumn(padding) {
            PageDescription(field)
            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                control.entries.forEachIndexed { index, entry ->
                    key(entry.id) {
                        // An entry in a list goes by its first value, as a contact by its name.
                        val parts = entry.parts
                        val named = control.named || parts.isEmpty()
                        SummaryRow(
                            label = if (named) entryLabel(control, entry, index) else parts.first(),
                            summary = (if (named) parts else parts.drop(1)).joinToString(" · "),
                            index = index,
                            count = control.entries.size,
                            onClick = { open = entry.id },
                            // Focus moves to the next entry after one is removed.
                            modifier = Modifier.focusRequester(entry.removeFocus),
                            problem = entry.problemInside,
                        )
                    }
                }
            }
            val addLabel = stringResource(R.string.field_add_to, field.title)
            TextButton(
                onClick = {
                    control.add()
                    open = control.entries.last().id
                },
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .focusRequester(field.focus)
                    .semantics { contentDescription = addLabel },
            ) {
                Icon(painterResource(R.drawable.ic_add), null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.field_add))
            }
        }
    }
    val index = control.entries.indexOfFirst { it.id == open }
    if (index >= 0) EntryPage(field, control, control.entries[index], index, onClose = { open = null })
}

private fun entryLabel(control: EntriesControl, entry: Entry, index: Int) =
    if (control.named) entry.name.ifBlank { control.label(index) } else control.label(index)

/** One entry: its name when entries are named, its fields, and Remove at the end. */
@Composable
private fun EntryPage(field: Field, control: EntriesControl, entry: Entry, index: Int, onClose: () -> Unit) {
    FocusedPage(title = entryLabel(control, entry, index), onBack = onClose, containerColor = MaterialTheme.colorScheme.surface) { padding ->
        FocusRequests(field.form)
        PageColumn(padding) {
            if (control.named) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.field_name_placeholder), style = MaterialTheme.typography.bodyLarge)
                    EntryNameField(field, entry, Modifier.fillMaxWidth())
                }
            }
            FieldStack(entry.fields)
            val removeLabel = stringResource(R.string.field_remove, control.label(index))
            TextButton(
                onClick = {
                    onClose()
                    control.remove(entry)
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp).semantics { contentDescription = removeLabel },
            ) {
                Text(stringResource(R.string.field_remove_entry))
            }
        }
    }
}

/** **Reset** in an overflow menu, quieter than a button for something that empties a whole page. */
@Composable
private fun ResetMenu(field: Field) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more_options))
        }
        GroupedMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MenuGroup(0, 1) {
                MenuItem(
                    text = stringResource(R.string.field_reset_named, field.title),
                    icon = R.drawable.ic_refresh,
                    index = 0,
                    count = 1,
                    onClick = {
                        expanded = false
                        field.reset()
                    },
                )
            }
        }
    }
}

@Composable
internal fun ResetButton(field: Field, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.field_reset_named, field.title)
    TextButton(onClick = field::reset, modifier = modifier.semantics { contentDescription = label }) {
        Text(stringResource(R.string.field_reset))
    }
}

/** A field's problem, announced as it appears. */
@Composable
internal fun FieldProblem(field: Field, modifier: Modifier = Modifier) {
    field.problem?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Assertive },
        )
    }
}
