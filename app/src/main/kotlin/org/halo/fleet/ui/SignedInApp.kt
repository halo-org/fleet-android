package org.halo.fleet.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.LocalListDetailSceneScope
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.scene.SceneStrategy
import org.halo.fleet.ui.back.BackPreviewNavDisplay
import org.halo.fleet.ui.back.LocalBackStackTop
import org.halo.fleet.ui.back.BackPreviewState
import org.halo.fleet.ui.back.BackPreviewHandler
import org.halo.fleet.ui.back.rememberBackPreviewState
import org.halo.fleet.R
import org.halo.fleet.SignedInSession
import org.halo.fleet.api.ConnectionState
import org.halo.fleet.api.Connectivity
import org.halo.fleet.api.SubscriptionStatus
import org.halo.fleet.sync.AgentListState
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.ui.actions.ActionDialogs
import org.halo.fleet.ui.actions.StatusMenuPopup
import org.halo.fleet.ui.actions.perform
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.agents.AgentListPane
import org.halo.fleet.ui.agents.RowMenu
import org.halo.fleet.ui.agents.Section
import org.halo.fleet.ui.agents.agentListContent
import org.halo.fleet.ui.connection.connectionPill
import org.halo.fleet.ui.newagent.LastRole
import org.halo.fleet.ui.newagent.NewAgentPane
import org.halo.fleet.ui.newagent.NewAgentViewModel
import org.halo.fleet.ui.providers.ProviderDestination
import org.halo.fleet.ui.roles.RoleDestination
import org.halo.fleet.ui.composer.ComposerEvent
import org.halo.fleet.ui.composer.NEW_AGENT
import org.halo.fleet.ui.composer.NewAgentComposer
import org.halo.fleet.ui.composer.imageFiles
import android.content.Context
import android.widget.Toast
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.zIndex
import androidx.core.content.edit
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import org.halo.fleet.AppContainer
import org.halo.fleet.session.LOCAL_NETWORK_PERMISSION
import org.halo.fleet.session.needsLocalNetworkAccess
import org.halo.fleet.ui.settings.SettingsRoute
import org.halo.fleet.ui.skills.SkillDestination
import org.halo.fleet.ui.subagents.SubagentsScreen
import org.halo.fleet.ui.usage.UsageRoute
import org.halo.fleet.ui.trace.TraceBesideDetails
import kotlinx.serialization.json.JsonObject

/**
 * Asks once for the local network permission when Fleet cannot be reached
 * and its address may be on the local network, as for a session from
 * before Android 17 or after the permission was taken away. A VPN reaches
 * such addresses without it, so nothing is asked while Fleet answers.
 * Given, the session starts again, so every read retries at once.
 */
