package org.halo.fleet.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import org.halo.fleet.R
import org.halo.fleet.SignedInSession
import org.halo.fleet.sync.AgentMetadata
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.newestMetadata
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.actions.ActionDialogs
import org.halo.fleet.ui.actions.MenuAction
import org.halo.fleet.ui.actions.inboxLabel
import org.halo.fleet.ui.actions.StatusMenu
import org.halo.fleet.ui.actions.StatusMenuButton
import org.halo.fleet.ui.actions.perform
import org.halo.fleet.ui.actions.statusMenu
import org.halo.fleet.ui.agents.LocalClock
import org.halo.fleet.ui.back.ViewBackHandler
import org.halo.fleet.ui.back.ViewBackState
import org.halo.fleet.ui.back.rememberViewBackState
import org.halo.fleet.ui.conversation.StallNoticeBar
import org.halo.fleet.ui.composer.QueuedStack
import org.halo.fleet.ui.queue.WithQueue
import org.halo.fleet.ui.queue.QueueView
import org.halo.fleet.ui.composer.AgentComposer
import org.halo.fleet.ui.composer.ShortMessageHost
import org.halo.fleet.ui.composer.ShortMessages
import org.halo.fleet.ui.connection.ConnectionPillState
import org.halo.fleet.ui.conversation.BottomOverlay
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.LocalBottomOverlay
import org.halo.fleet.ui.conversation.LocalMessageNavigation
import org.halo.fleet.ui.conversation.LocalEnclosingOverlay
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.ConversationModel
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.conversation.ReadingWidth
import org.halo.fleet.ui.conversation.reporting
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.WithTraceDetails

/** What a screen beside or over the agent list shows around its content, and where it can go. */
@Stable
class DetailChrome(
    val listShowing: Boolean,
    val stalled: Int,
    val connection: ConnectionPillState?,
    val live: Boolean,
    /** The connection status already reports Fleet lost or offline. */
    val connectionDown: Boolean,
    val onBack: () -> Unit,
    val onRetryConnection: () -> Unit,
    /** Opens a subagent over the list of them. */
    val onOpenSubagent: (id: String) -> Unit = {},
    /** Opens the list of an agent's subagents over it, or only those its tool [call] created. */
    val onOpenSubagents: (parent: String, call: String?) -> Unit = { _, _ -> },
    /** Returns from a subagent to its parent, at the call that created it. */
    val onOpenParent: (Destination.Agent) -> Unit = {},
    /** Moves on from an agent that this client settled or snoozed, if it is still showing. */
    val onLeftInbox: (id: String) -> Unit = {},
    /** Opens a role's page over the agent. */
    val onOpenRole: (name: String) -> Unit = {},
    /** The list shows beside the screen, and steps aside while Trace details show beside it. */
    val listMakesRoom: Boolean = false,
    /** Hears when Trace details start or stop showing beside the screen. */
    val onDetailsBeside: (BesideDetails, open: Boolean) -> Unit = { _, _ -> },
    /** The screen is on top of the back stack as navigation has it, with no other over it or on its way, so back reaches it first. */
    val onTop: Boolean = true,
)

/** Trace details showing beside an agent's screen, which [close] closes. */
class BesideDetails(val close: () -> Unit)

/**
 * The call an agent's screen opens at: the call whose subagents showed over
 * it when the process died, which the reader went to last, or else the
 * call its destination names.
 */
internal fun openingCall(agent: Destination.Agent, subagentsOf: String?): String? = subagentsOf ?: agent.call

/**
 * An open agent. Its conversation follows Fleet while the activity is
 * started, and lives as long as the agent's place in the back stack.
 */
