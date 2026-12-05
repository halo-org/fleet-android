package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.PluginGroup
import org.halo.fleet.providers.PluginRecord
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.providers.pluginInUse
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.conversation.CopyButton
import org.halo.fleet.ui.form.FactRow
import org.halo.fleet.ui.form.FocusedPage
import org.halo.fleet.ui.form.SummaryRow
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleScaffold
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.ui.trace.monospace

/**
 * A plugin's page: whether it is bundled or installed, why it failed to
 * load, **Add provider** when it is loaded, its providers, then its
 * component as rows: the address and SHA-256, each with Copy, and what it
 * can use, which opens the list. An installed plugin shadowed by a bundled
 * one is shown below as installed but not used. Installed plugins have
 * **Upgrade**, and **Remove plugin** last when no provider uses them or
 * they are shadowed.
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
    // The entry whose imports are open, by its place among the plugin's entries.
    var imports by rememberSaveable { mutableStateOf<Int?>(null) }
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
            group != null -> PageColumn(padding) { pluginContent(group, lists, load.alert, onOpen, onRemove, onOpenImports = { imports = it }) }
            lists != null && load.loaded -> Missing(stringResource(R.string.plugin_not_found), load.alert, padding)
            else -> PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
        }
    }
    group?.plugins?.getOrNull(imports ?: -1)?.imports?.let { ImportsPage(stringResource(R.string.plugin_can_use), it, onBack = { imports = null }) }
    if (removal != null) RemovalDialog(removal, onConfirm, onDismiss)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.pluginContent(
    group: PluginGroup,
    lists: RegistryLists,
    alert: String?,
    onOpen: (Destination) -> Unit,
    onRemove: (PluginRecord) -> Unit,
    onOpenImports: (Int) -> Unit,
) {
    val plugin = group.plugin
    val name = group.name.orEmpty()
    if (plugin?.failed == true) item(key = "failure", contentType = "alert") { LoadFailure(plugin.error, Modifier.padding(top = 8.dp)) }
    alert?.let { item(key = "alert", contentType = "alert") { AlertCard(it, Modifier.padding(top = 8.dp)) } }
    plugin?.description?.let {
        item(key = "about", contentType = "note") {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }
    if (lists.managed && plugin?.loaded == true) {
        item(key = "add-provider", contentType = "action") {
            val label = stringResource(R.string.add_plugin_provider, name)
            Button(
                onClick = { onOpen(Destination.NewProvider(name)) },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp).semantics { contentDescription = label },
            ) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.add_provider))
            }
        }
    }
    item(key = "providers", contentType = "heading") { SectionHeading(stringResource(R.string.plugin_section_providers)) }
    if (group.providers.isEmpty()) {
        item(key = "no-providers", contentType = "note") { Note(stringResource(R.string.plugin_no_providers), Modifier.padding(horizontal = 16.dp)) }
    }
    providerRows(group.providers, lists, from = null, returning = null, onOpen = onOpen, showKind = false)
    val inUse = pluginInUse(name, lists.providers)
    group.plugins.forEachIndexed { index, entry ->
        val shadowed = index > 0
        if (shadowed) {
            item(key = "unused:$index", contentType = "heading") { SectionHeading(stringResource(R.string.plugin_installed_unused)) }
            item(key = "unused-failure:$index", contentType = "alert") { LoadFailure(entry.error, Modifier.padding(bottom = 8.dp)) }
        } else if (hasFacts(entry)) {
            item(key = "component", contentType = "heading") { SectionHeading(stringResource(R.string.plugin_section_component)) }
        }
        item(key = "facts:$index", contentType = "facts") { ComponentRows(entry, onOpenImports = { onOpenImports(index) }) }
        if (entry.installed && (shadowed || !inUse)) {
            item(key = "remove:$index", contentType = "action") {
                QuietDeleteButton(stringResource(R.string.remove_plugin), { onRemove(entry) }, Modifier.padding(top = 16.dp))
            }
        }
    }
}

private fun hasFacts(plugin: PluginRecord) = !plugin.url.isNullOrEmpty() || !plugin.sha256.isNullOrEmpty() || plugin.imports != null

/** Where the component came from and its hash, each with Copy, and what it can use, which opens the list. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ComponentRows(plugin: PluginRecord, onOpenImports: () -> Unit) {
    val url = plugin.url?.ifEmpty { null }
    val sha256 = plugin.sha256?.ifEmpty { null }
    val imports = plugin.imports
    val count = listOfNotNull(url, sha256, imports).size
    var index = 0
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        if (url != null) {
            FactRow(
                label = stringResource(R.string.plugin_address),
                value = url,
                index = index++,
                count = count,
                lines = 2,
                valueStyle = MaterialTheme.typography.bodyMedium.monospace(),
                trailing = { CopyButton({ url }, stringResource(R.string.copy_address), iconSize = 20.dp) },
            )
        }
        if (sha256 != null) Sha256Row(sha256, index++, count)
        if (imports != null) {
            if (imports.isEmpty()) {
                FactRow(stringResource(R.string.plugin_can_use), stringResource(R.string.plugin_uses_nothing), index, count)
            } else {
                SummaryRow(
                    label = stringResource(R.string.plugin_can_use),
                    summary = pluralStringResource(R.plurals.interface_count, imports.size, imports.size),
                    index = index,
                    count = count,
                    onClick = onOpenImports,
                )
            }
        }
    }
}

/** A SHA-256 shortened to its ends, which are what one compares, with Copy for the whole. */
@Composable
fun Sha256Row(sha256: String, index: Int, count: Int) {
    FactRow(
        label = stringResource(R.string.plugin_sha256),
        value = shortHash(sha256),
        index = index,
        count = count,
        valueStyle = MaterialTheme.typography.bodyMedium.monospace(),
        trailing = { CopyButton({ sha256 }, stringResource(R.string.copy_sha256), iconSize = 20.dp) },
    )
}

/** A long hash as its first 12 and last 8 characters. */
fun shortHash(hash: String): String = if (hash.length <= 24) hash else "${hash.take(12)}…${hash.takeLast(8)}"

/** Interface names, one to a line, on a page of their own. */
@Composable
fun ImportsPage(title: String, imports: List<String>, onBack: () -> Unit) {
    FocusedPage(title = title, onBack = onBack) { padding ->
        PageColumn(padding) {
            item(key = "imports", contentType = "card") {
                SectionCard { CodeLines(imports, stringResource(R.string.plugin_uses_nothing)) }
            }
        }
    }
}