@Composable
private fun AskForLocalNetwork(signedIn: SignedInSession) {
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            signedIn.stop()
            signedIn.start()
        } else {
            Toast.makeText(context, R.string.local_network_denied, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(signedIn) {
        if (asked || !signedIn.session.server.onLocalNetwork) return@LaunchedEffect
        signedIn.connection.state.first { it.stage == Connectivity.Stage.Lost }
        if (!context.needsLocalNetworkAccess(signedIn.session.server)) return@LaunchedEffect
        asked = true
        permission.launch(LOCAL_NETWORK_PERMISSION)
    }
}

/** The signed-in app. It follows Fleet while it is in the foreground. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun SignedInApp(signedIn: SignedInSession, container: AppContainer) {
    LifecycleStartEffect(signedIn) {
        signedIn.start()
        onStopOrDispose { signedIn.stop() }
    }
    LaunchedEffect(signedIn) {
        // Settings usually opens knowing which rows it has, rather than adding them as it opens.
        signedIn.findSkills()
        signedIn.findUsage()
    }
    val backStack = rememberSerializable(serializer = NavBackStackSerializer(Destination.serializer())) {
        NavBackStack<Destination>(Destination.AgentList)
    }
    LaunchedEffect(signedIn) {
        // A deleted agent's screen closes wherever it was deleted.
        signedIn.agents.removals.collect { removed ->
            if (backStack.closeRemoved(removed, signedIn.actions::requestedDeletion)) signedIn.composer.messages.show(AGENT_DELETED)
        }
    }
    LaunchedEffect(signedIn) {
        // A tapped notification opens its agent.
        container.openAgent.filterNotNull().collect { agent ->
            container.openAgent.value = null
            backStack.show(Destination.Agent(agent))
        }
    }
    val twoPane = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
    val currentTwoPane by rememberUpdatedState(twoPane)
    val newAgentFocus = remember { FocusRequester() }
    LaunchedEffect(signedIn) {
        // The launcher's New agent shortcut.
        container.openNewAgent.filter { it }.collect {
            container.openNewAgent.value = false
            backStack.showNewAgent(currentTwoPane)
        }
    }
    // No notification shows for the agent on screen, and opening it closes its notification.
    val shownAgent = (backStack.lastOrNull() as? Destination.Agent)?.id
    LifecycleStartEffect(shownAgent) {
        signedIn.notifications.showing(shownAgent)
        onStopOrDispose { signedIn.notifications.showing(null) }
    }
    val listToggle = rememberListToggle(backStack)
    // What Ctrl+B left to show the list on a phone, to return to with it again.
    val hiddenScreens = remember { mutableStateListOf<Destination>() }
    LaunchedEffect(signedIn, twoPane) {
        container.shortcuts.collect { shortcut ->
            when (shortcut) {
                Shortcut.NewAgent -> if (backStack.newAgentBesideList(twoPane)) {
                    runCatching { newAgentFocus.requestFocus() }
                } else {
                    backStack.show(Destination.NewAgent)
                }
                Shortcut.ToggleList -> if (twoPane) {
                    listToggle.toggle()
                } else if (backStack.size > 1) {
                    hiddenScreens.clear()
                    hiddenScreens += backStack.drop(1)
                    while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
                } else {
                    backStack += hiddenScreens
                    hiddenScreens.clear()
                }
            }
        }
    }
    val signingOut by container.signingOut.collectAsStateWithLifecycle()
    val list by signedIn.agents.state.collectAsStateWithLifecycle()
    val roleTitles by signedIn.roles.titles.collectAsStateWithLifecycle()
    val connection by signedIn.connection.state.collectAsStateWithLifecycle()
    val heldStall by signedIn.heldStall.collectAsStateWithLifecycle()
    // Like the screen's menu, a row's does not open while an inbox or pin write runs.
    val rowMenu = remember(signedIn) {
        RowMenu(available = { !signedIn.actions.writing }) { agent, expanded, focusFirst, onClose ->
            ListRowMenu(signedIn, agent, expanded, focusFirst, onClose)
        }
    }
    val context = LocalContext.current.applicationContext
    // The new-agent form lasts as long as the session, through configuration changes.
    val newAgent = viewModel(key = "new-agent-${System.identityHashCode(signedIn)}") {
        NewAgentViewModel(signedIn.roles, LastRole(context, signedIn.session.server.toString()))
    }
    val roleFocus = remember { FocusRequester() }
    LaunchedEffect(signedIn) {
        signedIn.composer.events.collect { event ->
            when (event) {
                is ComposerEvent.Created -> {
                    newAgent.created(event.role)
                    backStack.openCreated(event.agent, currentTwoPane)
                }
                is ComposerEvent.Restored -> {
                    val fingerprint = event.fingerprint
                    if (fingerprint.agent != null) {
                        backStack.show(Destination.Agent(fingerprint.agent))
                    } else {
                        fingerprint.role?.let { newAgent.restore(it, fingerprint.parameters ?: JsonObject(emptyMap())) }
                        backStack.showNewAgent(currentTwoPane)
                    }
                }
            }
        }
    }
    LaunchedEffect(signedIn) {
        // Content shared to the app goes into the draft of the agent it was shared to, or of a new agent.
        container.shared.filter { it.isNotEmpty() }.collect {
            for (shared in container.shared.getAndUpdate { emptyList() }) {
                val agent = shared.agent
                if (agent != null) backStack.show(Destination.Agent(agent)) else backStack.showNewAgent(currentTwoPane)
                val draft = agent ?: NEW_AGENT
                shared.text?.let { signedIn.composer.share(draft, it) }
                if (shared.images.isNotEmpty()) signedIn.composer.attach(draft, imageFiles(context.contentResolver, shared.images))
            }
        }
    }
    LaunchedEffect(signedIn) {
        // An address shared to the app goes to the sign-in waiting for it, on its provider's page.
        container.sharedText.filterNotNull().collect { text ->
            container.sharedText.value = null
            val provider = signedIn.signIns.receive(text)
            if (provider == null) {
                Toast.makeText(context, R.string.no_sign_in_waiting, Toast.LENGTH_SHORT).show()
            } else if (backStack.lastOrNull() != Destination.Provider(provider)) {
                backStack.show(Destination.Providers)
                backStack.add(Destination.Provider(provider))
            }
        }
    }
    AskForLocalNetwork(signedIn)
    // Each launch starts with Ready.
    var section by rememberSaveable { mutableStateOf(Section.Ready) }
    LaunchedEffect(section) { signedIn.agents.showSettled(section == Section.Settled) }
    AgentNavigation(
        backStack = backStack,
        list = list,
        roleTitles = roleTitles,
        connection = connection,
        heldStall = heldStall,
        section = section,
        onChooseSection = { section = it },
        onLoadSettled = signedIn.agents::loadSettled,
        onRetryConnection = signedIn::retryNow,
        listHidden = twoPane && listToggle.hidden,
        onToggleList = if (twoPane) listToggle::toggle else null,
        rowMenu = rowMenu,
        onFocusNewAgent = { runCatching { newAgentFocus.requestFocus() } },
        agentScreen = { agent, chrome ->
            AgentScreen(signedIn, agent, list.agents, roleTitles, chrome)
        },
        subagentsScreen = { destination, chrome ->
            SubagentsScreen(signedIn, destination.parent, destination.call, list.agents, roleTitles, chrome)
        },
        roleScreen = { destination -> RoleDestination(destination, signedIn, newAgent, backStack) },
        providerScreen = { destination -> ProviderDestination(destination, signedIn.providers, signedIn.signIns, backStack) },
        skillScreen = { destination -> SkillDestination(destination, signedIn.skills, signedIn.pages, backStack) },
        usageScreen = { UsageRoute(signedIn.usage, signedIn.usageChoices, onBack = { backStack.removeLastOrNull() }) },
        settingsScreen = {
            SettingsRoute(
                signedIn = signedIn,
                unreachable = connection.stage == Connectivity.Stage.Lost,
                signingOut = signingOut,
                onBack = { backStack.removeLastOrNull() },
                onOpenRoles = { backStack.add(Destination.Roles) },
                onOpenSkills = { backStack.add(Destination.Skills) },
                onOpenProviders = { backStack.add(Destination.Providers) },
                onOpenUsage = { backStack.add(Destination.Usage) },
                onSignOut = { container.signOut(signedIn.session) },
            )
        },
        newAgent = {
            NewAgentPane(newAgent, roleFocus) { chips ->
                val list by newAgent.roleList.collectAsStateWithLifecycle()
                NewAgentComposer(signedIn.composer, newAgent, newAgent.page(list), roleFocus, signedIn.images, chips = chips, focusRequester = newAgentFocus)
            }
        },
    )
    ListActionDialogs(signedIn, list.agents, roleTitles)
}

/**
 * The status menu of an agent long-pressed in the list. The agent's own
 * metadata is not loaded there, so its summary stands in for renaming, and
 * background work is not offered.
 */
@Composable
private fun ListRowMenu(signedIn: SignedInSession, agent: String, expanded: Boolean, focusFirst: Boolean, onClose: () -> Unit) {
    val list by signedIn.agents.state.collectAsStateWithLifecycle()
    val clock = LocalClock.current
    val agents = list.agents
    val menu = statusMenu(agents[agent], details = null, renamable = true)
    if (expanded && menu == null) LaunchedEffect(agent) { onClose() }
    if (menu != null) {
        StatusMenuPopup(menu, expanded, focusFirst, onDismiss = onClose) { action ->
            signedIn.actions.perform(action, agent, agents[agent], details = null, { signedIn.composer.stopBackground(agent) }, clock, fromList = true)
        }
    }
}

/** The dialogs a row's status menu opens. */
@Composable
private fun ListActionDialogs(signedIn: SignedInSession, agents: Agents, roleTitles: Map<String, String>) {
    val actions = signedIn.actions
    val clock = LocalClock.current
    ActionDialogs(
        actions = actions,
        agents = agents,
        roleTitles = roleTitles,
        agent = null,
        working = false,
        onSnooze = { until -> actions.dialog?.agent?.let { agents[it] as? RootSummary }?.let { actions.snoozeUntil(it, until, clock.millis()) } },
    )
}

private const val AGENT_DELETED = "This agent was deleted."

/**
 * The agent list and the screen it opens: side by side on wide windows, and
 * one over the other on phones, where back returns to the list. With nothing
 * open on a wide window, the new-agent page shows beside the list.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun AgentNavigation(
    backStack: NavBackStack<Destination>,
    list: AgentListState,
    roleTitles: Map<String, String>,
    connection: ConnectionState,
    section: Section,
    onChooseSection: (Section) -> Unit,
    onLoadSettled: () -> Unit,
    onRetryConnection: () -> Unit,
    agentScreen: @Composable (agent: Destination.Agent, chrome: DetailChrome) -> Unit,
    subagentsScreen: @Composable (destination: Destination.Subagents, chrome: DetailChrome) -> Unit = { _, _ -> },
    newAgent: @Composable () -> Unit = {},
    /** Focuses the composer of the new-agent page beside the list. */
    onFocusNewAgent: () -> Unit = {},
    heldStall: String? = null,
    rowMenu: RowMenu? = null,
    roleScreen: @Composable (Destination) -> Unit = {},
    providerScreen: @Composable (Destination) -> Unit = {},
    skillScreen: @Composable (Destination) -> Unit = {},
    usageScreen: @Composable () -> Unit = {},
    settingsScreen: @Composable () -> Unit = {},
    listHidden: Boolean = false,
    /** Hides or shows the list beside the open screen, on windows wide enough for both. */
    onToggleList: (() -> Unit)? = null,
) {
    // Where the list leaves too little room beside it for Trace and a row's details, it steps aside while they show.
    var besideDetails by remember { mutableStateOf<BesideDetails?>(null) }
    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val listWouldMakeRoom = directive.maxHorizontalPartitions > 1 &&
        windowWidth - directive.defaultPanePreferredWidth - directive.horizontalPartitionSpacerSize < TraceBesideDetails
    val listMakesRoom = !listHidden && listWouldMakeRoom
    val detailsInTheWay = besideDetails?.takeIf { listWouldMakeRoom && backStack.lastOrNull() is Destination.Agent }
    val steppedAside = listMakesRoom && detailsInTheWay != null
    val hidden = listHidden || steppedAside
    // Showing the list, by its button or Ctrl+B, closes details it has no room beside.
    LaunchedEffect(listHidden) {
        if (!listHidden) detailsInTheWay?.close()
    }
    val twoPane = directive.maxHorizontalPartitions > 1
    // On a wide window one toggle stays over the top bars' navigation slot at the window's start as the panes slide under it.
    val showToggle = twoPane && onToggleList != null
    val toggleFocus = remember { FocusRequester() }
    // Where the list stepped aside for details, bringing it back closes them.
    val onToggle: () -> Unit = { if (steppedAside) detailsInTheWay?.close?.invoke() else onToggleList?.invoke() }
    val content = remember(list, section, roleTitles, heldStall) { agentListContent(list, section, roleTitles, heldStall) }
    val pill = connectionPill(connection, listLive = list.status == SubscriptionStatus.Live)
    val live = connection.stage == Connectivity.Stage.Live
    val connectionDown = connection.stage == Connectivity.Stage.Lost || connection.stage == Connectivity.Stage.Offline
    // Subagents and their lists open over their parents, so the list marks the agent at the bottom of that stack.
    val openAgent = backStack.lastOrNull()?.takeIf { it is Destination.Agent || it is Destination.Subagents }
        ?.let { backStack.firstNotNullOfOrNull { it as? Destination.Agent }?.id }
    val newAgentScreen: @Composable () -> Unit = {
        DetailScreen(
            title = stringResource(R.string.new_agent),
            listShowing = LocalListDetailSceneScope.current != null && !hidden,
            stalled = content.stalled,
            connection = pill,
            live = live,
            onBack = { backStack.removeLastOrNull() },
            onRetryConnection = onRetryConnection,
            content = newAgent,
        )
    }
    var appFocused by remember { mutableStateOf(false) }
    val paneBack = rememberBackPreviewState(replaces = true)
    val transitions = rememberTransitions()
    // A screen in the detail pane, which [key] is on the back stack, or with none, the new-agent page beside the list.
    val pane: @Composable (key: Destination?, content: @Composable () -> Unit) -> Unit = { key, content ->
        val top = if (key == null) backStack.size == 1 else backStack.lastOrNull() == key
        val below = backStack.getOrNull(backStack.lastIndex - 1)
        // Back previews the pane alone where it returns to another screen in the pane, beside the list or not.
        val stayInPane = LocalListDetailSceneScope.current != null && below != null && (!hidden || below != Destination.AgentList)
        val toggleOver = showToggle && hidden && LocalListDetailSceneScope.current != null
        CompositionLocalProvider(LocalListToggleFocus provides toggleFocus.takeIf { toggleOver }) {
            DetailPane(paneBack, previewsBack = top && key != null && stayInPane, onBack = { backStack.removeLastOrNull() }, content = content)
        }
    }
    val newAgentPane = rememberUpdatedState<@Composable () -> Unit> { pane(null) { newAgentScreen() } }
    val paneTransitions = remember(paneBack, newAgentPane, backStack) { DetailPaneTransitions(paneBack, newAgentPane, backStack) }
    CompositionLocalProvider(LocalAppFocused provides { appFocused }) {
        Box(Modifier.fillMaxSize().onFocusChanged { appFocused = it.hasFocus }) {
            // Composed first, so that keyboards reach it before the panes, and drawn over them.
            if (showToggle) ListToggleOverlay(hidden, content.stalled, toggleFocus, onToggle, Modifier.zIndex(1f))
            BackPreviewNavDisplay(
                backStack = backStack,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface),
                onBack = { backStack.removeLastOrNull() },
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
                sceneStrategies = listOf(listDetailStrategy(hidden, paneTransitions)),
                // A screen opened over another comes forward along the shared axis, and one that replaces it, such as the
                // next agent, fades through. Back moves as the predictive back gesture does, with or without one.
                transitionSpec = { from ->
                    val opened = targetState.previousEntries.lastOrNull()?.contentKey == from.entries.lastOrNull()?.contentKey
                    if (opened) transitions.sharedAxisX() else transitions.fadeThrough()
                },
                entryProvider = entryProvider {
                    entry<Destination.AgentList>(metadata = ListDetailSceneStrategy.listPane(detailPlaceholder = { paneTransitions.Placeholder() })) {
                        CompositionLocalProvider(LocalListToggleFocus provides toggleFocus.takeIf { showToggle }) {
                            AgentListPane(
                                titled = LocalListDetailSceneScope.current == null,
                                content = content,
                                section = section,
                                openAgent = openAgent,
                                connection = pill,
                                live = live,
                                onChooseSection = onChooseSection,
                                onOpenAgent = { backStack.show(Destination.Agent(it)) },
                                onNewAgent = {
                                    if (backStack.newAgentBesideList(twoPane)) onFocusNewAgent() else backStack.show(Destination.NewAgent)
                                },
                                onLoadSettled = onLoadSettled,
                                onRetryConnection = onRetryConnection,
                                onOpenSettings = { backStack.show(Destination.Settings) },
                                rowMenu = rowMenu,
                                handlesBack = LocalBackStackTop.current == Destination.AgentList,
                            )
                        }
                    }
                    entry<Destination.Agent>(metadata = DetailPaneMetadata) { key ->
                        val listShowing = LocalListDetailSceneScope.current != null && !hidden
                        val chrome = DetailChrome(
                            listShowing = listShowing,
                            onTop = LocalBackStackTop.current == key,
                            stalled = content.stalled,
                            connection = pill,
                            live = live,
                            connectionDown = connectionDown,
                            onBack = { backStack.removeLastOrNull() },
                            onRetryConnection = onRetryConnection,
                            onOpenSubagents = { id, call -> backStack.add(Destination.Subagents(id, call)) },
                            onOpenRole = { backStack.add(Destination.Role(it)) },
                            listMakesRoom = listMakesRoom && LocalListDetailSceneScope.current != null,
                            onDetailsBeside = { details, open ->
                                if (open) besideDetails = details else if (besideDetails === details) besideDetails = null
                            },
                            onOpenParent = backStack::openParent,
                            onLeftInbox = { id -> backStack.leftInbox(id, list.agents, listShowing) },
                        )
                        pane(key) { agentScreen(key, chrome) }
                    }
                    // An agent's subagents open over it in the same pane, and each opens over the list of them.
                    // Keyed so that no call ID can be mistaken for the screen of all of them.
                    entry<Destination.Subagents>(clazzContentKey = { "subagents:${it.parent}:" + (it.call?.let { call -> "call:$call" } ?: "all") }, metadata = DetailPaneMetadata) { key ->
                        val chrome = DetailChrome(
                            listShowing = LocalListDetailSceneScope.current != null && !hidden,
                            onTop = LocalBackStackTop.current == key,
                            stalled = content.stalled,
                            connection = pill,
                            live = live,
                            connectionDown = connectionDown,
                            onBack = { backStack.removeLastOrNull() },
                            onRetryConnection = onRetryConnection,
                            onOpenSubagent = { id -> backStack.add(Destination.Agent(id)) },
                            // A call's subagents give way to all of the agent's, which back leaves as it would have.
                            onOpenSubagents = { id, call ->
                                val index = backStack.lastIndexOf(key)
                                if (index >= 0) backStack[index] = Destination.Subagents(id, call)
                            },
                        )
                        pane(key) { subagentsScreen(key, chrome) }
                    }
                    entry<Destination.NewAgent>(metadata = DetailPaneMetadata) { pane(it) { newAgentScreen() } }
                    // Role pages open over the page they were opened from, beside the list where it shows.
                    entry<Destination.Roles>(metadata = DetailPaneMetadata) { pane(it) { roleScreen(it) } }
                    entry<Destination.Role>(metadata = DetailPaneMetadata) { pane(it) { roleScreen(it) } }
                    entry<Destination.EditRole>(metadata = DetailPaneMetadata) { pane(it) { roleScreen(it) } }
                    // Skill pages open the same way, as do provider and plugin pages.
                    entry<Destination.Skills>(metadata = DetailPaneMetadata) { pane(it) { skillScreen(it) } }
                    entry<Destination.Skill>(metadata = DetailPaneMetadata) { pane(it) { skillScreen(it) } }
                    entry<Destination.SkillFile>(metadata = DetailPaneMetadata) { pane(it) { skillScreen(it) } }
                    entry<Destination.EditSkillFile>(metadata = DetailPaneMetadata) { pane(it) { skillScreen(it) } }
                    entry<Destination.Providers>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.Provider>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.EditProvider>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.NewProvider>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.Plugins>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.Plugin>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.UpgradePlugin>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.AddPlugin>(metadata = DetailPaneMetadata) { pane(it) { providerScreen(it) } }
                    entry<Destination.Usage>(metadata = DetailPaneMetadata) { pane(it) { usageScreen() } }
                    entry<Destination.Settings>(metadata = DetailPaneMetadata) { pane(it) { settingsScreen() } }
                },
            )
        }
    }
}

