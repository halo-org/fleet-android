package org.halo.fleet.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.halo.fleet.R
import org.halo.fleet.SignedInSession
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.agentTitle
import org.halo.fleet.sync.newestMetadata
import org.halo.fleet.sync.roleTitle
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.ConversationBody
import org.halo.fleet.ui.conversation.ConversationModel
import org.halo.fleet.ui.connection.ConnectionPillState

/** What a screen beside or over the agent list shows around its content. */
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
)

/**
 * An open agent. Its conversation follows Fleet while the activity is
 * started, and lives as long as the agent's place in the back stack.
 */
@Composable
fun AgentScreen(
    signedIn: SignedInSession,
    agent: Destination.Agent,
    summary: AgentSummary?,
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
        )
    }
    LifecycleStartEffect(model) {
        model.start()
        onStopOrDispose { model.stop() }
    }
    AgentScreenContent(
        chat = model.chat,
        agentId = agent.id,
        summary = summary,
        roleTitles = roleTitles,
        chrome = chrome,
    ) {
        ConversationBody(
            chat = model.chat,
            images = signedIn.images,
            connectionDown = chrome.connectionDown,
            onRetry = model::reload,
            onLoadOlder = model::loadOlder,
            onLeave = model::leave,
        )
    }
}

/** The agent's title bar over [content], titled from whichever metadata is newer. */
@Composable
fun AgentScreenContent(
    chat: ChatState,
    agentId: String,
    summary: AgentSummary?,
    roleTitles: Map<String, String>,
    chrome: DetailChrome,
    content: @Composable () -> Unit,
) {
    val metadata = newestMetadata(summary, chat.metadata)
    DetailScreen(
        title = metadata?.let { agentTitle(it, roleTitles.roleTitle(it.role)) }
            ?: stringResource(R.string.agent_fallback_title, agentId.takeLast(6)),
        listShowing = chrome.listShowing,
        stalled = chrome.stalled,
        connection = chrome.connection,
        live = chrome.live,
        onBack = chrome.onBack,
        onRetryConnection = chrome.onRetryConnection,
        content = content,
    )
}
