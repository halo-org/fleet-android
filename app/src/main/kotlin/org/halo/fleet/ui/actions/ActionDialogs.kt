package org.halo.fleet.ui.actions

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import org.halo.fleet.R
import org.halo.fleet.ui.FocusWithKeyboard
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.MAX_TITLE_LENGTH
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.DeleteButton
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.scrollableDialog

/**
 * The open dialog of [actions], when it belongs here: in the screen of
 * [agent] for dialogs its menu opened, or in the list, with [agent] null,
 * for dialogs a long-press opened. [working] says the agent is running
 * work that deleting it would stop.
 */
@Composable
fun ActionDialogs(
    actions: AgentActions,
    agents: Agents,
    roleTitles: Map<String, String>,
    agent: String?,
    working: Boolean,
    onSnooze: (until: Long) -> Unit,
) {
    val dialog = actions.dialog ?: return
    if (if (agent == null) !dialog.fromList else dialog.fromList || dialog.agent != agent) return
    val properties = DialogProperties(dismissOnBackPress = !actions.busy, dismissOnClickOutside = !actions.busy)
    when (dialog) {
        is ActionDialog.Rename -> actions.rename?.let { edit ->
            RenameDialog(edit, onSave = actions::saveTitle, onReload = actions::reloadTitle, onDismiss = actions::dismiss, properties)
        }
        is ActionDialog.Snooze -> SnoozeDialog(
            message = actions.snoozeMessage,
            writing = actions.writing,
            onSnooze = onSnooze,
            onDismiss = actions::dismiss,
            properties = properties,
        )
        is ActionDialog.Delete -> {
            val summary = agents[dialog.agent]
            val title = summary?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
                ?: stringResource(R.string.agent_fallback_title, dialog.agent.takeLast(6))
            DeleteDialog(
                title = title,
                working = working || (summary as? RootSummary)?.inbox == Inbox.BUSY,
                deletion = actions.deletion(dialog.agent) ?: return,
                onDelete = { actions.delete(dialog.agent) },
                onDismiss = actions::dismiss,
                properties = properties,
            )
        }
    }
}

/**
 * **Rename agent**: a one-line title field that starts with the current
 * title selected. A save whose outcome is unknown locks the field until it
 * is retried, and a conflict offers **Load current title** when the title
 * could not be read again.
 */