/**
 * A screen in the list-detail scaffold's detail pane. Where back goes to
 * another screen in the pane, [previewsBack], the gesture previews this pane
 * leaving over the screen below while the list stays put.
 */
@Composable
private fun DetailPane(state: BackPreviewState, previewsBack: Boolean, onBack: () -> Unit, content: @Composable () -> Unit) {
    BackPreviewHandler(state, enabled = previewsBack, onBack = onBack)
    content()
}

/**
 * Shows the list beside the open screen where the window has room, or the
 * open screen alone while the list is hidden.
 *
 * On a wide window the list-detail scaffold also lays out the open screen
 * alone, so hiding the list slides it away instead of moving the screen to
 * another scene. Moving a screen out of the scaffold's lookahead scope while
 * its top bar gains a badged button crashes Compose.
 *
 * The detail pane moves between screens as [paneTransitions] says. Back
 * returns to the screen below, such as a subagent's parent, or from a
 * screen beside the list to the new-agent page there.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun listDetailStrategy(listHidden: Boolean, paneTransitions: DetailPaneTransitions): SceneStrategy<Destination> {
    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
    val strategy = rememberListDetailSceneStrategy<Destination>(
        shouldHandleSinglePaneLayout = directive.maxHorizontalPartitions > 1,
        backNavigationBehavior = BackNavigationBehavior.PopLatest,
        directive = if (listHidden) directive.copy(maxHorizontalPartitions = 1) else directive,
    )
    return remember(strategy, paneTransitions) { paneTransitions.strategy(strategy) }
}

/** Marks a screen of the detail pane, which moves within the pane as [DetailPaneTransitions] says. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
private val DetailPaneMetadata = ListDetailSceneStrategy.detailPane() + DetailPaneTransitions.metadata

/**
 * Whether the list hides beside the open screen on a wide window. The choice
 * is kept across launches, and the list shows whenever it is the only screen.
 */
