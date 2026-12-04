package org.halo.fleet.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.halo.fleet.R
import org.halo.fleet.SignedInSession
import org.halo.fleet.sync.Agents
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.newestMetadata
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.composer.AgentComposer
import org.halo.fleet.ui.connection.ConnectionPillState
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.ConversationModel
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.trace.TraceList
import org.halo.fleet.ui.trace.TraceState
import org.halo.fleet.ui.trace.ViewSwitch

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
    /** Opens a subagent over the agent that created it. */
    val onOpenSubagent: (id: String) -> Unit = {},
    /** Returns from a subagent to its parent, at the call that created it. */
    val onOpenParent: (Destination.Agent) -> Unit = {},
)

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
    val model = viewModel {
        ConversationModel(
            agent = agent.id,
            call = agent.call,
            read = signedIn::read,
            follow = signedIn::follow,
            agents = signedIn.agents,
            positions = signedIn.positions,
            onStreamStatus = { signedIn.conversationStatus(owner, it) },
            retries = signedIn.retries,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            onMissing = { signedIn.composer.agentMissing(agent.id) },
        )
    }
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
    AgentScreenContent(
        chat = model.chat,
        trace = trace,
        agentId = agent.id,
        agents = agents,
        roleTitles = roleTitles,
        chrome = chrome,
        onShowTrace = model::showTrace,
    ) {
        val chat = model.chat
        // Subagents take no messages, and a deleted agent none at all. The composer stays in Trace.
        WithComposer(
            showComposer = !isSubagent(agents, chat, agent.id) && chat.load != LoadState.Deleted,
            composer = {
                AgentComposer(
                    composer = signedIn.composer,
                    agent = agent.id,
                    chat = chat,
                    known = chat.metadata != null || agents[agent.id] != null,
                    role = chat.metadata?.role?.let(roleTitles::roleTitle),
                    images = signedIn.images,
                )
            },
        ) {
            ConversationBody(
                chat = chat,
                images = signedIn.images,
                connectionDown = chrome.connectionDown,
                onRetry = model::reload,
                onLoadOlder = model::loadOlder,
                onLeave = model::leave,
                modifier = Modifier.nestedScroll(readerScrolling),
                trace = if (!trace.showing) {
                    null
                } else {
                    {
                        TraceList(
                            trace = trace,
                            older = chat.older,
                            latestRequests = { chat.latestRequests },
                            images = signedIn.images,
                            roleTitles = roleTitles,
                            onToggleRow = model::toggleRow,
                            onOpenAgent = chrome.onOpenSubagent,
                            onShowCall = model::showCall,
                            onRevealed = model::revealed,
                            onRetryChildren = model::loadChildren,
                            onLoadOlder = model::loadOlder,
                            onLeave = model::leaveTrace,
                        )
                    }
                },
            )
        }
    }
}

/**
 * [content] above the composer, which rises with the keyboard. Content keeps
 * clear of the keyboard and navigation bar only when there is no composer.
 */
@Composable
fun WithComposer(showComposer: Boolean, composer: @Composable () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .weight(1f)
                .then(if (showComposer) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) else Modifier),
        ) { content() }
        if (showComposer) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(Modifier.widthIn(max = MAX_COMPOSER_WIDTH)) { composer() }
            }
        }
    }
}

private val MAX_COMPOSER_WIDTH = 840.dp

/**
 * The agent's title bar over [content], titled from whichever metadata is
 * newer, with the switch between chat and Trace once the agent is known. A
 * subagent shows its parent and goes up to the call that created it. It has
 * no composer, title editor or inbox controls: show those only when
 * [isSubagent] says no.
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
    content: @Composable () -> Unit,
) {
    val metadata = newestMetadata(agents[agentId], chat.metadata)
    val parent = metadata?.parent
    val parentTitle = parent?.let { above ->
        agents[above.agent]?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
            ?: stringResource(R.string.parent_fallback_title, above.agent.takeLast(6))
    }
    DetailScreen(
        title = metadata?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
            ?: stringResource(R.string.agent_fallback_title, agentId.takeLast(6)),
        listShowing = chrome.listShowing,
        stalled = chrome.stalled,
        connection = chrome.connection,
        live = chrome.live,
        onBack = chrome.onBack,
        onRetryConnection = chrome.onRetryConnection,
        subtitle = parentTitle?.let { stringResource(R.string.subagent_of, it) },
        navigationIcon = if (parent == null || parentTitle == null) {
            null
        } else {
            {
                IconButton(onClick = { chrome.onOpenParent(Destination.Agent(parent.agent, parent.call.ifEmpty { null })) }) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back_to_parent, parentTitle))
                }
            }
        },
        actions = { if (metadata != null) ViewSwitch(trace.showing, onShowTrace) },
        content = content,
    )
}

/** Whether the agent was created by another agent's tool call, and so takes no messages from people. */
fun isSubagent(agents: Agents, chat: ChatState, agentId: String): Boolean =
    newestMetadata(agents[agentId], chat.metadata)?.parent != null