@Composable
fun RenameDialog(
    edit: TitleEdit,
    onSave: () -> Unit,
    onReload: () -> Unit,
    onDismiss: () -> Unit,
    properties: DialogProperties = DialogProperties(),
) {
    val focus = remember { FocusRequester() }
    val locked = edit.saving || edit.operation != null
    AlertDialog(
        modifier = Modifier.scrollableDialog(),
        onDismissRequest = onDismiss,
        properties = properties,
        title = { Text(stringResource(R.string.rename_title)) },
        text = {
            FocusWithKeyboard(focus, key = edit)
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    state = edit.field,
                    label = { Text(stringResource(R.string.title_label)) },
                    supportingText = { Text(stringResource(R.string.title_help)) },
                    enabled = !locked,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    inputTransformation = InputTransformation.maxLength(MAX_TITLE_LENGTH),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    onKeyboardAction = { onSave() },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                edit.message?.let { DialogError(it) }
                if (edit.conflict) {
                    OutlinedButton(onClick = onReload, enabled = !edit.saving) { Text(stringResource(R.string.title_load_current)) }
                }
            }
        },
        confirmButton = {
            Button(onClick = onSave, enabled = !edit.saving && !edit.conflict) {
                Text(
                    stringResource(
                        when {
                            edit.saving -> R.string.title_saving
                            edit.operation != null -> R.string.title_retry
                            else -> R.string.title_save
                        },
                    ),
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = {
                        edit.field.clearText()
                        focus.requestFocus()
                    },
                    enabled = !locked,
                ) { Text(stringResource(R.string.title_clear)) }
                TextButton(onClick = onDismiss, enabled = !edit.saving) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/**
 * **Snooze** until a chosen date and time, which starts at the next full
 * hour. Dates before today cannot be picked, and a time that is not in the
 * future is refused when snoozing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnoozeDialog(
    message: String?,
    writing: Boolean,
    onSnooze: (until: Long) -> Unit,
    onDismiss: () -> Unit,
    properties: DialogProperties = DialogProperties(),
) {
    val clock = LocalClock.current
    val zone = clock.zone
    var until by rememberSaveable { mutableLongStateOf(nextFullHour(clock.millis(), zone)) }
    var picking by rememberSaveable { mutableStateOf<Picking?>(null) }
    val chosen = Instant.ofEpochMilli(until).atZone(zone)
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    AlertDialog(
        modifier = Modifier.scrollableDialog(),
        onDismissRequest = onDismiss,
        properties = properties,
        title = { Text(stringResource(R.string.snooze_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.snooze_until), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(chosen)
                    val time = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, if (is24Hour) "Hm" else "hm"), locale)
                        .format(chosen)
                    PickerButton(R.drawable.ic_calendar, date, stringResource(R.string.snooze_date, date), enabled = !writing) {
                        picking = Picking.Date
                    }
                    PickerButton(R.drawable.ic_schedule, time, stringResource(R.string.snooze_time, time), enabled = !writing) {
                        picking = Picking.Time
                    }
                }
                message?.let { DialogError(it) }
            }
        },
        confirmButton = {
            Button(onClick = { onSnooze(until) }, enabled = !writing) { Text(stringResource(R.string.snooze_agent)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !writing) { Text(stringResource(R.string.cancel)) } },
    )
    when (picking) {
        Picking.Date -> {
            val today = Instant.ofEpochMilli(clock.millis()).atZone(zone).toLocalDate()
            val state = rememberDatePickerState(
                initialSelectedDateMillis = chosen.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
                selectableDates = remember(today) {
                    object : SelectableDates {
                        override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                            !Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate().isBefore(today)

                        override fun isSelectableYear(year: Int): Boolean = year >= today.year
                    }
                },
            )
            DatePickerDialog(
                onDismissRequest = { picking = null },
                confirmButton = {
                    TextButton(
                        onClick = {
                            state.selectedDateMillis?.let { millis ->
                                val day = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                                until = day.atTime(chosen.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
                            }
                            picking = null
                        },
                    ) { Text(stringResource(R.string.ok)) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.cancel)) } },
            ) { DatePicker(state) }
        }
        Picking.Time -> {
            val state = rememberTimePickerState(initialHour = chosen.hour, initialMinute = chosen.minute, is24Hour = is24Hour)
            TimePickerDialog(
                onDismissRequest = { picking = null },
                title = { Text(stringResource(R.string.snooze_until)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val day: LocalDate = chosen.toLocalDate()
                            until = day.atTime(LocalTime.of(state.hour, state.minute)).atZone(zone).toInstant().toEpochMilli()
                            picking = null
                        },
                    ) { Text(stringResource(R.string.ok)) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.cancel)) } },
            ) { TimePicker(state) }
        }
        null -> Unit
    }
}

private enum class Picking { Date, Time }

@Composable
private fun PickerButton(icon: Int, text: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = description },
        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Text(text, modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
    }
}

/**
 * Confirms deleting an agent, its subagents and their history. The text
 * says when running work will stop, and changes as the agent does. A
 * deletion under way shows as such, and the dialog stays until it ends.
 */
@Composable
fun DeleteDialog(
    title: String,
    working: Boolean,
    deletion: AgentDeletion,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    properties: DialogProperties = DialogProperties(),
) {
    val cancel = remember { FocusRequester() }
    LaunchedEffect(Unit) { cancel.requestFocus() }
    AlertDialog(
        modifier = Modifier.scrollableDialog(),
        onDismissRequest = onDismiss,
        properties = properties,
        icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
        title = { Text(stringResource(R.string.delete_title, title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (working) R.string.delete_text_working else R.string.delete_text))
                deletion.message?.let { DialogError(it) }
            }
        },
        confirmButton = {
            DeleteButton(
                stringResource(
                    when (deletion.label) {
                        DeleteLabel.Delete -> R.string.delete_agent
                        DeleteLabel.Deleting -> R.string.delete_deleting
                        DeleteLabel.Retry -> R.string.delete_retry
                    },
                ),
                onDelete,
                enabled = !deletion.deleting,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !deletion.deleting, modifier = Modifier.focusRequester(cancel)) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun DialogError(message: String) {
    Text(
        message,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
    )
}
