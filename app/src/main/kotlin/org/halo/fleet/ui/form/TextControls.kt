package org.halo.fleet.ui.form

import android.text.format.DateFormat
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import org.halo.fleet.R
import org.halo.fleet.form.ChoiceControl
import org.halo.fleet.form.Field
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.TextInput
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/** One of the listed values, or the default, from a menu. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChoiceField(field: Field, control: ChoiceControl, modifier: Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val problem = field.problem
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = control.labels.getOrNull(control.selected) ?: control.defaultLabel,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            isError = problem != null,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            shape = FieldShape,
            colors = fieldColors(),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .focusRequester(field.focus)
                .semantics {
                    contentDescription = field.title
                    if (problem != null) error(problem)
                },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ChoiceItem(control.defaultLabel, control.selected == -1) {
                control.select(-1)
                expanded = false
            }
            control.labels.forEachIndexed { index, label ->
                ChoiceItem(label, control.selected == index) {
                    control.select(index)
                    expanded = false
                }
            }
        }
    }
}

@Composable
private fun ChoiceItem(label: String, chosen: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        trailingIcon = if (chosen) {
            { Icon(painterResource(R.drawable.ic_check), null) }
        } else {
            null
        },
        contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
    )
}

/**
 * A field of text, a number, a list with an item to a line, or JSON. Single
 * lines move on to the next field from the keyboard.
 */
@Composable
internal fun TextControlField(field: Field, control: TextControl, modifier: Modifier) {
    var revealed by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val input = control.input
    val problem = field.problem
    val trailing: (@Composable () -> Unit)? = when (input) {
        TextInput.Password -> {
            {
                val label = stringResource(if (revealed) R.string.field_hide else R.string.field_show, field.title)
                IconButton(onClick = { revealed = !revealed }) {
                    Icon(painterResource(if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility), label)
                }
            }
        }
        TextInput.Date, TextInput.Time -> {
            {
                val label = stringResource(if (input == TextInput.Date) R.string.field_choose_date else R.string.field_choose_time)
                IconButton(onClick = { picking = true }) {
                    Icon(painterResource(if (input == TextInput.Date) R.drawable.ic_calendar else R.drawable.ic_schedule), label)
                }
            }
        }
        else -> null
    }
    OutlinedTextField(
        value = control.text,
        onValueChange = control::edit,
        placeholder = control.placeholder.takeIf(String::isNotEmpty)?.let { { Text(it) } },
        singleLine = !control.multiline,
        minLines = when (input) {
            TextInput.Lines -> 2
            else -> if (control.multiline) 3 else 1
        },
        isError = problem != null,
        trailingIcon = trailing,
        shape = FieldShape,
        colors = fieldColors(),
        textStyle = if (input == TextInput.Json) {
            MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        } else {
            MaterialTheme.typography.bodyLarge
        },
        visualTransformation = if (input == TextInput.Password && !revealed) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = keyboardOptions(control),
        modifier = modifier
            .focusRequester(field.focus)
            .semantics {
                contentDescription = field.title
                if (problem != null) error(problem)
            },
    )
    if (picking) {
        if (input == TextInput.Date) {
            DateDialog(control.text, onPick = control::edit, onDismiss = { picking = false })
        } else {
            TimeDialog(control.text, onPick = control::edit, onDismiss = { picking = false })
        }
    }
}

private fun keyboardOptions(control: TextControl): KeyboardOptions {
    val next = if (control.multiline) ImeAction.Default else ImeAction.Next
    return when (control.input) {
        TextInput.Integer -> KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = next)
        TextInput.Number -> KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = next)
        TextInput.Email -> KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = next)
        TextInput.Uri -> KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = next)
        TextInput.Password ->
            KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = next)
        TextInput.Date, TextInput.Time ->
            KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false, imeAction = next)
        TextInput.Lines, TextInput.Json -> KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Default,
        )
        TextInput.Text -> KeyboardOptions(
            capitalization = if (control.multiline) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            imeAction = next,
        )
    }
}

/** A single-line field without a label of its own, such as an entry's name. */
@Composable
internal fun PlainTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isError: Boolean,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder) },
        singleLine = true,
        isError = isError,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
        shape = FieldShape,
        colors = fieldColors(),
        modifier = modifier,
    )
}

/**
 * A text field of a form's own, outside any schema, as a row like a
 * [FieldList]'s: its [title] and [description] above the input. Rows a
 * [ListItemDefaults.SegmentedGap] apart with [shapes] for their places
 * read as one group.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TextFieldRow(
    title: String,
    description: String,
    value: String,
    onValueChange: (String) -> Unit,
    keyboardOptions: KeyboardOptions,
    shapes: ListItemShapes,
    focusRequester: FocusRequester,
    placeholder: String? = null,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    Surface(color = color, shape = shapes.shape, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.heightIn(min = 32.dp).wrapContentHeight(Alignment.CenterVertically),
            )
            Text(description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = placeholder?.let { { Text(it) } },
                singleLine = true,
                keyboardOptions = keyboardOptions,
                shape = FieldShape,
                colors = fieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = title },
            )
        }
    }
}

/** Fields read as inputs set into their tonal rows: filled lighter, with a quiet outline until focused. */
@Composable
internal fun fieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = colors.surfaceContainerLowest,
        unfocusedContainerColor = colors.surfaceContainerLowest,
        disabledContainerColor = colors.surfaceContainerLowest,
        errorContainerColor = colors.surfaceContainerLowest,
        unfocusedBorderColor = colors.outlineVariant,
    )
}

internal val FieldShape: Shape
    @Composable get() = MaterialTheme.shapes.medium

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateDialog(text: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val initial = try {
        LocalDate.parse(text.trim()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
    val state = rememberDatePickerState(initialSelectedDateMillis = initial)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let {
                        onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString())
                    }
                    onDismiss()
                },
            ) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        DatePicker(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(text: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val initial = try {
        LocalTime.parse(text.trim())
    } catch (_: DateTimeParseException) {
        LocalTime.NOON
    }
    val state = rememberTimePickerState(
        initialHour = initial.hour,
        initialMinute = initial.minute,
        is24Hour = DateFormat.is24HourFormat(LocalContext.current),
    )
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.field_choose_time)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onPick(LocalTime.of(state.hour, state.minute).toString())
                    onDismiss()
                },
            ) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        TimePicker(state)
    }
}
