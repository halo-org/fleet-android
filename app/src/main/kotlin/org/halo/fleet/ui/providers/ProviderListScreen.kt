package org.halo.fleet.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.PluginGroup
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold

/**
 * The providers grouped under their plugins, each plugin linking to its page.
 * When Fleet can manage them, **+** beside a loaded plugin adds a provider of
 * it and **Add plugin** ends the list. Returning from a provider or plugin
 * focuses its entry, named by [from].
 */
@Composable
fun ProviderListScreen(
    lists: RegistryLists?,
    load: ListsLoad,
    from: String?,
    onBack: () -> Unit,
    onOpen: (Destination) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoleScaffold(title = stringResource(R.string.providers_title), onBack = onBack, modifier = modifier) { padding ->
        if (lists == null) {
            PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
        } else {
            ProviderEntries(lists, load.alert, from, padding, onOpen)
        }
    }
}

/** What a page that has no lists yet shows: “Loading…” once slow, or why they failed. */
fun listsStatus(load: ListsLoad): PageLoad<Nothing> =
    load.failure?.let { PageLoad.Failed(notFound = false, detail = it) } ?: PageLoad.Loading(slow = load.slow)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProviderEntries(lists: RegistryLists, alert: String?, from: String?, padding: PaddingValues, onOpen: (Destination) -> Unit) {
    val groups = lists.groups
    val listState = rememberLazyListState()
    val returning = remember { FocusRequester() }
    LaunchedEffect(from) {
        val key = from ?: return@LaunchedEffect
        val index = itemIndex(groups, key, lists, alert) ?: return@LaunchedEffect
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == index }) listState.scrollToItem(index)
        runCatching { returning.requestFocus() }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = RoleContentWidth).fillMaxWidth(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 32.dp,
            ),
        ) {
            alerts(lists, alert)
            if (groups.none { it.providers.isNotEmpty() }) {
                item(key = "empty", contentType = "note") {
                    Note(stringResource(R.string.providers_empty), Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
                }
            }
            for (group in groups) group(group, lists, from, returning, onOpen)
            if (lists.managed) {
                item(key = "add-plugin", contentType = "add") {
                    FilledTonalButton(
                        onClick = { onOpen(Destination.AddPlugin) },
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.padding(top = 24.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Text(stringResource(R.string.add_plugin), modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
                    }
                }
            }
        }
    }
}

/** The place in the list of the entry [key] names, counting the items before the groups. */
private fun itemIndex(groups: List<PluginGroup>, key: String, lists: RegistryLists, alert: String?): Int? {
    var index = listOfNotNull(alert, lists.warning).size + if (groups.none { it.providers.isNotEmpty() }) 1 else 0
    for (group in groups) {
        if (key == "plugin:${group.name}") return index
        index++
        for (provider in group.providers) {
            if (provider.name == key) return index
            index++
        }
    }
    return null
}

/** The page's alert and the warning that plugins could not be listed. */
fun LazyListScope.alerts(lists: RegistryLists?, alert: String?) {
    alert?.let { item(key = "alert", contentType = "alert") { AlertCard(it, Modifier.padding(bottom = 8.dp)) } }
    lists?.warning?.let { item(key = "warning", contentType = "alert") { AlertCard(it, Modifier.padding(bottom = 8.dp)) } }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun LazyListScope.group(
    group: PluginGroup,
    lists: RegistryLists,
    from: String?,
    returning: FocusRequester,
    onOpen: (Destination) -> Unit,
) {
    val headerKey = "plugin:${group.name}"
    item(key = "group:${group.name}", contentType = "group") {
        GroupHeading(
            group,
            canAdd = lists.managed && group.plugin?.loaded == true,
            onOpen = onOpen,
            modifier = if (from == headerKey) Modifier.focusRequester(returning) else Modifier,
        )
    }
    itemsIndexed(group.providers, key = { _, provider -> "provider:${provider.name}" }, contentType = { _, _ -> "provider" }) { index, provider ->
        ProviderRow(
            provider,
            lists.connections,
            ListItemDefaults.segmentedShapes(index, group.providers.size),
            onOpen = { onOpen(Destination.Provider(provider.name)) },
            modifier = Modifier
                .padding(bottom = ListItemDefaults.SegmentedGap)
                .then(if (from == provider.name) Modifier.focusRequester(returning) else Modifier),
        )
    }
}

/**
 * A plugin's name over its providers, opening its page, with a mark when it
 * failed to load and **+** to add a provider of it. Providers Fleet could
 * not read sit under “Unknown plugin”, which has no page.
 */
@Composable
private fun GroupHeading(group: PluginGroup, canAdd: Boolean, onOpen: (Destination) -> Unit, modifier: Modifier = Modifier) {
    val name = group.name
    val failed = group.plugin?.failed == true
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (name == null) {
            Text(
                stringResource(R.string.unknown_plugin),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() },
            )
            return@Row
        }
        val description = if (failed) stringResource(R.string.plugin_failed_to_load, name) else name
        Row(
            modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button) { onOpen(Destination.Plugin(name)) }
                .padding(horizontal = 4.dp)
                .semantics(mergeDescendants = true) {
                    heading()
                    contentDescription = description
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (failed) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
            }
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        if (canAdd) {
            IconButton(onClick = { onOpen(Destination.NewProvider(name)) }) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.add_plugin_provider, name))
            }
        }
    }
}
