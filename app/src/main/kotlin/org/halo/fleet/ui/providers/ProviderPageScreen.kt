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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import org.halo.fleet.R
import org.halo.fleet.providers.ProviderRecord
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.providers.accessLines
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold
import org.halo.fleet.ui.roles.SectionHeading
import org.halo.fleet.ui.trace.ValueView
import org.halo.fleet.ui.trace.isBlock
import org.halo.fleet.ui.trace.monospace

/**
 * A provider's page: its plugin, why it failed to load, its sign-in
 * connections, its configuration and the access it was granted. When Fleet
 * manages providers, it has **Edit**, for a provider Fleet can read, and
 * **Delete provider**.
 *
 * [connections] adds the Sign-in section's items, between the provider's
 * header and its configuration. It adds nothing until sign-in is built.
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
    val managed = lists?.managed == true
    RoleScaffold(
        title = name,
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (provider != null && managed && provider.readable) {
                IconButton(onClick = { onOpen(Destination.EditProvider(name)) }) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.edit_provider))
                }
            }
        },
    ) { padding ->
        when {
            provider != null -> ProviderContent(provider, lists, load.alert, padding, onOpen, onDelete, connections)
            lists != null && load.loaded -> Missing(stringResource(R.string.provider_not_found), load.alert, padding)
            else -> PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
        }
    }
    if (removal != null) RemovalDialog(removal, onConfirm, onDismiss)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProviderContent(
    provider: ProviderRecord,
    lists: RegistryLists,
    alert: String?,
    padding: PaddingValues,
    onOpen: (Destination) -> Unit,
    onDelete: (ProviderRecord) -> Unit,
    connections: LazyListScope.(ProviderRecord) -> Unit,
) {
    PageColumn(padding) {
        provider.plugin?.let { plugin ->
            item(key = "plugin", contentType = "plugin") {
                SegmentedListItem(
                    onClick = { onOpen(Destination.Plugin(plugin)) },
                    shapes = ListItemDefaults.segmentedShapes(0, 1),
                    leadingContent = { Icon(painterResource(R.drawable.ic_extension), contentDescription = null) },
                    overlineContent = { Text(stringResource(R.string.provider_plugin)) },
                    trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text(plugin)
                }
            }
        }
        if (provider.failed) item(key = "failure", contentType = "alert") { LoadFailure(provider.error, Modifier.padding(top = 12.dp)) }
        alert?.let { item(key = "alert", contentType = "alert") { AlertCard(it, Modifier.padding(top = 12.dp)) } }
        connections(provider)
        val config = provider.config.orEmpty().entries.toList()
        if (config.isNotEmpty()) {
            item(key = "config", contentType = "heading") { SectionHeading(stringResource(R.string.provider_section_configuration)) }
            itemsIndexed(config, key = { _, (key) -> "config:$key" }, contentType = { _, _ -> "setting" }) { index, (key, value) ->
                ConfigRow(key, value, index, config.size)
            }
        }
        provider.capabilities?.let { capabilities ->
            item(key = "access", contentType = "heading") { SectionHeading(stringResource(R.string.provider_section_access)) }
            item(key = "access-lines", contentType = "access") {
                SectionCard { AccessLines(accessLines(capabilities), stringResource(R.string.no_access)) }
            }
        }
        if (lists.managed) {
            item(key = "delete", contentType = "action") {
                DangerButton(stringResource(R.string.delete_provider), { onDelete(provider) }, Modifier.padding(top = 24.dp))
            }
        }
    }
}

/** A setting by its key, with its value beside it when short and below it otherwise. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConfigRow(key: String, value: JsonElement, index: Int, count: Int) {
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    Box(Modifier.padding(bottom = ListItemDefaults.SegmentedGap)) {
        SectionCard(shapes = shapes) {
            if (value.isBlock()) {
                Text(key, style = MaterialTheme.typography.bodyLarge.monospace())
                ValueView(value, Modifier.fillMaxWidth())
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(key, style = MaterialTheme.typography.bodyLarge.monospace(), modifier = Modifier.weight(1f))
                    ValueView(value, Modifier.weight(1f, fill = false))
                }
            }
        }
    }
}

/** A page's lazy column, as wide as role pages grow on large screens. */
@Composable
fun PageColumn(padding: PaddingValues, content: LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 32.dp,
            ),
            content = content,
        )
    }
}

/** A page whose subject is gone, or that can't be shown, saying why. */
@Composable
fun Missing(message: String, alert: String?, padding: PaddingValues) {
    Column(
        Modifier.fillMaxSize().padding(padding).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        alert?.let { AlertCard(it) }
        Text(message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun <K, V> Map<K, V>?.orEmpty(): Map<K, V> = this ?: emptyMap()
