package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.R
import org.halo.fleet.form.brief
import org.halo.fleet.providers.ProviderRecord
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.providers.accessLines
import org.halo.fleet.providers.accessSummary
import org.halo.fleet.providers.providerStatus
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.form.FocusedPage
import org.halo.fleet.ui.form.SummaryRow
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.ui.trace.ValueView
import org.halo.fleet.ui.trace.isBlock

/**
 * A provider's page: its name and state, why it failed to load, its
 * sign-in connections, then a row each for its plugin, configuration and
 * access, which open them, and **Delete provider** last. When Fleet
 * manages providers, **Edit** opens the provider's form, as the
 * Configuration row does.
 *
 * [connections] adds the Sign-in section's items, between the provider's
 * header and its setup.
 */
@Composable
fun ProviderPageScreen(
    name: String,
    lists: RegistryLists?,
    load: ListsLoad,
    removal: Removal?,
    onBack: () -> Unit,
    onOpen: (Destination) -> Unit,
    onDelete: (ProviderRecord) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    connections: LazyListScope.(ProviderRecord) -> Unit = {},
) {
    val provider = lists?.provider(name)
    val editable = lists?.managed == true && provider?.readable == true
    var open by rememberSaveable { mutableStateOf<ProviderPart?>(null) }
    RoleScaffold(
        title = name,
        subtitle = provider?.let { providerStatus(it, lists.connections).text.ifEmpty { null } },
        subtitleCode = false,
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (editable) {
                IconButton(onClick = { onOpen(Destination.EditProvider(name)) }) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.edit_provider))
                }
            }
        },
    ) { padding ->
        when {
            provider != null -> PageColumn(padding) {
                providerContent(provider, lists, load.alert, editable, onOpen, { open = it }, onDelete, connections)
            }
            lists != null && load.loaded -> Missing(stringResource(R.string.provider_not_found), load.alert, padding)
            else -> PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
        }
    }
    if (provider != null) {
        when (open) {
            ProviderPart.Access -> AccessPage(provider.capabilities, onBack = { open = null })
            ProviderPart.Configuration -> ConfigurationPage(provider.config.orEmpty(), configTitles(provider, lists), onBack = { open = null })
            null -> Unit
        }
    }
    if (removal != null) RemovalDialog(removal, onConfirm, onDismiss)
}

/** What the page opens over itself. */
private enum class ProviderPart { Configuration, Access }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.providerContent(
    provider: ProviderRecord,
    lists: RegistryLists,
    alert: String?,
    editable: Boolean,
    onOpen: (Destination) -> Unit,
    onOpenPart: (ProviderPart) -> Unit,
    onDelete: (ProviderRecord) -> Unit,
    connections: LazyListScope.(ProviderRecord) -> Unit,
) {
    if (provider.failed) item(key = "failure", contentType = "alert") { LoadFailure(provider.error, Modifier.padding(top = 8.dp)) }
    alert?.let { item(key = "alert", contentType = "alert") { AlertCard(it, Modifier.padding(top = 8.dp)) } }
    connections(provider)
    val plugin = provider.plugin
    val config = provider.config
    val capabilities = provider.capabilities
    val rows = listOfNotNull(plugin, config, capabilities).size
    if (rows > 0) item(key = "setup", contentType = "heading") { SectionHeading(stringResource(R.string.role_group_setup)) }
    var index = 0
    if (plugin != null) {
        val at = index++
        item(key = "plugin", contentType = "row") {
            val failed = lists.group(plugin)?.plugin?.failed == true
            SummaryRow(
                label = stringResource(R.string.provider_plugin),
                summary = if (failed) stringResource(R.string.plugin_failed_named, plugin) else plugin,
                index = at,
                count = rows,
                onClick = { onOpen(Destination.Plugin(plugin)) },
                modifier = Modifier.padding(bottom = ListItemDefaults.SegmentedGap),
            )
        }
    }
    if (config != null) {
        val at = index++
        item(key = "config", contentType = "row") {
            val titles = configTitles(provider, lists)
            SummaryRow(
                label = stringResource(R.string.provider_section_configuration),
                summary = config.entries.joinToString(" · ") { (key, value) -> "${titles[key] ?: key}: ${brief(value)}" }
                    .ifEmpty { stringResource(R.string.config_nothing_set) },
                summaryLines = 2,
                index = at,
                count = rows,
                onClick = { if (editable) onOpen(Destination.EditProvider(provider.name)) else onOpenPart(ProviderPart.Configuration) },
                modifier = Modifier.padding(bottom = ListItemDefaults.SegmentedGap),
            )
        }
    }
    if (capabilities != null) {
        val at = index
        item(key = "access", contentType = "row") {
            AccessRow(capabilities, at, rows, onClick = { onOpenPart(ProviderPart.Access) })
        }
    }
    if (lists.managed) {
        item(key = "delete", contentType = "action") {
            QuietDeleteButton(stringResource(R.string.delete_provider), { onDelete(provider) }, Modifier.padding(top = 24.dp))
        }
    }
}

