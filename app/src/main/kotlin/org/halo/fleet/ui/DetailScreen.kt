package org.halo.fleet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import org.halo.fleet.ui.agents.BackToAgentsButton
import org.halo.fleet.ui.connection.ConnectionPill
import org.halo.fleet.ui.connection.ConnectionPillState

/**
 * A screen beside or over the agent list, such as an agent or a new agent.
 * Where the list is not showing, it offers the way back and the connection
 * status, which the list shows otherwise. A [navigationIcon] of its own,
 * such as a subagent's way up to its parent, takes the way back's place.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DetailScreen(
    title: String,
    listShowing: Boolean,
    stalled: Int,
    connection: ConnectionPillState?,
    live: Boolean,
    onBack: () -> Unit,
    onRetryConnection: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: (@Composable () -> Unit)? = null,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit = {},
) {
    // Keyboard focus goes to the way back when the connection's button goes away.
    val nearbyFocus = remember { FocusRequester() }
    val navigation: @Composable () -> Unit = {
        Box(Modifier.focusRequester(nearbyFocus)) {
            if (navigationIcon != null) navigationIcon() else if (!listShowing) BackToAgentsButton(stalled, onBack)
        }
    }
    Scaffold(
        modifier = modifier.fillMaxSize().semantics { paneTitle = title },
        topBar = {
            if (subtitle == null) {
                TopAppBar(
                    title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = navigation,
                    actions = actions,
                )
            } else {
                TopAppBar(
                    title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    subtitle = subtitle,
                    navigationIcon = navigation,
                    actions = actions,
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding)) {
            if (!listShowing) ConnectionPill(connection, live, onRetryConnection, nearbyFocus)
            content()
        }
    }
}