@Composable
fun AgentScreen(
    signedIn: SignedInSession,
    agent: Destination.Agent,
    agents: Agents,
    roleTitles: Map<String, String>,
    chrome: DetailChrome,
) {
    val owner = remember { Any() }
    // The call whose subagents show over the agent, so that the agent comes back at that call's details after process death.
    var subagentsOf by rememberSaveable { mutableStateOf<String?>(null) }
    val model = viewModel {
        ConversationModel(
            agent = agent.id,
            call = openingCall(agent, subagentsOf),
            read = signedIn::read,
            follow = signedIn::follow,
            agents = signedIn.agents,
            positions = signedIn.positions,
            onStreamStatus = { signedIn.conversationStatus(owner, it) },
            retries = signedIn.retries,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            onMissing = { signedIn.composer.agentMissing(agent.id) },
            write = signedIn::write,
            reads = signedIn.actions.reads,
            onMessage = { signedIn.composer.messages.show(it, agent = agent.id) },
            onStallHeld = { signedIn.holdStall(owner, it) },
            known = signedIn.knownAgents,
            cache = signedIn.conversations,
        )
    }
    val knownAgents by signedIn.knownAgents.state.collectAsStateWithLifecycle()
    val actions = signedIn.actions
    val currentChrome by rememberUpdatedState(chrome)
    LaunchedEffect(actions, agent.id) {
        actions.left.collect { if (it.agent == agent.id) currentChrome.onLeftInbox(it.agent) }
    }
    LaunchedEffect(chrome.onTop) { if (chrome.onTop) subagentsOf = null }
    LifecycleStartEffect(model) {
        model.start()
        onStopOrDispose { model.stop() }
    }
    // Only the reader's own scrolling keeps chat and Trace from returning to their exact places.
    val readerScrolling = remember(model) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) model.readerMoved()
                return Offset.Zero
            }
        }
    }
    val trace = model.trace
    val chat = model.chat
    val composer = signedIn.composer
    val menu by remember(chat, trace, agents) {
        derivedStateOf {
            statusMenu(
                summary = agents[agent.id],
                details = chat.metadata,
                activity = chat.activity,
                background = trace.running.isNotEmpty(),
                stopping = agent.id in composer.stopping,
            )
        }
    }
    val clock = LocalClock.current
    val beside = remember(model) { BesideDetails(model::closeDetails) }
    val backToChat = rememberViewBackState()
    WithTraceDetails(
        trace = trace,
        images = signedIn.images,
        onOpenSubagents = { call ->
            subagentsOf = call
            chrome.onOpenSubagents(agent.id, call)
        },
        onClose = model::closeDetails,
        onTop = chrome.onTop,
        listMakesRoom = chrome.listMakesRoom,
        onBeside = { chrome.onDetailsBeside(beside, it) },
        onShowCall = model::showCall,
    ) {
        AgentScreenContent(
            chat = chat,
            trace = trace,
            agentId = agent.id,
            agents = agents,
            roleTitles = roleTitles,
            chrome = chrome,
            onShowTrace = model::showTrace,
            backToChat = backToChat,
            knownAgents = knownAgents,
            menu = menu,
            menuEnabled = !actions.writing,
            onMenuAction = { action ->
                actions.perform(action, agent.id, agents[agent.id], chat.metadata, { composer.stopBackground(agent.id) }, clock)
            },
        ) {
            ActionDialogs(
                actions = actions,
                agents = agents,
                roleTitles = roleTitles,
                agent = agent.id,
                working = chat.working,
                onSnooze = { until -> (agents[agent.id] as? RootSummary)?.let { actions.snoozeUntil(it, until, clock.millis()) } },
            )
            val stallFocus = rememberStallFocus(chat)
            val role = newestMetadata(agents[agent.id], chat.metadata)?.role?.ifEmpty { null }
            val subagentQueue = if (isSubagent(agents, chat, agent.id)) {
                remember(chat.queued, trace.showing) { QueueView(chat.queued, trace.showing) }
            } else null
            // Subagents take no messages, so their role stands in the composer's place, under any queued for them. A deleted
            // agent has neither. Both stay in Trace.
            WithComposer(
                showComposer = chat.load != LoadState.Deleted && (subagentQueue == null || role != null || subagentQueue.visible.isNotEmpty()),
                notice = chat.stall?.takeIf { it.notice != null }?.let { stall ->
                    { StallNoticeBar(stall, model::retryStall, stallFocus.modifier, stallFocus.retry) }
                },
                composer = {
                    if (subagentQueue != null) {
                        Column {
                            Box(Modifier.weight(1f, fill = false)) { SubagentQueue(agent.id, subagentQueue, signedIn) }
                            role?.let { SubagentRole(roleTitles.roleTitle(it)) { chrome.onOpenRole(it) } }
                        }
                    } else {
                        AgentComposer(
                            composer = signedIn.composer,
                            agent = agent.id,
                            chat = chat,
                            known = chat.metadata != null || agents[agent.id] != null,
                            role = role?.let(roleTitles::roleTitle),
                            images = signedIn.images,
                            queues = signedIn.queues,
                            trace = trace.showing,
                            onTop = chrome.onTop,
                            onOpenRole = role?.let { { chrome.onOpenRole(it) } },
                        )
                    }
                },
            ) {
                // Focus that moves the view, as keys do, is the reader moving too.
                val bringIntoView = LocalBringIntoViewSpec.current
                val focusScrolling = remember(bringIntoView, model) { bringIntoView.reporting(model::readerMoved) }
                CompositionLocalProvider(LocalBringIntoViewSpec provides focusScrolling) {
                    ConversationBody(
                        chat = chat,
                        images = signedIn.images,
                        connectionDown = chrome.connectionDown,
                        onRetry = model::reload,
                        onLoadOlder = model::loadOlder,
                        onLeave = model::leave,
                        modifier = Modifier.nestedScroll(readerScrolling),
                        traceBack = backToChat,
                        trace = if (!trace.showing) {
                            null
                        } else {
                            {
                                TraceList(
                                    trace = trace,
                                    older = chat.older,
                                    latestRequests = { chat.latestRequests },
                                    onSelectRow = model::selectRow,
                                    onShowCall = model::showCall,
                                    onRevealed = model::revealed,
                                    onLoadOlder = model::loadOlder,
                                    onLeave = model::leaveTrace,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * Keyboard focus around the stall notice. When the notice goes while it has
 * focus, focus goes to the header, and if the stall returns before the
 * conversation moves on, it goes back to Retry.
 */
@Stable
internal class StallFocus(val retry: FocusRequester, val modifier: Modifier)

@Composable
internal fun rememberStallFocus(chat: ChatState): StallFocus {
    val header = LocalHeaderFocus.current
    val shown = chat.stall?.notice != null
    val latest = chat.history.lastOrNull()?.key
    val retry = remember { FocusRequester() }
    // Known while the notice shows, and kept as it goes.
    var focused by remember { mutableStateOf(false) }
    val showing by rememberUpdatedState(shown)
    // The newest item when focus left with the notice, or null when it did not.
    var leftAt by remember { mutableStateOf<String?>(null) }
    var left by remember { mutableStateOf(false) }
    LaunchedEffect(shown) {
        if (!shown && focused) {
            focused = false
            header?.request()
            left = true
            leftAt = latest
        } else if (shown && left) {
            if (leftAt == latest && header?.focused == true) runCatching { retry.requestFocus() }
            left = false
        }
    }
    val modifier = Modifier.onFocusChanged { if (it.hasFocus) focused = true else if (showing) focused = false }
    return remember(retry) { StallFocus(retry, modifier) }
}

/**
 * [content] with the composer floating over its bottom, rising with the
 * keyboard, and a [notice] such as a stall above the composer. Lists in
 * [content] scroll behind them, keeping clear of them through
 * [LocalBottomOverlay].
 */
@Composable
fun WithComposer(
    showComposer: Boolean,
    composer: @Composable () -> Unit,
    notice: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    // The notice keeps its last content while it leaves, and makes or gives back its room as it goes.
    var shown by remember { mutableStateOf(notice) }
    if (notice != null) shown = notice
    val noticeState = remember { MutableTransitionState(notice != null) }
    noticeState.targetState = notice != null
    val below = showComposer || noticeState.currentState || noticeState.targetState
    val overlay = remember { BottomOverlay() }
    val navigation = LocalMessageNavigation.current
    val bottom = WindowInsets.safeDrawing
    val motion = MaterialTheme.motionScheme
    val line = MaterialTheme.typography.bodyLarge.lineHeight
    val attachments = overlay.attachments
    val actions = overlay.actions
    // The composer measures before the content, so the chat places itself after it, and draws over it.
    Layout(
        content = {
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalBottomOverlay provides overlay.takeIf { below }, content = content)
            }
            if (below) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        .onSizeChanged { overlay.height = it.height },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    BoxWithConstraints(Modifier.widthIn(max = MAX_COMPOSER_WIDTH)) {
                        // Only scroll the stack if the buttons, tiles and field can't fit together.
                        // Keep the bottom (Send and the field) in view when the keyboard comes up.
                        val lines = if (navigation?.panel != null && attachments > 0) 1 else 2
                        val minimum = with(LocalDensity.current) {
                            val fixed = attachments + actions + overlay.editHeader + overlay.editError
                            val queue = if (overlay.queued) 42.dp else 0.dp
                            fixed.toDp() + 40.dp + line.toDp() * lines + queue
                        }
                        val composerHeight = maxOf(maxHeight, minimum)
                        val overflow = if (maxHeight < minimum || noticeState.currentState || noticeState.targetState) {
                            Modifier.verticalScroll(rememberScrollState(), reverseScrolling = true)
                        } else Modifier
                        Column(overflow) {
                            AnimatedVisibility(
                                visibleState = noticeState,
                                enter = expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Bottom) + fadeIn(motion.defaultEffectsSpec()),
                                exit = shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Bottom) + fadeOut(motion.fastEffectsSpec()),
                            ) {
                                shown?.invoke()
                            }
                            if (showComposer) Column(Modifier.heightIn(max = composerHeight)) {
                                CompositionLocalProvider(LocalEnclosingOverlay provides overlay, content = composer)
                            }
                        }
                    }
                }
                overlay.messages?.let { ComposerFeedback(it) }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        // Give long drafts less room while searching, but keep the field above the keyboard.
        val available = (constraints.maxHeight - bottom.getBottom(this)).coerceAtLeast(0)
        // Even with a multiline warning leave the action row and navigation reachable.
        val controls = 80.dp.roundToPx()
        val actionRow = minOf(64.dp.roundToPx(), available / 3)
        val warningLimit = maxOf(available / 3, available - controls - actionRow)
        val feedback = measurables.getOrNull(2)?.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = warningLimit))
        overlay.feedback = feedback?.height ?: 0
        val room = (available - overlay.feedback).coerceAtLeast(0)
        val searching = navigation?.panel != null
        val reserve = if (searching) {
            // Account for the actual tiles and actions before dividing the remaining space.
            val chrome = attachments + actions + 44.dp.roundToPx()
            val lines = if (attachments > 0) 1 else 2
            val draft = chrome + lines * line.roundToPx()
            minOf(275.dp.roundToPx(), maxOf(controls, room - draft))
        } else controls
        // A compact dock (or Trace's arrow) should still fit above a long queue.
        val held = minOf(reserve, room - actionRow)
        overlay.navigationSpace = if (searching) 0 else held + overlay.feedback
        val budget = room - held
        val floating = measurables.getOrNull(1)?.measure(constraints.copy(minHeight = 0, maxHeight = constraints.maxHeight - available + budget))
        val main = measurables[0].measure(constraints)
        layout(main.width, main.height) {
            main.place(0, 0)
            feedback?.place((main.width - feedback.width) / 2, (main.height - (floating?.height ?: 0) - feedback.height).coerceAtLeast(0))
            floating?.place(0, main.height - floating.height)
        }
    }
}

/** Line up with the start of the field, including when the snackbar is narrower on a tablet.
 * A warning taller than its viewport scrolls, starting with the recovery button in view. */
@Composable
private fun ComposerFeedback(messages: ShortMessages) {
    BoxWithConstraints(Modifier.widthIn(max = MAX_COMPOSER_WIDTH).fillMaxWidth().padding(horizontal = 12.dp)) {
        var height by remember { mutableIntStateOf(0) }
        val overflow = if (height > constraints.maxHeight) {
            Modifier.verticalScroll(rememberScrollState(), reverseScrolling = true)
        } else Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true)
        ShortMessageHost(messages, overflow.onSizeChanged { height = it.height })
    }
}

/** A subagent's queued messages, which open but can't be changed, above its role. */
@Composable
private fun SubagentQueue(agent: String, queue: QueueView, signedIn: SignedInSession) {
    WithQueue(agent, queue, editable = false, signedIn.queues, signedIn.composer, signedIn.images) { sheet ->
        QueuedStack(queue.visible, Modifier.padding(horizontal = 32.dp).padding(top = 8.dp), onOpen = sheet::show)
    }
}

/** A subagent's role title, alone where a root agent's composer would be, which opens the role's page. */
@Composable
fun SubagentRole(role: String, onOpenRole: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        RoleChip(role, onOpenRole)
    }
}

