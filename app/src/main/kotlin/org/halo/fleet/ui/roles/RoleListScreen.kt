package org.halo.fleet.ui.roles

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.ui.trace.monospace

/**
 * Every role, hidden ones included, with **New role**. Returning from a
 * role focuses its entry, named by [from].
 */
@Composable
fun RoleListScreen(
    state: PageLoad<List<RoleSummary>>,
    from: String?,
    onBack: () -> Unit,
    onOpenRole: (String) -> Unit,
    onNewRole: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    RoleScaffold(
        title = stringResource(R.string.roles_title),
        onBack = onBack,
        modifier = modifier,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewRole,
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.new_role)) },
            )
        },
    ) { padding ->
        when (state) {
            is PageLoad.Loaded -> if (state.value.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.roles_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                RoleEntries(state.value, from, padding, onOpenRole)
            }
            else -> PageStatus(state, stringResource(R.string.roles_failed), onRetry, Modifier.padding(padding))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RoleEntries(roles: List<RoleSummary>, from: String?, padding: PaddingValues, onOpenRole: (String) -> Unit) {
    val listState = rememberLazyListState()
    val returning = remember { FocusRequester() }
    LaunchedEffect(roles, from) {
        val index = roles.indexOfFirst { it.name == from }
        if (index < 0) return@LaunchedEffect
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
                bottom = padding.calculateBottomPadding() + 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            itemsIndexed(roles, key = { _, role -> role.name }, contentType = { _, _ -> "role" }) { index, role ->
                SegmentedListItem(
                    onClick = { onOpenRole(role.name) },
                    shapes = ListItemDefaults.segmentedShapes(index, roles.size),
                    modifier = if (role.name == from) Modifier.focusRequester(returning) else Modifier,
                    supportingContent = role.description?.ifEmpty { null }?.let {
                        { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    },
                ) {
                    RoleHeadline(role)
                }
            }
        }
    }
}

/** The role's title, its name in code when the title says something else, and whether it is hidden. */
@Composable
private fun RoleHeadline(role: RoleSummary) {
    Column {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(role.label)
            if (role.hidden) HiddenBadge()
        }
        // The name is shown beside a title that says something else, not one that repeats it.
        val title = role.title?.ifEmpty { null }
        if (title != null && !title.equals(role.name, ignoreCase = true)) {
            Text(
                role.name,
                style = MaterialTheme.typography.bodySmall.monospace(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