@Stable
class ListToggle internal constructor(private val preferences: ListPreferences, private val backStack: NavBackStack<Destination>) {
    private var chosen by mutableStateOf(preferences.hidden)

    val hidden: Boolean
        get() = chosen && backStack.size > 1

    /** Hides or shows the list. With nothing else open, a new agent fills the window. */
    fun toggle() {
        chosen = !chosen
        preferences.hidden = chosen
        if (chosen && backStack.size == 1) backStack.add(Destination.NewAgent)
    }
}

@Composable
fun rememberListToggle(backStack: NavBackStack<Destination>): ListToggle {
    val context = LocalContext.current.applicationContext
    return remember(backStack) { ListToggle(ListPreferences(context), backStack) }
}

/** Whether the list pane is hidden on wide windows, kept across launches. */
internal class ListPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("list", Context.MODE_PRIVATE)

    var hidden: Boolean
        get() = preferences.getBoolean(HIDDEN, false)
        set(value) = preferences.edit { putBoolean(HIDDEN, value) }

    private companion object {
        const val HIDDEN = "hidden"
    }
}

/**
 * Closes the screens of [removed] agents, their subagent lists included, and
 * says whether the one showing was deleted by someone other than this
 * client, which [requestedDeletion] tells.
 */
internal fun NavBackStack<Destination>.closeRemoved(removed: Collection<String>, requestedDeletion: (String) -> Boolean): Boolean {
    val shown = lastOrNull()?.agent
    removeAll { it.agent in removed }
    return shown != null && shown in removed && !requestedDeletion(shown)
}

