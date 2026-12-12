package org.halo.fleet.ui.queue

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.failureMessage
import org.halo.fleet.sync.ContentBlock
import org.halo.fleet.ui.composer.ShortMessage
import org.halo.fleet.ui.composer.ShortMessages

/**
 * The reader's changes to queued messages, by agent, as Fleet Web keeps
 * them. They outlive the screen that made them, so that they reach Fleet
 * in order. A failed change says so in [messages], with **Retry** when its
 * result is uncertain, unless it is the edit that [editing] names, whose
 * composer says it instead. What a read after the changes finds goes to
 * [onRead] for the agent's conversation.
 *
 * Use it from the main thread, where [scope] runs.
 */
class MessageQueues(
    private val scope: CoroutineScope,
    private val write: suspend (WriteOperation) -> ApiResponse,
    private val read: suspend (path: String) -> ApiResponse,
    private val messages: ShortMessages,
    private val onRead: (agent: String, MessagesRead) -> Unit,
    removals: Flow<List<String>>,
    private val decoding: CoroutineDispatcher = Dispatchers.Default,
) {
    /** Agents with changes not yet replaced by what Fleet reports, or kept for Retry. Read by what the queues show. */
    private val queues = mutableStateMapOf<String, QueueChanges>()

    /** The agent and message whose edit shows in the composer, which reports how saving it went. */
    var editing: Pair<String, String>? = null

    init {
        // Deleted agents take their changes with them.
        scope.launch { removals.collect { agents -> agents.forEach(queues::remove) } }
    }

    /** The changes to [agent]'s queued messages, kept until none is left. */
    fun of(agent: String): QueueChanges = queues.getOrPut(agent) {
        QueueChanges(agent, scope, write, read, onRead = { read ->
            if (read != null) onRead(agent, read)
            retire(agent)
        }, decoding)
    }

    /** [agent]'s [queued] messages in Fleet's order, as the reader's changes make them. */
    fun shown(agent: String, queued: List<QueuedMessage>): List<QueuedMessage> = queues[agent]?.apply(queued) ?: queued

    /** Forgets [agent]'s changes once none is left, sending or kept for Retry. */
    private fun retire(agent: String) {
        if (queues[agent]?.let { it.changes.isEmpty() && !it.sending } == true) queues.remove(agent)
    }

    fun edit(agent: String, id: String, content: List<ContentBlock>): Deferred<Boolean> =
        change(agent, QueueChangeKind.Edit, id) { it.edit(id, content) }

    /** Sends again the edit of message [id] whose result was uncertain, or null when there is none. */
    fun retryEdit(agent: String, id: String): Deferred<Boolean>? {
        val queue = of(agent)
        val failed = queue.failed(QueueChangeKind.Edit, id) ?: return null
        return change(agent, QueueChangeKind.Edit, id) { it.send(failed) }
    }

    /** Gives up an edit of message [id] whose result was uncertain. */
    fun cancelEdit(agent: String, id: String) {
        val queue = queues[agent] ?: return
        queue.forget(queue.failed(QueueChangeKind.Edit, id))
        retire(agent)
    }

    fun remove(agent: String, id: String): Deferred<Boolean> = change(agent, QueueChangeKind.Remove, id) { it.remove(id) }

    /** Moves message [id] before message [before], or to the end with null. */
    fun move(agent: String, id: String, before: String?): Deferred<Boolean> =
        change(agent, QueueChangeKind.Move, id) { it.move(id, before) }

    private fun change(agent: String, kind: QueueChangeKind, id: String, start: (QueueChanges) -> Deferred<Boolean>): Deferred<Boolean> {
        val queue = of(agent)
        val result = start(queue)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                result.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                retire(agent)
                if (kind == QueueChangeKind.Edit && editing == agent to id) return@launch
                val failed = queue.failed(kind, id)
                val retry = failed?.let {
                    ShortMessage.Action(RETRY) {
                        if (queue.failed(kind, id) === failed) change(agent, kind, id) { it.send(failed) }
                    }
                }
                messages.show(describe(e, kind), retry, agent)
            }
        }
        return result
    }

    companion object {
        private const val RETRY = "Retry"

        /** What to say about a change of [kind] that failed with [error]. */
        fun describe(error: Throwable, kind: QueueChangeKind): String = when {
            isUnsupported(error) -> when (kind) {
                QueueChangeKind.Edit -> "This version of Fleet can’t edit queued messages."
                QueueChangeKind.Remove -> "This version of Fleet can’t remove queued messages."
                QueueChangeKind.Move -> "This version of Fleet can’t reorder queued messages."
            }
            !isUncertain(error) -> failureMessage(error)
            else -> when (kind) {
                QueueChangeKind.Edit -> "Could not confirm the edit. Retry to confirm it."
                QueueChangeKind.Remove -> "Could not confirm the removal. Retry to confirm it."
                QueueChangeKind.Move -> "Could not confirm the move. Retry to confirm it."
            }
        }
    }
}