/** The access a provider has in a few words, marked when any of it is high risk. It opens the whole. */
@Composable
fun AccessRow(capabilities: JsonObject?, index: Int, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val parts = accessSummary(capabilities)
    SummaryRow(
        label = stringResource(R.string.provider_section_access),
        summary = parts.joinToString(" · ") { it.text }.ifEmpty { stringResource(R.string.no_access) },
        summaryLines = 2,
        index = index,
        count = count,
        onClick = onClick,
        modifier = modifier,
        trailing = if (parts.any { it.risk }) {
            {
                Icon(
                    painterResource(R.drawable.ic_warning),
                    contentDescription = stringResource(R.string.high_risk_access),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        } else {
            null
        },
    )
}

/** The titles the plugin's schema gives the config's keys. */
private fun configTitles(provider: ProviderRecord, lists: RegistryLists?): Map<String, String> {
    val schema = provider.plugin?.let { lists?.group(it)?.plugin?.schema }
    val properties = schema?.get("properties") as? JsonObject ?: return emptyMap()
    return properties.mapNotNull { (key, property) ->
        ((property as? JsonObject)?.get("title") as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotEmpty() }?.let { key to it.content }
    }.toMap()
}

/** The access a provider has, a line to each grant, with high-risk lines marked. */
@Composable
fun AccessPage(capabilities: JsonObject?, onBack: () -> Unit) {
    FocusedPage(title = stringResource(R.string.provider_section_access), onBack = onBack) { padding ->
        PageColumn(padding) {
            (capabilities?.get("workspace") as? JsonObject)?.let { workspace ->
                item(key = "workspace", contentType = "setting") {
                    ConfigRow(stringResource(R.string.provider_workspace), workspace, 0, 1)
                }
            }
            item(key = "lines", contentType = "card") {
                SectionCard { AccessLines(accessLines(capabilities), stringResource(R.string.no_access)) }
            }
        }
    }
}

/** A provider's configuration, read only, for a provider that can't be edited here. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConfigurationPage(config: JsonObject, titles: Map<String, String>, onBack: () -> Unit) {
    FocusedPage(title = stringResource(R.string.provider_section_configuration), onBack = onBack) { padding ->
        val entries = config.entries.toList()
        PageColumn(padding) {
            if (entries.isEmpty()) item(key = "empty", contentType = "note") { Note(stringResource(R.string.config_nothing_set)) }
            itemsIndexed(entries, key = { _, (key) -> "config:$key" }, contentType = { _, _ -> "setting" }) { index, (key, value) ->
                ConfigRow(titles[key] ?: key, value, index, entries.size)
            }
        }
    }
}

/** A setting by its title, with its value beside it when short and below it otherwise. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConfigRow(label: String, value: JsonElement, index: Int, count: Int) {
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    Box(Modifier.padding(bottom = ListItemDefaults.SegmentedGap)) {
        SectionCard(shapes = shapes) {
            if (value.isBlock()) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                ValueView(value, Modifier.fillMaxWidth())
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    ValueView(value, Modifier.weight(1f, fill = false))
                }
            }
        }
    }
}

/** A page's lazy column, as wide as role pages grow on large screens, its end [bottom] clear of what floats over it. */
@Composable
fun PageColumn(
    padding: PaddingValues,
    state: LazyListState = rememberLazyListState(),
    bottom: Dp = 32.dp,
    content: LazyListScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = state,
            modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + bottom,
            ),
            content = content,
        )
    }
}

/** A page whose subject is gone, or that can't be shown, saying why under the lists' [alert]. */
@Composable
fun Missing(message: String, alert: String?, padding: PaddingValues, icon: Int = R.drawable.ic_search) {
    Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        alert?.let { AlertCard(it) }
        EmptyState(icon, message, Modifier.weight(1f))
    }
}

private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