/**
 * Goes up from a subagent to its [parent], at the call that created it:
 * back to the parent's screen where it is directly below, from whose Trace
 * the subagent opened, which keeps its selected row and place. Under the
 * parent's list of subagents, which its menu opened from chat or Trace, the
 * list closes and the parent shows the call. Otherwise the parent opens at
 * the call in the subagent's place.
 */
internal fun NavBackStack<Destination>.openParent(parent: Destination.Agent) {
    val below = getOrNull(lastIndex - 1)
    val underList = getOrNull(lastIndex - 2)
    when {
        below is Destination.Agent && below.id == parent.id -> removeLastOrNull()
        below is Destination.Subagents && below.parent == parent.id && underList is Destination.Agent && underList.id == parent.id -> {
            removeAt(lastIndex)
            removeAt(lastIndex)
            this[lastIndex] = parent
        }
        else -> this[lastIndex] = parent
    }
}

/** The agent a screen belongs to, if any. */
private val Destination.agent: String?
    get() = when (this) {
        is Destination.Agent -> id
        is Destination.Subagents -> parent
        else -> null
    }

/**
 * Whether the new-agent page shows beside the list on a [twoPane] window,
 * where nothing else is open, without being on the back stack.
 */
internal fun NavBackStack<Destination>.newAgentBesideList(twoPane: Boolean): Boolean = twoPane && size == 1

