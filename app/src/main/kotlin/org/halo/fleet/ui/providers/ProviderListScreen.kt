package org.halo.fleet.ui.providers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.providers.ProviderRecord
import org.halo.fleet.providers.RegistryLists
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.form.SummaryRow
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.PageStatus
import org.halo.fleet.ui.roles.RoleContentWidth
import org.halo.fleet.ui.roles.RoleScaffold

/**
 * The providers, one list by name, each saying in a line what kind it is
 * and its state. When Fleet can manage them, **Add provider** floats over
 * the list, and a **Plugins** row ends it. Returning from a provider or
 * the plugins focuses its row, named by [from].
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
    RoleScaffold(
        title = stringResource(R.string.providers_title),
        onBack = onBack,
        modifier = modifier,
        floatingActionButton = {
            if (lists?.managed == true) {
                ExtendedFloatingActionButton(
                    onClick = { onOpen(Destination.NewProvider()) },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.add_provider)) },
                )
            }
        },
    ) { padding ->
        if (lists == null) {
            PageStatus(listsStatus(load), stringResource(R.string.providers_failed), onRetry, Modifier.padding(padding))
        } else {
            ProviderEntries(lists, load.alert, from, padding, onOpen)
        }
    }
}

/** What a page that has no lists yet shows: “Loading…” once slow, or why they failed. */
fun listsStatus(load: ListsLoad): PageLoad<Nothing> =
    load.failure?.let { PageLoad.Failed(missing = false, detail = it) } ?: PageLoad.Loading(slow = load.slow)

/** The key of the Plugins row, for returning focus to it. */
const val PLUGINS_ROW = "plugins"

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProviderEntries(lists: RegistryLists, alert: String?, from: String?, padding: PaddingValues, onOpen: (Destination) -> Unit) {
    val providers = lists.sorted
    val listState = rememberLazyListState()
    val returning = remember { FocusRequester() }
    LaunchedEffect(from) {
        val key = from ?: return@LaunchedEffect
        val index = itemIndex(lists, key, alert) ?: return@LaunchedEffect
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
                // Clear of the floating button.
                bottom = padding.calculateBottomPadding() + 96.dp,
            ),
        ) {
            alerts(lists, alert)
            if (providers.isEmpty()) {
                item(key = "empty", contentType = "note") {
                    Note(stringResource(R.string.providers_empty), Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
                }
            }
            providerRows(providers, lists, from, returning, onOpen)
            if (lists.managed) {
                item(key = PLUGINS_ROW, contentType = "row") {
                    val names = lists.pluginGroups.mapNotNull { it.name }
                    SummaryRow(
                        label = stringResource(R.string.plugins_title),
                        summary = names.joinToString(", ").ifEmpty { stringResource(R.string.no_plugins) },
                        index = 0,
                        count = 1,
                        onClick = { onOpen(Destination.Plugins) },
                        leading = { Icon(painterResource(R.drawable.ic_extension), contentDescription = null) },
                        trailing = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
                        modifier = Modifier
                            .padding(top = 24.dp)
                            .then(if (from == PLUGINS_ROW) Modifier.focusRequester(returning) else Modifier),
                    )
                }
            }
        }
    }
}

/** The place in the list of the row [key] names, counting the items before the providers. */
private fun itemIndex(lists: RegistryLists, key: String, alert: String?): Int? {
    val before = listOfNotNull(alert, lists.warning).size + if (lists.providers.isEmpty()) 1 else 0
    if (key == PLUGINS_ROW) return before + lists.providers.size
    return lists.sorted.indexOfFirst { it.name == key }.takeIf { it >= 0 }?.let { before + it }
}

/** The page's alert and the warning that plugins could not be listed. */
fun LazyListScope.alerts(lists: RegistryLists?, alert: String?) {
    alert?.let { item(key = "alert", contentType = "alert") { AlertCard(it, Modifier.padding(bottom = 8.dp)) } }
    lists?.warning?.let { item(key = "warning", contentType = "alert") { AlertCard(it, Modifier.padding(bottom = 8.dp)) } }
}

/** Providers as one group of rows, each opening its page, the one named [from] taking focus on return. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun LazyListScope.providerRows(
    providers: List<ProviderRecord>,
    lists: RegistryLists,
    from: String?,
    returning: FocusRequester?,
    onOpen: (Destination) -> Unit,
    showKind: Boolean = true,
) {
    itemsIndexed(providers, key = { _, provider -> "provider:${provider.name}" }, contentType = { _, _ -> "provider" }) { index, provider ->
        ProviderRow(
            provider,
            kind = if (showKind) kindOf(provider, lists) else null,
            connections = lists.connections,
            shapes = ListItemDefaults.segmentedShapes(index, providers.size),
            onOpen = { onOpen(Destination.Provider(provider.name)) },
            modifier = Modifier
                .padding(bottom = ListItemDefaults.SegmentedGap)
                .then(if (returning != null && from == provider.name) Modifier.focusRequester(returning) else Modifier),
        )
    }
}

/** The kind of provider: its plugin's title, or the plugin's name when Fleet doesn't list it. */
fun kindOf(provider: ProviderRecord, lists: RegistryLists): String? =
    provider.plugin?.let { plugin -> lists.group(plugin)?.plugin?.title ?: plugin }
