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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import org.halo.fleet.ui.agents.BackToAgentsButton
import org.halo.fleet.ui.connection.ConnectionPill
import org.halo.fleet.ui.connection.ConnectionPillState

/**
 * A screen beside or over the agent list, such as an agent or a new agent.
 * Where the list is not showing, it offers the way back and the connection
 * status, which the list shows otherwise. A [navigationIcon] of its own,
 * such as a subagent's way up to its parent, takes the way back's place.
 * Where the list toggle sits over the bar on a wide window, the bar leaves
 * room for it before the screen's own navigation icon.
 * Screen readers hear [paneTitle] as the screen opens, where the title
 * alone would not say whose the screen is.
 * Content finds the screen's [HeaderFocus] in [LocalHeaderFocus].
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
    /** The state screen readers hear with the title, where no line under it shows the state. */
    titleState: String? = null,
    paneTitle: String = title,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit = {},
) {
    // Keyboard focus goes to the way back, or the list toggle in its place, when the connection's button goes away.
    val toggleFocus = LocalListToggleFocus.current
    val navigationFocus = remember { FocusRequester() }
    val nearbyFocus = if (toggleFocus != null && navigationIcon == null) toggleFocus else navigationFocus
    val appFocused = LocalAppFocused.current
    val header = remember { HeaderFocus(appFocused) }
    val navigation: @Composable () -> Unit = {
        Box(Modifier.focusRequester(navigationFocus)) {
            AfterListToggle {
                when {
                    navigationIcon != null -> navigationIcon()
                    !listShowing && toggleFocus == null -> BackToAgentsButton(stalled, onBack)
                }
            }
        }
    }
    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .semantics { this.paneTitle = paneTitle }
            .onFocusChanged { header.screenFocused = it.hasFocus },
        topBar = {
            val barModifier = Modifier.focusRequester(header.requester).onFocusChanged { header.focused = it.hasFocus }
            val heading: @Composable () -> Unit = {
                Text(
                    title,
                    Modifier.semantics {
                        heading()
                        titleState?.let { stateDescription = it }
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TopAppBar(title = heading, modifier = barModifier, navigationIcon = navigation, actions = actions)
        },
    ) { padding ->
        Column(Modifier.padding(padding).consumeWindowInsets(padding)) {
            if (!listShowing) ConnectionPill(connection, live, onRetryConnection, nearbyFocus)
            CompositionLocalProvider(LocalHeaderFocus provides header, content = content)
        }
    }
}