/** The composer's own 12 dp margins line its field up with the chat's text. */
private val MAX_COMPOSER_WIDTH = ReadingWidth + 24.dp

/**
 * The agent's title bar over [content], titled from whichever metadata is
 * newer. Once the agent is known, its overflow menu switches between chat
 * and Trace, the line under the title says when Trace is showing or the
 * agent is snoozed or settled, and back returns from Trace to chat before it
 * leaves the agent. It opens the agent's subagents once it has any. A
 * subagent shows its parent and goes up to the call that created it; its
 * menu only switches the view and opens its own subagents. It has no composer, title
 * editor or inbox controls: show those only when [isSubagent] says no.
 */
@Composable
fun AgentScreenContent(
    chat: ChatState,
    trace: TraceState,
    agentId: String,
    agents: Agents,
    roleTitles: Map<String, String>,
    chrome: DetailChrome,
    onShowTrace: (Boolean) -> Unit,
    /** The back gesture from Trace to chat. */
    backToChat: ViewBackState = rememberViewBackState(),
    /** Agents seen outside the list, which name a parent the list does not hold. */
    knownAgents: Map<String, AgentMetadata> = emptyMap(),
    menu: StatusMenu? = null,
    menuEnabled: Boolean = true,
    onMenuAction: (MenuAction) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val metadata = newestMetadata(agents[agentId], chat.metadata)
    val parent = metadata?.parent
    val parentTitle = parent?.let { above ->
        newestMetadata(agents[above.agent], knownAgents[above.agent])?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
            ?: stringResource(R.string.parent_fallback_title, above.agent.takeLast(6))
    }
    val title = metadata?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
        ?: stringResource(R.string.agent_fallback_title, agentId.takeLast(6))
    val inTrace = metadata != null && trace.showing
    // The bar shows the title alone: the menu has the agent's state and when a snooze ends, the content shows Trace and
    // the back arrow names a subagent's parent. Screen readers hear the state with the title.
    val titleState = menu?.inbox?.let { stringResource(inboxLabel(it)) }
    val shownMenu = when {
        metadata == null -> menu
        menu != null -> menu.copy(trace = trace.showing, subagents = chat.hasSubagents)
        parent != null -> StatusMenu.viewOnly(trace.showing, subagents = chat.hasSubagents)
        else -> null
    }
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    // Not while back previews this screen under another, which has the next back.
    ViewBackHandler(backToChat, enabled = inTrace && chrome.onTop) { onShowTrace(false) }
    val navigation = chat.navigation?.takeIf { chrome.onTop && !trace.showing }
    DetailScreen(
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (navigation != null && chat.load == LoadState.Ready &&
                event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.K
            ) {
                navigation.shortcut++
                true
            } else false
        },
        title = title,
        listShowing = chrome.listShowing,
        stalled = chrome.stalled,
        connection = chrome.connection,
        live = chrome.live,
        onBack = chrome.onBack,
        onRetryConnection = chrome.onRetryConnection,
        titleState = titleState,
        navigationIcon = if (inTrace && (parent != null || !chrome.listShowing)) {
            {
                // The same as system back, which closes open details before Trace.
                IconButton(onClick = { backDispatcher?.onBackPressed() }) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back_to_chat))
                }
            }
        } else if (parent == null || parentTitle == null) {
            null
        } else {
            {
                IconButton(onClick = { chrome.onOpenParent(Destination.Agent(parent.agent, parent.call.ifEmpty { null })) }) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back_to_parent, parentTitle))
                }
            }
        },
        actions = {
            if (shownMenu != null) {
                StatusMenuButton(shownMenu, menuEnabled) { action ->
                    when (action) {
                        MenuAction.ShowTrace -> onShowTrace(true)
                        MenuAction.ShowChat -> onShowTrace(false)
                        MenuAction.ShowSubagents -> chrome.onOpenSubagents(agentId, null)
                        else -> onMenuAction(action)
                    }
                }
            }
        },
    ) {
        Box {
            CompositionLocalProvider(LocalMessageNavigation provides navigation, content = content)
            if (metadata != null) ViewAnnouncement(trace.showing)
        }
    }
}

/** Tells screen readers when the agent switches between chat and Trace, but not as it opens. */
@Composable
private fun ViewAnnouncement(trace: Boolean) {
    var shown by remember { mutableStateOf(trace) }
    var announcement by remember { mutableStateOf<String?>(null) }
    val showingTrace = stringResource(R.string.showing_trace)
    val showingChat = stringResource(R.string.showing_chat)
    LaunchedEffect(trace) {
        if (trace == shown) return@LaunchedEffect
        shown = trace
        announcement = if (trace) showingTrace else showingChat
        delay(ANNOUNCEMENT_MILLIS)
        announcement = null
    }
    // Screen readers leave out nodes without size, so the announcement takes a hairline.
    Box(
        Modifier
            .fillMaxWidth()
            .height(with(LocalDensity.current) { 1.toDp() })
            .semantics {
                liveRegion = LiveRegionMode.Polite
                announcement?.let { contentDescription = it }
            },
    )
}

private const val ANNOUNCEMENT_MILLIS = 3_000L

/** Whether the agent was created by another agent's tool call, and so takes no messages from people. */
fun isSubagent(agents: Agents, chat: ChatState, agentId: String): Boolean =
    newestMetadata(agents[agentId], chat.metadata)?.parent != null
