package org.halo.fleet.ui

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.LocalListDetailSceneScope
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.ui.NavDisplay
import org.halo.fleet.R
import org.halo.fleet.SignedInSession
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.agents.AgentListPane
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.agents.agentListContent
import org.halo.fleet.ui.connection.connectionPill

/** The signed-in app. It follows Fleet while it is in the foreground. */
@Composable
fun SignedInApp(signedIn: SignedInSession, onSignOut: () -> Unit) {
    LifecycleStartEffect(signedIn) {
        signedIn.start()
        onStopOrDispose { signedIn.stop() }
    }
    val backStack = rememberSerializable(serializer = NavBackStackSerializer(Destination.serializer())) {
        NavBackStack<Destination>(Destination.AgentList)
    }
    LaunchedEffect(signedIn) {
        // A deleted agent's screen closes wherever it was deleted.
        signedIn.agents.removals.collect { removed ->
            backStack.removeAll { it is Destination.Agent && it.id in removed }
        }
    }
    val list by signedIn.agents.state.collectAsStateWithLifecycle()
    val roleTitles by signedIn.roles.titles.collectAsStateWithLifecycle()
    val connection by signedIn.connection.state.collectAsStateWithLifecycle()
    // Each launch starts with Ready.
    var section by rememberSaveable { mutableStateOf(Section.Ready) }
    LaunchedEffect(section) { signedIn.agents.showSettled(section == Section.Settled) }
    AgentNavigation(
        backStack = backStack,
        serverLabel = signedIn.session.server.label,
        list = list,
        roleTitles = roleTitles,
        connection = connection,
        section = section,
        onChooseSection = { section = it },
        onLoadSettled = signedIn.agents::loadSettled,
        onRetryConnection = signedIn::retryNow,
        onSignOut = onSignOut,
    )
}

/**
 * The agent list and the screen it opens: side by side on wide windows, and
 * one over the other on phones, where back returns to the list.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun AgentNavigation(
    backStack: NavBackStack<Destination>,
    serverLabel: String,
    list: AgentListState,
    roleTitles: Map<String, String>,
    connection: ConnectionState,
    section: Section,
    onChooseSection: (Section) -> Unit,
    onLoadSettled: () -> Unit,
    onRetryConnection: () -> Unit,
    onSignOut: () -> Unit,
) {
    val content = remember(list, section, roleTitles) { agentListContent(list, section, roleTitles) }
    val pill = connectionPill(connection, listLive = list.status == SubscriptionStatus.Live)
    val live = connection.stage == Connectivity.Stage.Live
    val openAgent = (backStack.lastOrNull() as? Destination.Agent)?.id
    // The list stays at the root, with at most one screen over or beside it.
    fun show(destination: Destination) {
        if (backStack.lastOrNull() == destination) return
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        backStack.add(destination)
    }
    NavDisplay(
        backStack = backStack,
        modifier = Modifier.background(MaterialTheme.colorScheme.surface),
        onBack = { backStack.removeLastOrNull() },
        sceneStrategies = listOf(rememberListDetailSceneStrategy()),
        entryProvider = entryProvider {
            entry<Destination.AgentList>(metadata = ListDetailSceneStrategy.listPane()) {
                AgentListPane(
                    serverLabel = serverLabel,
                    content = content,
                    section = section,
                    openAgent = openAgent,
                    connection = pill,
                    live = live,
                    onChooseSection = onChooseSection,
                    onOpenAgent = { show(Destination.Agent(it)) },
                    onNewAgent = { show(Destination.NewAgent) },
                    onLoadSettled = onLoadSettled,
                    onRetryConnection = onRetryConnection,
                    onSignOut = onSignOut,
                )
            }
            entry<Destination.Agent>(metadata = ListDetailSceneStrategy.detailPane()) { key ->
                val summary = list.agents[key.id]
                DetailScreen(
                    title = summary?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
                        ?: stringResource(R.string.agent_fallback_title, key.id.takeLast(6)),
                    listShowing = LocalListDetailSceneScope.current != null,
                    stalled = content.stalled,
                    connection = pill,
                    live = live,
                    onBack = { backStack.removeLastOrNull() },
                    onRetryConnection = onRetryConnection,
                )
            }
            entry<Destination.NewAgent>(metadata = ListDetailSceneStrategy.detailPane()) {
                DetailScreen(
                    title = stringResource(R.string.new_agent),
                    listShowing = LocalListDetailSceneScope.current != null,
                    stalled = content.stalled,
                    connection = pill,
                    live = live,
                    onBack = { backStack.removeLastOrNull() },
                    onRetryConnection = onRetryConnection,
                )
            }
        },
    )
}
