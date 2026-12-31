package org.halo.fleet.ui.composer

import android.net.Uri
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import org.halo.fleet.R
import org.halo.fleet.ui.conversation.BlobImages
import org.halo.fleet.ui.conversation.ChatState
import org.halo.fleet.ui.conversation.LoadState
import org.halo.fleet.ui.newagent.NewAgentPage
import org.halo.fleet.ui.queue.MessageQueues
import org.halo.fleet.ui.queue.QueueView
import org.halo.fleet.ui.queue.WithQueue
import org.halo.fleet.ui.queue.step
import org.halo.fleet.ui.newagent.NewAgentViewModel

/**
 * The composer of an open agent. [known] says Fleet has told whether the
 * agent takes messages; until then it cannot be used. Sending also waits
 * until the conversation has loaded. The [role] chip opens the role's page
 * with [onOpenRole]. Queued messages show with the reader's changes from
 * [queues], and open the queue, which can change them once [known].
 */
@Composable
fun AgentComposer(
    composer: Composer,
    agent: String,
    chat: ChatState,
    known: Boolean,
    role: String?,
    images: BlobImages,
    queues: MessageQueues,
    modifier: Modifier = Modifier,
    trace: Boolean = false,
    onOpenRole: (() -> Unit)? = null,
    onTop: Boolean = true,
) {
    val draft = remember(composer, agent) { composer.draft(agent) }
    val queued by remember(queues, agent, chat) { derivedStateOf { queues.shown(agent, chat.queued) } }
    val queue = remember(queued, trace) { QueueView(queued, trace) }
    val stash by remember(queues, agent, chat, known) {
        derivedStateOf {
            if (known) chat.stash?.let { queues.shownStash(agent, it) } else null
        }
    }
    SideEffect { queues.reconcile(agent, chat.queued, chat.stash) }
    WithQueue(agent, queue, editable = known, queues, composer, images, modifier, onTop, stash, chat.turn.interruptible) { sheet ->
        val focus = remember { FocusRequester() }
        val action by remember(draft, chat) {
            derivedStateOf {
                composerAction(
                    text = draft.text.text,
                    hasAttachments = draft.images.isNotEmpty() || draft.reading != 0,
                    canSend = composer.ready && chat.load == LoadState.Ready && draft.reading == 0 && !composer.attachments.pending(agent),
                    canInterrupt = chat.turn.interruptible,
                    interruptPending = chat.turn.interruptPending || agent in composer.interrupting,
                    sending = composer.sending || !composer.ready,
                )
            }
        }
        LaunchedEffect(agent) {
            // An agent just created from a focused composer keeps the keyboard where it was.
            if (composer.focusOnOpen == agent) {
                composer.focusOnOpen = null
                focus.requestFocus()
            }
        }
        val attach = rememberAttach(composer, agent)
        ComposerBar(
            draft = draft,
            placeholder = stringResource(R.string.composer_agent),
            action = action,
            enabled = known,
            sending = composer.sending,
            role = role,
            onOpenRole = onOpenRole,
            queued = queue.visible,
            messages = composer.messages,
            images = images,
            onSend = { delivery, _ ->
                if (known && chat.load == LoadState.Ready && (delivery != Delivery.Stash || stash != null)) {
                    val started = composer.send(agent, delivery) == SendStart.Started
                    if (started && delivery != Delivery.Stash) chat.showLatest()
                }
            },
            onInterrupt = { composer.interrupt(agent) },
            onAttach = attach,
            onRetry = composer.attachments::retry,
            onRemove = { composer.attachments.remove(agent, it) },
            modifier = modifier,
            focusRequester = focus,
            onOpenQueued = sheet::show,
            // Until Fleet says the agent is a root, its queue may be a subagent's, which can't be changed.
            onStepQueued = if (known) ({ id, by -> queues.step(agent, queue, id, by) }) else null,
            showMessages = !sheet.open,
            stashCount = stash?.size?.takeIf { chat.load == LoadState.Ready },
            onOpenStash = sheet::showStash,
        )
    }
}

/**
 * The composer of the new-agent page. Sending creates an agent with the
 * chosen role and parameters. A parameter that cannot be read stops it and
 * opens the options, and without a role the role chip takes focus. [chips]
 * are the page's role and options.
 */
@Composable
fun NewAgentComposer(
    composer: Composer,
    viewModel: NewAgentViewModel,
    page: NewAgentPage,
    roleFocus: FocusRequester,
    images: BlobImages,
    modifier: Modifier = Modifier,
    chips: @Composable RowScope.() -> Unit = {},
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val draft = remember(composer) { composer.draft(NEW_AGENT) }
    val hasRole = page is NewAgentPage.Ready
    val action by remember(draft, hasRole) {
        derivedStateOf {
            composerAction(
                text = draft.text.text,
                hasAttachments = draft.images.isNotEmpty() || draft.reading != 0,
                canSend = composer.ready && hasRole && draft.reading == 0 && !composer.attachments.pending(NEW_AGENT),
                canInterrupt = false,
                interruptPending = false,
                sending = composer.sending,
            )
        }
    }
    val attach = rememberAttach(composer, NEW_AGENT)
    ComposerBar(
        draft = draft,
        placeholder = stringResource(R.string.composer_new_agent),
        action = action,
        enabled = true,
        sending = composer.sending,
        role = null,
        queued = emptyList(),
        messages = composer.messages,
        images = images,
        onSend = { delivery, focused ->
            val start = composer.send(NEW_AGENT, delivery, viewModel::newAgent, focused)
            if (start == SendStart.NeedsRole && hasRole) roleFocus.requestFocus()
        },
        onInterrupt = {},
        onAttach = attach,
        onRetry = composer.attachments::retry,
        onRemove = { composer.attachments.remove(NEW_AGENT, it) },
        modifier = modifier,
        chips = chips,
        focusRequester = focusRequester,
    )
}

/** Attaches content URIs to draft [key], reading what they are off the main thread. */
@Composable
private fun rememberAttach(composer: Composer, key: String): (List<Uri>) -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    return remember(composer, key, resolver) {
        { uris -> scope.launch { composer.attach(key) { attachmentFiles(resolver, uris) } } }
    }
}
