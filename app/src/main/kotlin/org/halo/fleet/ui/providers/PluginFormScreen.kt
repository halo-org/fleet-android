package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.AccessLine
import org.halo.fleet.providers.PluginCheck
import org.halo.fleet.providers.PluginForm
import org.halo.fleet.providers.ProviderChange
import org.halo.fleet.providers.listChanges
import org.halo.fleet.ui.form.FactRow
import org.halo.fleet.ui.form.FocusedPage
import org.halo.fleet.ui.form.SummaryRow
import org.halo.fleet.ui.form.SwitchRow
import org.halo.fleet.ui.form.TextValueDialog
import org.halo.fleet.ui.form.locked
import org.halo.fleet.ui.roles.SectionHeading

/**
 * The form that adds a plugin, or upgrades an installed one, in two steps.
 * First the plugin's name when new and the component's address, which
 * **Check** asks Fleet to fetch and describe. Then the review, over the
 * form: the component's SHA-256, what it can use, and for an upgrade, how
 * each provider fares, with **Install** or **Upgrade**.
 */
@Composable
fun PluginFormScreen(
    title: String,
    form: PluginForm?,
    missing: String?,
    load: ListsLoad,
    onSubmit: () -> Unit,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val checked = form?.checked
    val reviewing = form != null && form.reviewing && checked != null
    FormScaffold(
        title = title,
        action = form?.let { stringResource(if (it.busy && checked == null) R.string.checking else R.string.check) },
        actionEnabled = form?.canSubmit == true,
        onAction = { if (checked != null) form.reviewing = true else onSubmit() },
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
        AddressRows(form)
    }
    if (form != null && checked != null && form.reviewing) {
        CheckPage(form, checked, error = form.error ?: load.alert, onSubmit = onSubmit, onBack = { form.reviewing = false })
    }
}

private enum class PluginField { Name, Address }

/** The plugin's name when new, and where its component is, each opening a dialog. */
@Composable
private fun AddressRows(form: PluginForm) {
    var open by rememberSaveable { mutableStateOf<PluginField?>(null) }
    val enabled = !form.busy && !form.disabled
    Column(
        Modifier.padding(top = 8.dp).locked(form.disabled),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        val count = if (form.upgrading) 1 else 2
        if (!form.upgrading) {
            SummaryRow(
                label = stringResource(R.string.form_name),
                summary = form.name.ifBlank { stringResource(R.string.field_required) },
                index = 0,
                count = count,
                onClick = { open = PluginField.Name },
                enabled = enabled,
                modifier = Modifier.focusRequester(form.nameFocus),
            )
        }
        SummaryRow(
            label = stringResource(R.string.plugin_address),
            summary = form.url.ifBlank { stringResource(R.string.plugin_address_placeholder) },
            summaryLines = 2,
            index = count - 1,
            count = count,
            onClick = { open = PluginField.Address },
            enabled = enabled,
            modifier = Modifier.focusRequester(form.urlFocus),
        )
    }
    when (open) {
        PluginField.Name -> TextValueDialog(
            title = stringResource(R.string.form_name),
            value = form.name,
            onConfirm = form::rename,
            onDismiss = { open = null },
            help = stringResource(R.string.form_name_help),
            keyboardOptions = NameKeyboard,
        )
        PluginField.Address -> TextValueDialog(
            title = stringResource(R.string.plugin_address),
            value = form.url,
            onConfirm = form::editUrl,
            onDismiss = { open = null },
            help = stringResource(R.string.plugin_address_help),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
            ),
        )
        null -> Unit
    }
}

/** Which list of interfaces is open from the review. */
private enum class ImportList { CanUse, Added, Removed }

