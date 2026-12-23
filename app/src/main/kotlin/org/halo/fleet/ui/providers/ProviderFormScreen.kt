package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.MenuItem
import org.halo.fleet.ui.MenuGroup
import org.halo.fleet.ui.GroupedMenu
import org.halo.fleet.providers.AccessReview
import org.halo.fleet.providers.ChoiceFields
import org.halo.fleet.providers.ConfigForm
import org.halo.fleet.providers.MountField
import org.halo.fleet.providers.ProviderForm
import org.halo.fleet.providers.accessLines
import org.halo.fleet.roles.string
import org.halo.fleet.ui.form.WorkspaceEditor
import org.halo.fleet.ui.form.FactRow
import org.halo.fleet.ui.form.FieldSettingRows
import org.halo.fleet.ui.form.FocusedPage
import org.halo.fleet.ui.form.SavedSecrets
import org.halo.fleet.ui.form.SummaryRow
import org.halo.fleet.ui.form.TextEditorPage
import org.halo.fleet.ui.form.TextValueDialog
import org.halo.fleet.ui.form.locked
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.ui.trace.monospace

/**
 * The form that adds or edits a provider, in two steps. First its name
 * when new, its plugin, and its configuration as rows from the plugin's
 * schema, required settings first; **Review access** asks Fleet what the
 * configuration needs. Then the review, over the form, shows the access to
 * grant and the choices it needs, with **Create** or **Save**.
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
    val reviewing = form != null && form.reviewing && reviewed != null
    FormScaffold(
        title = title,
        action = form?.let { stringResource(if (it.busy && reviewed == null) R.string.checking else R.string.review_access) },
        actionEnabled = form?.canSubmit == true,
        onAction = { if (reviewed != null) form.reviewing = true else onSubmit() },
        changed = form?.changed == true,
        onClose = onClose,
        error = if (reviewing) null else form?.error ?: load.alert,
        modifier = modifier,
        status = if (form == null) {
            { FormStatus(missing, load, onRetry) }
        } else {
            null
        },
    ) {
        if (form == null) return@FormScaffold
        FollowFocus(form.focusRequest)
        ProviderFields(form)
    }
    if (form != null && reviewed != null && form.reviewing) {
        ReviewPage(form, reviewed, error = form.error ?: load.alert, onSave = onSubmit, onBack = { form.reviewing = false })
    }
}

/** The provider's name when new and its plugin, then its configuration, required settings first. */
@Composable
private fun ColumnScope.ProviderFields(form: ProviderForm) {
    var naming by rememberSaveable { mutableStateOf(false) }
    val enabled = !form.busy && !form.disabled
    Column(Modifier.locked(form.disabled), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        val count = if (form.editing) 1 else 2
        if (!form.editing) {
            SummaryRow(
                label = stringResource(R.string.form_name),
                summary = form.name.ifBlank { stringResource(R.string.field_required) },
                index = 0,
                count = count,
                onClick = { naming = true },
                enabled = enabled,
                modifier = Modifier.padding(top = 8.dp).focusRequester(form.nameFocus),
            )
        }
        FactRow(
            label = stringResource(R.string.provider_plugin),
            value = form.plugin,
            index = count - 1,
            count = count,
            modifier = if (form.editing) Modifier.padding(top = 8.dp) else Modifier,
        )
        form.config?.let { ConfigRows(it, enabled) }
    }
    if (naming) {
        TextValueDialog(
            title = stringResource(R.string.form_name),
            value = form.name,
            onConfirm = form::rename,
            onDismiss = { naming = false },
            help = stringResource(R.string.form_name_help),
            keyboardOptions = NameKeyboard,
        )
    }
}

/** A name's keyboard: plain letters, as typed. */
val NameKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Ascii,
)

/** The config's settings: required ones, then the rest under **Optional**. Saved secrets can be kept, replaced or removed. */
@Composable
private fun ConfigRows(config: ConfigForm, enabled: Boolean) {
    val form = config.form
    val (required, optional) = remember(form) { form.fields.partition { it.required } }
    val secrets = remember(config) { SavedSecrets(config.removable, config::isRemoved, config::remove) }
    if (config.unreadable) {
        Text(
            stringResource(R.string.config_unreadable),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )
    }
    if (form.fields.isEmpty()) return
    val split = required.isNotEmpty() && optional.isNotEmpty()
    SectionHeading(stringResource(R.string.provider_section_configuration))
    FieldSettingRows(form, Modifier.fillMaxWidth(), fields = if (split) required else form.fields, enabled = enabled, secrets = secrets)
    if (split) {
        SectionHeading(stringResource(R.string.config_optional))
        FieldSettingRows(form, Modifier.fillMaxWidth(), fields = optional, enabled = enabled, secrets = secrets)
    }
}

