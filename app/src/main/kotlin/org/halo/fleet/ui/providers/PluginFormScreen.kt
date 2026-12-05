package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.PluginCheck
import org.halo.fleet.providers.PluginForm
import org.halo.fleet.providers.PluginRecord
import org.halo.fleet.providers.ProviderChange
import org.halo.fleet.providers.listChanges
import org.halo.fleet.ui.form.TextFieldRow
import org.halo.fleet.ui.form.locked
import org.halo.fleet.ui.trace.monospace

/**
 * The form that adds a plugin, or upgrades an installed one: the component's
 * address, then what Fleet found there. The top app bar's action checks the
 * component, then installs or upgrades it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
    val action = form?.let {
        stringResource(
            when {
                it.busy && checked == null -> R.string.checking
                it.busy && it.upgrading -> R.string.upgrading
                it.busy -> R.string.installing
                checked == null -> R.string.check
                it.upgrading -> R.string.upgrade
                else -> R.string.install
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
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                val rows = if (form.upgrading) 1 else 2
                if (!form.upgrading) {
                    TextFieldRow(
                        title = stringResource(R.string.form_name),
                        description = stringResource(R.string.form_name_help),
                        value = form.name,
                        onValueChange = form::rename,
                        keyboardOptions = NameKeyboard,
                        shapes = ListItemDefaults.segmentedShapes(0, rows),
                        focusRequester = form.nameFocus,
                    )
                }
                TextFieldRow(
                    title = stringResource(R.string.plugin_address),
                    description = stringResource(R.string.plugin_address_help),
                    value = form.url,
                    onValueChange = form::editUrl,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Uri,
                    ),
                    shapes = ListItemDefaults.segmentedShapes(rows - 1, rows),
                    focusRequester = form.urlFocus,
                    placeholder = stringResource(R.string.plugin_address_placeholder),
                )
            }
            checked?.let { CheckResult(it, form.plugin) }
        }
    }
}

/**
 * What Fleet found at the address: the component's SHA-256 and what it can
 * use, and for an upgrade, how that and each provider's needs change.
 */
@Composable
private fun CheckResult(check: PluginCheck, installed: PluginRecord?) {
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(check) { bring.bringIntoView() }
    val preview = check.preview
    Column(Modifier.bringIntoViewRequester(bring), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard(color = FormCardColor) {
            Labeled(stringResource(R.string.plugin_sha256)) {
                SelectionContainer { Text(preview.sha256, style = MaterialTheme.typography.bodyMedium.monospace()) }
            }
            if (installed != null && preview.sha256 == installed.sha256) Note(stringResource(R.string.same_component))
            val before = installed?.imports
            if (before != null) {
                val (added, removed) = listChanges(before, preview.imports)
                if (added.isEmpty() && removed.isEmpty()) Note(stringResource(R.string.imports_unchanged))
                if (added.isNotEmpty()) Labeled(stringResource(R.string.imports_added)) { CodeLines(added, "") }
                if (removed.isNotEmpty()) Labeled(stringResource(R.string.imports_removed)) { CodeLines(removed, "") }
            } else {
                Labeled(stringResource(R.string.plugin_can_use)) { CodeLines(preview.imports, stringResource(R.string.uses_nothing_period)) }
            }
        }
        for (change in check.changes) ProviderChangeView(change)
    }
}

/** How a provider fares with the new version, and the choice to update its access with it. */
@Composable
private fun ProviderChangeView(change: ProviderChange) {
    val entry = change.entry
    SectionCard(color = FormCardColor) {
        Text(entry.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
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
        val fields = change.choiceFields ?: return@SectionCard
        CheckRow(stringResource(R.string.update_provider_access), change.update, onCheckedChange = { change.update = it })
        if (change.update) {
            AccessChangeList(
                change.changes,
                stringResource(R.string.access_unchanged),
                stringResource(R.string.access_added) to stringResource(R.string.access_removed),
            )
            ChoiceFieldsView(fields)
        }
    }
}
