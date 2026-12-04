package org.halo.fleet.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import org.halo.fleet.ui.agents.BackToAgentsButton
import org.halo.fleet.ui.connection.ConnectionPill
import org.halo.fleet.ui.connection.ConnectionPillState

/**
 * A screen beside or over the agent list, such as an agent or a new agent.
 * Where the list is not showing, it offers the way back and the connection
 * status, which the list shows otherwise.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    content: @Composable () -> Unit = {},
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { if (!listShowing) BackToAgentsButton(stalled, onBack) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding)) {
            if (!listShowing) ConnectionPill(connection, live, onRetryConnection)
            content()
        }
    }
}
