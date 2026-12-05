package org.halo.fleet.ui.form

import org.halo.fleet.ui.toggled
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.form.ChoiceControl
import org.halo.fleet.form.EntriesControl
import org.halo.fleet.form.Entry
import org.halo.fleet.form.Field
import org.halo.fleet.form.FieldForm
import org.halo.fleet.form.GroupControl
import org.halo.fleet.form.OptionsControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.ToggleControl

/**
 * A form's fields as a group of settings rows, as in Settings: what each is,
 * with its control beside it where there is room and below it otherwise.
 * Shows nothing when the form has no fields. A top-level field is [locked]
 * while it must stay as it is, and [below] adds what follows its control,
 * such as an option. Rows take [color], one step from the page behind them.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FieldList(
    form: FieldForm,
    modifier: Modifier = Modifier,
    locked: (Field) -> Boolean = { false },
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    below: @Composable (Field) -> Unit = {},
) {
    if (form.fields.isEmpty()) return
    FocusRequests(form)
    BoxWithConstraints(modifier) {
        val beside = maxWidth >= BesideMinWidth && LocalDensity.current.fontScale < 1.5f
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            form.fields.forEachIndexed { index, field ->
                key(field) {
                    Surface(
                        color = color,
                        shape = ListItemDefaults.segmentedShapes(index, form.fields.size).shape,
                    ) {
                        FieldBlock(field, beside, locked(field), below)
                    }
                }
            }
        }
    }
}

/** Keeps touches and focus out of fields that must stay as they are, and shows them dimmed. */
fun Modifier.locked(locked: Boolean): Modifier = if (!locked) {
    this
} else {
    alpha(0.6f)
        .focusProperties { onEnter = { cancelFocusChange() } }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
}

/**
 * Fields one under another on a page of their own, set apart by space
 * rather than containers. A group's fields follow its title as a heading.
 */
@Composable
internal fun FieldStack(fields: List<Field>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val beside = maxWidth >= BesideMinWidth && LocalDensity.current.fontScale < 1.5f
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            fields.forEach { field ->
                key(field) {
                    val control = field.control
                    if (control is GroupControl) GroupSection(field, control) else FieldBlock(field, beside, locked = false, below = {})
                }
            }
        }
    }
}

/** A group within a page: its title as a heading, then its fields. */
@Composable
private fun GroupSection(field: Field, control: GroupControl) {
    Column(Modifier.padding(top = 12.dp)) {
        Row(Modifier.padding(horizontal = 16.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                field.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (field.resettable) ResetButton(field)
        }
        field.description?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        FieldProblem(field, Modifier.padding(horizontal = 16.dp))
        FieldStack(control.fields)
    }
}

private val BesideMinWidth = 480.dp
private val BesideControlWidth = 220.dp

@Composable
private fun FieldRows(
    fields: List<Field>,
    beside: Boolean,
    locked: (Field) -> Boolean = { false },
    below: @Composable (Field) -> Unit = {},
) {
    Column {
        fields.forEachIndexed { index, field ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            key(field) { FieldBlock(field, beside, locked(field), below) }
        }
    }
}

@Composable
private fun FieldBlock(field: Field, beside: Boolean, locked: Boolean, below: @Composable (Field) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        FieldRow(field, beside, Modifier.locked(locked))
        below(field)
    }
}

@Composable
private fun FieldRow(field: Field, beside: Boolean, modifier: Modifier) {
    val control = field.control
    Column(modifier) {
        when {
            control is ToggleControl -> ToggleRow(field, control)
            beside && (control is ChoiceControl || (control is TextControl && !control.multiline)) -> Row {
                FieldText(field, Modifier.weight(1f).padding(end = 16.dp), hint = true)
                FieldControl(field, beside, Modifier.width(BesideControlWidth))
            }
            else -> {
                FieldText(field, hint = false)
                Spacer(Modifier.height(8.dp))
                FieldControl(field, beside, Modifier.fillMaxWidth())
                FieldHint(field)
            }
        }
        FieldProblem(field, Modifier.padding(top = 6.dp))
    }
}

