package org.halo.fleet.ui.roles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.halo.fleet.R
import org.halo.fleet.ui.EmptyState
import org.halo.fleet.ui.RetryButton
import org.halo.fleet.ui.trace.monospace

/**
 * A page of the role screens: a large top app bar that collapses as the
 * content scrolls, with the way back and the page's [actions]. The
 * [subtitle] is a name in code unless [subtitleCode] is false.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RoleScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleCode: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    // Segmented rows are surface colored, and stand out from a container behind them.
    val background = MaterialTheme.colorScheme.surfaceContainer
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .semantics { paneTitle = title },
        containerColor = background,
        topBar = {
            // On a wide pane the title lines up with the content's column.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                LargeFlexibleTopAppBar(
                    title = { Text(title, Modifier.semantics { heading() }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    subtitle = subtitle?.let {
                        {
                            val style = MaterialTheme.typography.titleSmall
                            Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (subtitleCode) style.monospace() else style)
                        }
                    },
                    navigationIcon = { BackButton(onBack) },
                    actions = actions,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = background, scrolledContainerColor = background),
                    scrollBehavior = scrollBehavior,
                    modifier = Modifier.widthIn(max = RoleContentWidth),
                )
            }
        },
        floatingActionButton = floatingActionButton,
        content = content,
    )
}

@Composable
fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.navigate_back))
    }
}

/** Quietly marks a role that is not offered for new agents, or a tool not offered to the model. */
@Composable
fun HiddenBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            stringResource(R.string.role_hidden_badge),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** A section's heading above its rows. */
@Composable
fun SectionHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/**
 * A page that has not loaded: “Loading…” once it is slow, or why it failed
 * with **Retry**. What is missing offers [onNewRole] instead, when given.
 */
@Composable
fun PageStatus(
    state: PageLoad<*>,
    failedMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onNewRole: (() -> Unit)? = null,
) {
    val fill = modifier.fillMaxSize()
    when (state) {
        is PageLoad.Loading -> if (state.slow) EmptyState(null, stringResource(R.string.loading), fill)
        is PageLoad.Failed -> EmptyState(
            if (state.missing) R.drawable.ic_search else R.drawable.ic_error,
            failedMessage,
            fill,
            detail = state.detail,
            action = when {
                !state.missing -> {
                    { RetryButton(onRetry) }
                }
                onNewRole != null -> {
                    { NewRoleButton(onNewRole) }
                }
                else -> null
            },
        )
        is PageLoad.Loaded -> Unit
    }
}

/** How wide a role page's content grows on large screens. */
val RoleContentWidth = 720.dp

/** The tonal **New role** a missing role offers in place of **Retry**. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NewRoleButton(onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, shapes = ButtonDefaults.shapes()) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
        Text(stringResource(R.string.new_role))
    }
}

/** What a role's page or editor says when its role did not load. */
@Composable
fun roleFailedMessage(name: String, state: PageLoad<*>): String =
    if ((state as? PageLoad.Failed)?.missing == true) stringResource(R.string.role_missing, name) else stringResource(R.string.role_load_failed)
