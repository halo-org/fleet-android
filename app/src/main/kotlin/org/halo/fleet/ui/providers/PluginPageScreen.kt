package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.PluginGroup
import org.halo.fleet.providers.PluginRecord
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.providers.pluginInUse
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleScaffold
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.ui.trace.monospace

/**
 * A plugin's page: whether it is bundled or installed, why it failed to
 * load, its providers, and its component's address, SHA-256 and imports.
 * An installed plugin shadowed by a bundled one is shown below as installed
 * but not used. Installed plugins have **Upgrade**, and **Remove plugin**
 * when no provider uses them or they are shadowed.
 */
@Composable
fun PluginPageScreen(
    name: String,
    lists: RegistryLists?,
    load: ListsLoad,
    removal: Removal?,
    onBack: () -> Unit,
    onOpen: (Destination) -> Unit,
    onRemove: (PluginRecord) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val group = lists?.group(name)
    val plugin = group?.plugin
    RoleScaffold(
        title = name,
        subtitle = plugin?.let { stringResource(if (it.installed) R.string.plugin_installed else R.string.plugin_bundled) },
        subtitleCode = false,
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (lists?.managed == true && plugin?.installed == true) {
                IconButton(onClick = { onOpen(Destination.UpgradePlugin(name)) }) {
                    Icon(painterResource(R.drawable.ic_upgrade), contentDescription = stringResource(R.string.upgrade_plugin))
                }
            }
        },
    ) { padding ->
        when {
            group != null -> PageColumn(padding) { pluginContent(group, lists, load.alert, onOpen, onRemove) }
            lists != null && load.loaded -> Missing(stringResource(R.string.plugin_not_found), load.alert, padding)
            else -> PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
        }
    }
    if (removal != null) RemovalDialog(removal, onConfirm, onDismiss)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.pluginContent(
    group: PluginGroup,
    lists: RegistryLists,
    alert: String?,
    onOpen: (Destination) -> Unit,
    onRemove: (PluginRecord) -> Unit,
) {
    val plugin = group.plugin
    val name = group.name.orEmpty()
    if (plugin?.failed == true) item(key = "failure", contentType = "alert") { LoadFailure(plugin.error, Modifier.padding(top = 8.dp)) }
    alert?.let { item(key = "alert", contentType = "alert") { AlertCard(it, Modifier.padding(top = 8.dp)) } }
    item(key = "providers", contentType = "heading") { SectionHeading(stringResource(R.string.plugin_section_providers)) }
    if (group.providers.isEmpty()) {
        item(key = "no-providers", contentType = "card") { SectionCard { Note(stringResource(R.string.plugin_no_providers)) } }
    }
    itemsIndexed(group.providers, key = { _, provider -> "provider:${provider.name}" }, contentType = { _, _ -> "provider" }) { index, provider ->
        ProviderRow(
            provider,
            lists.connections,
            ListItemDefaults.segmentedShapes(index, group.providers.size),
            onOpen = { onOpen(Destination.Provider(provider.name)) },
            modifier = Modifier.padding(bottom = ListItemDefaults.SegmentedGap),
        )
    }
    if (plugin?.loaded == true) {
        item(key = "add-provider", contentType = "action") {
            FilledTonalButton(
                onClick = { onOpen(Destination.NewProvider(name)) },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Text(stringResource(R.string.add_provider), modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
            }
        }
    }
    val inUse = pluginInUse(name, lists.providers)
    group.plugins.forEachIndexed { index, entry ->
        val facts = facts(entry)
        if (index > 0) {
            item(key = "unused:$index", contentType = "heading") { SectionHeading(stringResource(R.string.plugin_installed_unused)) }
            item(key = "unused-failure:$index", contentType = "alert") { LoadFailure(entry.error) }
        } else if (facts.isNotEmpty()) {
            item(key = "component", contentType = "heading") { SectionHeading(stringResource(R.string.plugin_section_component)) }
        }
        itemsIndexed(facts, key = { _, fact -> "fact:$index:${fact.label}" }, contentType = { _, _ -> "fact" }) { at, fact ->
            Box(Modifier.padding(top = if (index > 0 && at == 0) 8.dp else 0.dp, bottom = ListItemDefaults.SegmentedGap)) {
                SectionCard(shapes = ListItemDefaults.segmentedShapes(at, facts.size)) { FactView(fact) }
            }
        }
        if (entry.installed && (index > 0 || !inUse)) {
            item(key = "remove:$index", contentType = "action") {
                DangerButton(stringResource(R.string.remove_plugin), { onRemove(entry) }, Modifier.padding(top = 16.dp))
            }
        }
    }
}

private enum class FactLabel { Address, Sha256, CanUse }

private class Fact(val label: FactLabel, val text: String? = null, val imports: List<String>? = null)

/** What the plugin's component is: where it came from, its hash, and the interfaces it can use. */
private fun facts(plugin: PluginRecord): List<Fact> = listOfNotNull(
    plugin.url?.ifEmpty { null }?.let { Fact(FactLabel.Address, it) },
    plugin.sha256?.ifEmpty { null }?.let { Fact(FactLabel.Sha256, it) },
    plugin.imports?.let { Fact(FactLabel.CanUse, imports = it) },
)

@Composable
private fun FactView(fact: Fact) {
    val label = stringResource(
        when (fact.label) {
            FactLabel.Address -> R.string.plugin_address
            FactLabel.Sha256 -> R.string.plugin_sha256
            FactLabel.CanUse -> R.string.plugin_can_use
        },
    )
    Labeled(label) {
        if (fact.imports != null) {
            CodeLines(fact.imports, stringResource(R.string.plugin_uses_nothing))
        } else {
            SelectionContainer {
                Text(fact.text.orEmpty(), style = MaterialTheme.typography.bodyMedium.monospace())
            }
        }
    }
}
