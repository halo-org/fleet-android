package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.Attention
import org.halo.fleet.providers.PluginGroup
import org.halo.fleet.providers.PluginRecord
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleScaffold

/**
 * The plugins, by name, each saying whether it is bundled or installed and
 * how many providers use it, under a line on what plugins are. **Add
 * plugin** floats over the list. Returning from a plugin focuses its row,
 * named by [from].
 */
@Composable
fun PluginListScreen(
    lists: RegistryLists?,
    load: ListsLoad,
    from: String?,
    onBack: () -> Unit,
    onOpen: (Destination) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoleScaffold(
        title = stringResource(R.string.plugins_title),
        onBack = onBack,
        modifier = modifier,
        floatingActionButton = {
            if (lists?.managed == true) {
                ExtendedFloatingActionButton(
                    onClick = { onOpen(Destination.AddPlugin) },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.add_plugin)) },
                )
            }
        },
    ) { padding ->
        if (lists == null) {
            PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
        } else {
            PluginEntries(lists, load.alert, from, padding, onOpen)
        }
    }
}

@Composable
private fun PluginEntries(lists: RegistryLists, alert: String?, from: String?, padding: PaddingValues, onOpen: (Destination) -> Unit) {
    val groups = lists.pluginGroups
    val listState = rememberLazyListState()
    val returning = remember { FocusRequester() }
    LaunchedEffect(from) {
        val name = from ?: return@LaunchedEffect
        val at = groups.indexOfFirst { it.name == name }.takeIf { it >= 0 } ?: return@LaunchedEffect
        val index = at + 1 + listOfNotNull(alert, lists.warning).size
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
        runCatching { returning.requestFocus() }
    }
    PageColumn(padding, listState, bottom = 96.dp) {
        item(key = "about", contentType = "note") {
            Text(
                stringResource(R.string.plugins_about),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 16.dp),
            )
        }
        alerts(lists, alert)
        if (groups.isEmpty()) {
            item(key = "empty", contentType = "note") { Note(stringResource(R.string.no_plugins), Modifier.padding(horizontal = 4.dp)) }
        }
        itemsIndexed(groups, key = { _, group -> "plugin:${group.name}" }, contentType = { _, _ -> "plugin" }) { index, group ->
            PluginRow(
                group,
                index,
                groups.size,
                onOpen = { onOpen(Destination.Plugin(group.name!!)) },
                modifier = Modifier
                    .padding(bottom = ListItemDefaults.SegmentedGap)
                    .then(if (from == group.name) Modifier.focusRequester(returning) else Modifier),
            )
        }
    }
}

/** A plugin in the list: its name, then whether it failed, where it came from and its providers. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PluginRow(group: PluginGroup, index: Int, count: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val plugin = group.plugin
    val failed = plugin?.failed == true
    val line = listOfNotNull(
        stringResource(R.string.failed_to_load_short).takeIf { failed },
        plugin?.let { stringResource(if (it.installed) R.string.plugin_installed else R.string.plugin_bundled) },
        providerCount(group.providers.size),
    ).joinToString(" · ")
    SegmentedListItem(
        onClick = onOpen,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = modifier,
        leadingContent = { StatusMark(if (failed) Attention.Failed else null) },
        supportingContent = {
            Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (failed) MaterialTheme.colorScheme.error else Color.Unspecified)
        },
    ) {
        Text(group.name.orEmpty())
    }
}

@Composable
fun providerCount(count: Int): String =
    if (count == 0) stringResource(R.string.plugin_no_providers) else pluralStringResource(R.plurals.provider_count, count, count)

/**
 * The first step of adding a provider: what to add, as a row for each
 * loaded plugin with its title and what its schema says of it, or else
 * whether it is bundled or installed. Choosing one
 * opens its form. When Fleet manages plugins, **Add plugin** ends the list.
 */
@Composable
fun PluginPickerScreen(
    lists: RegistryLists?,
    load: ListsLoad,
    onBack: () -> Unit,
    onOpen: (Destination) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoleScaffold(title = stringResource(R.string.add_provider_question), onBack = onBack, modifier = modifier) { padding ->
        when {
            lists == null -> PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
            !lists.managed -> Missing(UNMANAGED, load.alert, padding, icon = R.drawable.ic_hub)
            else -> PageColumn(padding) {
                alerts(lists, alert = load.alert)
                pluginChoices(lists.available) { onOpen(Destination.NewProvider(it.name)) }
                item(key = "add-plugin", contentType = "action") {
                    TextButton(onClick = { onOpen(Destination.AddPlugin) }, modifier = Modifier.padding(top = 16.dp)) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(R.string.add_plugin))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.pluginChoices(plugins: List<PluginRecord>, onChoose: (PluginRecord) -> Unit) {
    if (plugins.isEmpty()) {
        item(key = "none", contentType = "note") { Note(stringResource(R.string.no_plugins_loaded), Modifier.padding(horizontal = 4.dp)) }
    }
    itemsIndexed(plugins, key = { _, plugin -> "choice:${plugin.name}" }, contentType = { _, _ -> "choice" }) { index, plugin ->
        val about = plugin.description ?: plugin.name.takeIf { it != plugin.title }
            ?: stringResource(if (plugin.installed) R.string.plugin_installed else R.string.plugin_bundled)
        SegmentedListItem(
            onClick = { onChoose(plugin) },
            shapes = ListItemDefaults.segmentedShapes(index, plugins.size),
            modifier = Modifier.padding(bottom = ListItemDefaults.SegmentedGap),
            leadingContent = { StatusMark(null) },
            supportingContent = { Text(about, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            trailingContent = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
        ) {
            Text(plugin.title)
        }
    }
}
