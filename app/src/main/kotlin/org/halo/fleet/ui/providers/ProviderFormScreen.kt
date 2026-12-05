package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.AccessReview
import org.halo.fleet.providers.ChoiceFields
import org.halo.fleet.providers.ConfigForm
import org.halo.fleet.providers.ProviderForm
import org.halo.fleet.providers.accessLines
import org.halo.fleet.ui.form.FieldList
import org.halo.fleet.ui.form.locked
import org.halo.fleet.ui.trace.monospace

/**
 * The form that adds or edits a provider: its name when new, its plugin,
 * its config as the plugin's schema lays it out, and once reviewed, the
 * access it will be granted. The top app bar's action reviews, then saves.
 */
@Composable
fun ProviderFormScreen(
    title: String,
    form: ProviderForm?,
    missing: String?,
    load: ListsLoad,
    onSubmit: () -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reviewed = form?.reviewed
    val action = form?.let {
        stringResource(
            when {
                it.busy && reviewed != null -> R.string.saving
                it.busy -> R.string.checking
                reviewed == null -> R.string.review_access
                it.editing -> R.string.save
                else -> R.string.create
            },
        )
    }
    FormScaffold(
        title = title,
        action = action,
        actionEnabled = form?.canSubmit == true,
        onAction = onSubmit,
        changed = form?.changed == true,
        onClose = onClose,
        error = form?.error ?: load.alert,
        modifier = modifier,
        status = if (form == null) {
            { FormStatus(missing, load, onRetry) }
        } else {
            null
        },
    ) {
        if (form == null) return@FormScaffold
        FollowFocus(form.focusRequest)
        Column(Modifier.locked(form.disabled), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (!form.editing) NameField(form.name, form::rename, Modifier.focusRequester(form.nameFocus))
            PluginField(form)
            form.config?.let { ConfigFields(it) }
            reviewed?.let { Review(it) }
        }
    }
}

/** A name for something new, which cannot be changed later. */
@Composable
fun NameField(name: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = name,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.form_name)) },
        supportingText = { Text(stringResource(R.string.form_name_help)) },
        singleLine = true,
        keyboardOptions = NameKeyboard,
        modifier = modifier.fillMaxWidth(),
    )
}

/** A name's keyboard: plain letters, as typed. */
val NameKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Ascii,
)

/** The plugin: fixed when editing, and chosen among the loaded plugins when adding. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginField(form: ProviderForm) {
    val label = stringResource(R.string.provider_plugin)
    if (form.editing) {
        SectionCard(color = FormCardColor) { Labeled(label) { Text(form.plugin, style = MaterialTheme.typography.bodyLarge) } }
        return
    }
    if (form.available.isEmpty()) {
        Note(stringResource(R.string.no_plugins_loaded))
        return
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = form.plugin,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (plugin in form.available) {
                DropdownMenuItem(
                    text = { Text(plugin) },
                    onClick = {
                        form.choosePlugin(plugin)
                        expanded = false
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

/** The config's fields, with **Remove saved value** beside each saved secret. */
@Composable
private fun ConfigFields(config: ConfigForm) {
    if (config.unreadable) Note(stringResource(R.string.config_unreadable))
    FieldList(
        config.form,
        Modifier.fillMaxWidth(),
        locked = { config.isRemoved(it.name) },
        below = { field ->
            if (field.name in config.removable) {
                val label = stringResource(R.string.remove_saved_value_of, field.title)
                CheckRow(
                    stringResource(R.string.remove_saved_value),
                    checked = config.isRemoved(field.name),
                    onCheckedChange = { config.remove(field.name, it) },
                    modifier = Modifier.semantics { contentDescription = label },
                )
            }
        },
    )
}

/**
 * The access a provider will be granted, in plain words, with what it adds
 * and removes when editing, the directories and workspace providers to
 * choose, and the exact capabilities as JSON.
 */
@Composable
private fun Review(review: AccessReview) {
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(review) { bring.bringIntoView() }
    FollowFocus(review.focusRequest)
    LaunchedEffect(review.focusRequest) {
        if (review.focusRequest != null) bring.bringIntoView()
    }
    Column(Modifier.bringIntoViewRequester(bring), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.provider_section_access),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (review.requirements == null) Note(stringResource(R.string.access_unknown_needs))
        review.capabilities?.let { capabilities ->
            SectionCard(color = FormCardColor) {
                AccessLines(accessLines(capabilities), stringResource(R.string.no_access_period))
                review.changes?.let {
                    AccessChangeList(
                        it,
                        stringResource(R.string.access_unchanged),
                        stringResource(R.string.access_added) to stringResource(R.string.access_removed),
                    )
                }
            }
        }
        ChoiceFieldsView(review.choices)
        Disclosure(stringResource(R.string.edit_as_json), review.showJson, onToggle = { review.showJson = it })
        if (review.showJson) {
            val label = stringResource(R.string.access_as_json)
            val problem = review.problem
            OutlinedTextField(
                value = review.json,
                onValueChange = review::editJson,
                textStyle = MaterialTheme.typography.bodyMedium.monospace(),
                minLines = 8,
                isError = problem != null,
                supportingText = problem?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(review.jsonFocus)
                    .semantics {
                        contentDescription = label
                        if (problem != null) error(problem)
                    },
            )
        }
    }
}

/** A field for each mount's server directory, and the providers to use workspaces from. */
@Composable
fun ChoiceFieldsView(choices: ChoiceFields) {
    for (mount in choices.mounts) {
        OutlinedTextField(
            value = mount.text,
            onValueChange = { choices.editMount(mount, it) },
            label = { Text(stringResource(R.string.mount_directory, mount.guest)) },
            placeholder = { Text(stringResource(R.string.mount_placeholder)) },
            supportingText = { Text(stringResource(if (mount.readOnly) R.string.mount_help_read_only else R.string.mount_help)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().focusRequester(mount.focus),
        )
    }
    val workspaces = choices.workspaces ?: return
    Labeled(stringResource(R.string.workspaces_from)) {
        if (workspaces.isEmpty()) {
            Note(stringResource(R.string.no_workspace_providers))
        } else {
            Column {
                for (provider in workspaces) {
                    CheckRow(provider, checked = choices.isChosen(provider), onCheckedChange = { choices.choose(provider, it) })
                }
            }
        }
    }
}