/** The field's title, with Required or Reset, and its description. */
@Composable
private fun FieldText(field: Field, modifier: Modifier = Modifier, hint: Boolean) {
    Column(modifier) {
        Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                field.title,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            if (field.missing) {
                Text(
                    stringResource(R.string.field_required),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (field.resettable) {
                val label = stringResource(R.string.field_reset_named, field.title)
                TextButton(
                    onClick = field::reset,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .height(32.dp)
                        .semantics { contentDescription = label },
                ) {
                    Text(stringResource(R.string.field_reset), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        field.description?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (hint) FieldHint(field)
    }
}

@Composable
internal fun FieldHint(field: Field) {
    field.hint?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** A switch on the right of its row. The whole row toggles it. */
@Composable
private fun ToggleRow(field: Field, control: ToggleControl) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier
            .focusRequester(field.focus)
            .toggleable(control.checked, role = Role.Switch) {
                haptics.toggled(it)
                control.toggle(it)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FieldText(field, Modifier.weight(1f).padding(end = 16.dp), hint = true)
        Switch(checked = control.checked, onCheckedChange = null)
    }
}

@Composable
private fun FieldControl(field: Field, beside: Boolean, modifier: Modifier) {
    when (val control = field.control) {
        is ChoiceControl -> ChoiceField(field, control, modifier)
        is OptionsControl -> OptionChips(field, control, modifier)
        is TextControl -> TextControlField(field, control, modifier)
        is GroupControl -> Nested(modifier) { FieldRows(control.fields, beside) }
        is EntriesControl -> EntryList(field, control, beside, modifier)
        is ToggleControl -> Unit
    }
}

/** Any of the listed values, as chips that each stay chosen until tapped again. */
@Composable
private fun OptionChips(field: Field, control: OptionsControl, modifier: Modifier) {
    FlowRow(
        modifier.semantics { isTraversalGroup = true },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        control.labels.forEachIndexed { index, label ->
            val checked = control.isChecked(index)
            FilterChip(
                selected = checked,
                onClick = { control.check(index, !checked) },
                label = { Text(label) },
                leadingIcon = if (checked) {
                    { Icon(painterResource(R.drawable.ic_check), null, Modifier.size(FilterChipDefaults.IconSize)) }
                } else {
                    null
                },
                modifier = if (index == 0) Modifier.focusRequester(field.focus) else Modifier,
            )
        }
    }
}

/** Fields inside another field, such as an object's properties. */
@Composable
private fun Nested(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        content = content,
    )
}

/** Objects in a list or by name, each with its fields and a remove button, and **Add**. */
@Composable
private fun EntryList(field: Field, control: EntriesControl, beside: Boolean, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        control.entries.forEachIndexed { index, entry ->
            key(entry.id) { EntryCard(field, control, entry, index, beside) }
        }
        val addLabel = stringResource(R.string.field_add_to, field.title)
        TextButton(
            onClick = control::add,
            modifier = Modifier
                .focusRequester(field.focus)
                .semantics { contentDescription = addLabel },
        ) {
            Icon(painterResource(R.drawable.ic_add), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.field_add))
        }
    }
}

@Composable
private fun EntryCard(field: Field, control: EntriesControl, entry: Entry, index: Int, beside: Boolean) {
    val label = control.label(index)
    Nested(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }) {
        Column {
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (control.named) {
                    EntryNameField(field, entry, Modifier.weight(1f).padding(vertical = 8.dp))
                } else {
                    Text(
                        label,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                }
                val removeLabel = stringResource(R.string.field_remove, label)
                IconButton(
                    onClick = { control.remove(entry) },
                    modifier = Modifier.focusRequester(entry.removeFocus),
                ) {
                    Icon(painterResource(R.drawable.ic_close), removeLabel)
                }
            }
            if (entry.fields.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FieldRows(entry.fields, beside)
        }
    }
}

@Composable
internal fun EntryNameField(field: Field, entry: Entry, modifier: Modifier) {
    val description = stringResource(R.string.field_entry_name, field.title)
    Column(modifier) {
        PlainTextField(
            value = entry.name,
            onValueChange = entry::rename,
            placeholder = stringResource(R.string.field_name_placeholder),
            isError = entry.nameProblem != null,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(entry.nameFocus)
                .semantics { contentDescription = description },
        )
        entry.nameProblem?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .padding(top = 6.dp)
                    .clearAndSetSemantics { contentDescription = it; liveRegion = LiveRegionMode.Assertive },
            )
        }
    }
}
