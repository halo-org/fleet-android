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
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.composer.AgentComposer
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
            onMissing = { signedIn.composer.agentMissing(agent.id) },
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
        val chat = model.chat
        // Subagents take no messages, and a deleted agent none at all.
        val subagent = chat.metadata?.parent != null || summary?.parent != null
        WithComposer(
            showComposer = !subagent && chat.load != LoadState.Deleted,
            composer = {
                AgentComposer(
                    composer = signedIn.composer,
                    agent = agent.id,
                    chat = chat,
                    known = chat.metadata != null || summary != null,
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