/** Shows the new-agent page, which needs no screen on the back stack where it shows [newAgentBesideList]. */
internal fun NavBackStack<Destination>.showNewAgent(twoPane: Boolean) {
    if (!newAgentBesideList(twoPane)) show(Destination.NewAgent)
}

/** Opens a just-created agent in place of the new-agent page it was written on. */
internal fun NavBackStack<Destination>.openCreated(agent: String, twoPane: Boolean) {
    when {
        lastOrNull() == Destination.NewAgent -> this[lastIndex] = Destination.Agent(agent)
        newAgentBesideList(twoPane) -> add(Destination.Agent(agent))
    }
}

/**
 * Moves on from agent [id], settled or snoozed while it shows: to the next
 * ready agent that is not pinned, then to a ready pin once none is left, or
 * with neither, to the list, beside which a wide window shows a new agent.
 */
internal fun NavBackStack<Destination>.leftInbox(id: String, agents: Agents, listShowing: Boolean) {
    if ((lastOrNull() as? Destination.Agent)?.id != id) return
    val next = (agents.section(Inbox.PENDING) + agents.pinned()).firstOrNull { it.inbox == Inbox.PENDING && it.id != id }
    when {
        next != null -> show(Destination.Agent(next.id))
        listShowing -> while (size > 1) removeAt(lastIndex)
        else -> removeLastOrNull()
    }
}

/** Shows [destination]. The list stays at the root, with at most one screen over or beside it. */
fun NavBackStack<Destination>.show(destination: Destination) {
    if (lastOrNull() == destination) return
    while (size > 1) removeAt(lastIndex)
    add(destination)
}