/**
 * What Fleet found at the address: the component's SHA-256 and what it can
 * use, and for an upgrade, how that changes and how each provider fares,
 * a row each that opens its details. A directory a provider still needs
 * opens that provider's details.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CheckPage(form: PluginForm, check: PluginCheck, error: String?, onSubmit: () -> Unit, onBack: () -> Unit) {
    var imports by rememberSaveable { mutableStateOf<ImportList?>(null) }
    var change by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(form.focusRequest) {
        val target = form.focusRequest?.target ?: return@LaunchedEffect
        check.changes.find { it.choiceFields?.mounts?.any { mount -> mount.focus == target } == true }?.let { change = it.entry.name }
    }
    val preview = check.preview
    val installed = form.plugin
    val before = installed?.imports
    val (added, removed) = if (before != null) listChanges(before, preview.imports) else emptyList<String>() to emptyList()
    FocusedPage(
        title = stringResource(if (form.upgrading) R.string.review_upgrade else R.string.review_plugin),
        onBack = onBack,
        actions = {
            Button(onClick = onSubmit, enabled = form.canSubmit, shapes = ButtonDefaults.shapes(), modifier = Modifier.padding(end = 8.dp)) {
                Text(
                    stringResource(
                        when {
                            form.busy && form.upgrading -> R.string.upgrading
                            form.busy -> R.string.installing
                            form.upgrading -> R.string.upgrade
                            else -> R.string.install
                        },
                    ),
                )
            }
        },
        bottomBar = { error?.let { ErrorBar(it) } },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
                    .locked(form.disabled),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                val rows = buildList {
                    if (before == null) add(ImportList.CanUse)
                    if (added.isNotEmpty()) add(ImportList.Added)
                    if (removed.isNotEmpty()) add(ImportList.Removed)
                }
                Sha256Row(preview.sha256, 0, rows.size + 1)
                rows.forEachIndexed { index, list ->
                    val names = importsOf(list, preview.imports, added, removed)
                    val label = stringResource(list.label)
                    if (names.isEmpty()) {
                        FactRow(label, stringResource(R.string.uses_nothing_period), index + 1, rows.size + 1)
                    } else {
                        SummaryRow(
                            label = label,
                            summary = pluralStringResource(R.plurals.interface_count, names.size, names.size),
                            index = index + 1,
                            count = rows.size + 1,
                            onClick = { imports = list },
                        )
                    }
                }
                if (installed != null && preview.sha256 == installed.sha256) PageNote(stringResource(R.string.same_component))
                if (before != null && added.isEmpty() && removed.isEmpty()) PageNote(stringResource(R.string.imports_unchanged))
                if (check.changes.isNotEmpty()) {
                    SectionHeading(stringResource(R.string.plugin_section_providers))
                    check.changes.forEachIndexed { index, item ->
                        ChangeRow(item, index, check.changes.size, onClick = { change = item.entry.name })
                    }
                }
            }
        }
    }
    imports?.let { list ->
        ImportsPage(stringResource(list.label), importsOf(list, preview.imports, added, removed), onBack = { imports = null })
    }
    check.changes.find { it.entry.name == change }?.let { ChangePage(form, it, onBack = { change = null }) }
}

private val ImportList.label: Int
    get() = when (this) {
        ImportList.CanUse -> R.string.plugin_can_use
        ImportList.Added -> R.string.imports_added
        ImportList.Removed -> R.string.imports_removed
    }

private fun importsOf(list: ImportList, all: List<String>, added: List<String>, removed: List<String>) = when (list) {
    ImportList.CanUse -> all
    ImportList.Added -> added
    ImportList.Removed -> removed
}

@Composable
private fun PageNote(text: String) {
    Note(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/** A provider under the new version in a line: why it fails, or how what it needs changes, and whether its access is updated. */
@Composable
private fun ChangeRow(change: ProviderChange, index: Int, count: Int, onClick: () -> Unit) {
    val entry = change.entry
    val needs = change.needs
    val summary = when {
        entry.error != null -> null
        entry.proposed == null -> stringResource(R.string.upgrade_needs_unknown)
        needs != null -> if (needs.none) {
            stringResource(R.string.needs_unchanged)
        } else {
            listOfNotNull(
                needs.added.takeIf { it.isNotEmpty() }?.let { "${stringResource(R.string.needs_added)}: ${words(it)}" },
                needs.removed.takeIf { it.isNotEmpty() }?.let { "${stringResource(R.string.needs_removed)}: ${words(it)}" },
            ).joinToString(" · ")
        }
        change.needed.isEmpty() -> stringResource(R.string.needs_nothing)
        else -> words(change.needed)
    }
    SummaryRow(
        label = entry.name,
        summary = listOfNotNull(stringResource(R.string.access_will_update).takeIf { change.update }, summary).joinToString(" · "),
        summaryLines = 2,
        problem = entry.error?.let { stringResource(R.string.upgrade_fails, it) },
        index = index,
        count = count,
        onClick = onClick,
    )
}

private fun words(lines: List<AccessLine>) = lines.joinToString(", ") { it.text }

/**
 * How a provider fares with the new version in full, and when the upgrade
 * would change its grant, the switch to update its access with it, what
 * that changes and the choices it needs.
 */
@Composable
private fun ChangePage(form: PluginForm, change: ProviderChange, onBack: () -> Unit) {
    val entry = change.entry
    FocusedPage(title = entry.name, onBack = onBack, bottomBar = { form.error?.let { ErrorBar(it) } }) { padding ->
        FollowFocus(form.focusRequest)
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            SectionCard {
                when {
                    entry.error != null -> Text(
                        stringResource(R.string.upgrade_fails, entry.error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    entry.proposed == null -> Note(stringResource(R.string.upgrade_needs_unknown))
                    change.needs != null -> AccessChangeList(
                        change.needs,
                        stringResource(R.string.needs_unchanged),
                        stringResource(R.string.needs_added) to stringResource(R.string.needs_removed),
                    )
                    else -> AccessLines(change.needed, stringResource(R.string.needs_nothing))
                }
            }
            val fields = change.choiceFields ?: return@Column
            SwitchRow(
                label = stringResource(R.string.update_provider_access),
                checked = change.update,
                onCheckedChange = { change.update = it },
                index = 0,
                count = 1,
                modifier = Modifier.padding(top = 16.dp),
                enabled = !form.busy,
            )
            if (change.update) {
                SectionHeading(stringResource(R.string.access_changes))
                SectionCard {
                    AccessChangeList(
                        change.changes,
                        stringResource(R.string.access_unchanged),
                        stringResource(R.string.access_added) to stringResource(R.string.access_removed),
                    )
                }
                ChoiceRows(fields, enabled = !form.busy)
            }
        }
    }
}