/**
 * The access review over the form: what the provider will be granted, in
 * plain words with high-risk lines marked, what that changes when editing,
 * and a row for each choice it needs, which opens its editor. **Edit as
 * JSON** in the overflow menu edits the exact grant. Back returns to the
 * form, which keeps the review until something in it changes.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReviewPage(form: ProviderForm, review: AccessReview, error: String?, onSave: () -> Unit, onBack: () -> Unit) {
    FocusedPage(
        title = stringResource(R.string.review_access),
        onBack = onBack,
        actions = {
            Button(
                onClick = onSave,
                enabled = form.canSubmit,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.padding(end = 4.dp),
            ) {
                Text(stringResource(if (form.busy) R.string.saving else if (form.editing) R.string.save else R.string.create))
            }
            JsonMenu(onOpen = { review.showJson = true })
        },
        bottomBar = { error?.let { ErrorBar(it) } },
    ) { padding ->
        FollowFocus(review.focusRequest)
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
                    .locked(form.disabled),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                AccessSection(review, onOpenJson = { review.showJson = true })
                ChoiceRows(review.choices, enabled = !form.busy)
            }
        }
    }
    if (review.showJson) AccessJsonPage(review, onBack = { review.showJson = false })
}

/** What will be granted, or why the JSON can't be read, then what that adds and removes. */
@Composable
private fun AccessSection(review: AccessReview, onOpenJson: () -> Unit) {
    if (review.requirements == null) Note(stringResource(R.string.access_unknown_needs), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    val capabilities = review.capabilities
    if (capabilities == null) {
        SummaryRow(
            label = stringResource(R.string.access_as_json),
            summary = null,
            problem = review.problem,
            index = 0,
            count = 1,
            onClick = onOpenJson,
        )
        return
    }
    SectionCard { AccessLines(accessLines(capabilities), stringResource(R.string.no_access_period)) }
    review.changes?.let {
        SectionHeading(stringResource(R.string.access_changes))
        SectionCard {
            AccessChangeList(
                it,
                stringResource(R.string.access_unchanged),
                stringResource(R.string.access_added) to stringResource(R.string.access_removed),
            )
        }
    }
}

/**
 * A row for each directory a mount needs on the server and, when asked
 * for, the providers to use workspaces from. Each opens its editor.
 */
@Composable
fun ChoiceRows(choices: ChoiceFields, enabled: Boolean) {
    val workspaces = choices.workspaces
    val count = choices.mounts.size + if (workspaces != null) 1 else 0
    if (count == 0 && !choices.needsWorkspace) return
    var mount by rememberSaveable { mutableStateOf<String?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    SectionHeading(stringResource(R.string.access_choices))
    if (choices.needsWorkspace) {
        var open by rememberSaveable { mutableStateOf(false) }
        Note(stringResource(R.string.workspace_authority), Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        SummaryRow(
            label = stringResource(R.string.provider_workspace),
            summary = choices.workspace?.string("name") ?: stringResource(R.string.not_set),
            index = 0,
            count = 1,
            onClick = { open = true },
            enabled = enabled,
        )
        if (open) {
            if (choices.fixed != null) ConfigurationPage(choices.fixed, emptyMap()) { open = false }
            else WorkspaceEditor(choices.workspaceDraft, choices.list, choices.workspace, role = false, onClose = { open = false }) {
                if (it != null) choices.select(it)
                open = false
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        choices.mounts.forEachIndexed { index, field ->
            SummaryRow(
                label = stringResource(R.string.mount_directory, field.guest),
                summary = field.text.ifBlank { stringResource(R.string.not_set) },
                problem = field.problem,
                index = index,
                count = count,
                onClick = { mount = field.guest },
                enabled = enabled,
                modifier = Modifier.focusRequester(field.focus),
            )
        }
        if (workspaces != null) {
            val chosen = workspaces.filter(choices::isChosen)
            SummaryRow(
                label = stringResource(R.string.workspaces_from),
                summary = when {
                    workspaces.isEmpty() -> stringResource(R.string.no_workspace_providers)
                    chosen.isEmpty() -> stringResource(R.string.none_chosen)
                    else -> chosen.joinToString(", ")
                },
                index = count - 1,
                count = count,
                onClick = { choosing = true },
                enabled = enabled && workspaces.isNotEmpty(),
            )
        }
    }
    choices.mounts.find { it.guest == mount }?.let { MountDialog(choices, it, onDismiss = { mount = null }) }
    if (choosing && workspaces != null) WorkspacesDialog(choices, workspaces, onDismiss = { choosing = false })
}

@Composable
private fun MountDialog(choices: ChoiceFields, mount: MountField, onDismiss: () -> Unit) {
    TextValueDialog(
        title = stringResource(R.string.mount_directory, mount.guest),
        value = mount.text,
        onConfirm = { choices.editMount(mount, it) },
        onDismiss = onDismiss,
        help = stringResource(if (mount.readOnly) R.string.mount_help_read_only else R.string.mount_help),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
    )
}

/** The providers to use workspaces from, as checkboxes that apply as they are ticked. */
@Composable
private fun WorkspacesDialog(choices: ChoiceFields, providers: List<String>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workspaces_from)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (provider in providers) {
                    CheckRow(provider, checked = choices.isChosen(provider), onCheckedChange = { choices.choose(provider, it) })
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
}

/** **Edit as JSON**, in an overflow menu. */
@Composable
fun JsonMenu(onOpen: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more_options))
        }
        GroupedMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            MenuGroup(0, 1) {
                MenuItem(
                    text = stringResource(R.string.edit_as_json),
                    icon = R.drawable.ic_code,
                    index = 0,
                    count = 1,
                    onClick = {
                        expanded = false
                        onOpen()
                    },
                )
            }
        }
    }
}

/** The exact capabilities to grant, over the whole window, in step with the choice rows. */
@Composable
private fun AccessJsonPage(review: AccessReview, onBack: () -> Unit) {
    TextEditorPage(
        title = stringResource(R.string.access_as_json),
        value = review.json,
        onValueChange = review::editJson,
        onBack = onBack,
        textStyle = MaterialTheme.typography.bodyMedium.monospace(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        focusRequester = review.jsonFocus,
        above = {
            FollowFocus(review.focusRequest)
            review.problem?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        },
    )
}
