package org.halo.fleet.ui.actions

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.failureMessage
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.sync.AgentDetails
import org.halo.fleet.sync.AgentMetadata
import org.halo.fleet.sync.AgentSummary
import org.halo.fleet.sync.FleetJson
import org.halo.fleet.sync.Inbox
import org.halo.fleet.sync.RootSummary
import org.halo.fleet.sync.newestMetadata
import org.halo.fleet.ui.composer.ShortMessage
import org.halo.fleet.ui.composer.ShortMessages
import java.time.ZoneId

/**
 * The dialog of an agent's actions that is open. [fromList] says that a
 * long-press in the agent list opened it, rather than the agent's screen.
 */
@Immutable
sealed interface ActionDialog {
    val agent: String
    val fromList: Boolean

    data class Rename(override val agent: String, override val fromList: Boolean = false) : ActionDialog

    data class Snooze(override val agent: String, override val fromList: Boolean = false) : ActionDialog

    data class Delete(override val agent: String, override val fromList: Boolean = false) : ActionDialog
}

/** An agent left the Ready agents because this client settled or snoozed it. */
data class LeftInbox(val agent: String)

/**
 * What the status menu does for the signed-in session, as Fleet Web's
 * status menu code does: inbox changes and pins with optimistic
 * concurrency, renaming, and deleting. Deletions outlive their dialog, so
 * reopening one shows its state rather than sending again. Failures go to
 * [messages] unless a dialog is open to show them.
 *
 * Use it from the main thread, where [scope] runs.
 */
@Stable
class AgentActions(
    private val scope: CoroutineScope,
    private val write: suspend (WriteOperation) -> ApiResponse,
    private val read: suspend (String) -> ApiResponse,
    /** Removes a deleted agent and its subagents from the collection. */
    private val removeTree: (agent: String) -> Unit,
    /** The agent's summary as the list has it now. */
    private val summaries: (agent: String) -> AgentSummary?,
    private val messages: ShortMessages,
) {
    /** An inbox or pin write is running. Only one runs at a time, and the menu waits for it. */
    var writing: Boolean by mutableStateOf(false)
        private set

    var dialog: ActionDialog? by mutableStateOf(null)
        private set

    /** The rename in progress, while its dialog is open. */
    var rename: TitleEdit? by mutableStateOf(null)
        private set

    /** What the snooze dialog says about the last attempt. */
    var snoozeMessage: String? by mutableStateOf(null)
        private set

    private val deletions = mutableStateMapOf<String, AgentDeletion>()
    private val requested = HashSet<String>()

    private val mutableLeft = MutableSharedFlow<LeftInbox>(extraBufferCapacity = 8)
    private val mutableReads = MutableSharedFlow<AgentRead>(extraBufferCapacity = 8)

    /** Ready agents settled or snoozed here, so that the screen showing one can move on. */
    val left: SharedFlow<LeftInbox> = mutableLeft.asSharedFlow()

    /** Agents read after a rename, for their open conversation to merge by revision. */
    val reads: SharedFlow<AgentRead> = mutableReads.asSharedFlow()

    /** The deletion of [agent], once one has been asked for. */
    fun deletion(agent: String): AgentDeletion? = deletions[agent]

    /** Whether this client asked Fleet to delete [agent]. */
    fun requestedDeletion(agent: String): Boolean = agent in requested

    /**
     * Moves the agent to inbox [state], waking it at [until] when snoozing,
     * if its summary's version is still current. Settling or snoozing a
     * Ready agent reports [left].
     */
    fun setInbox(summary: RootSummary, state: String, until: Long? = null) {
        if (writing) return
        val operation = prepareWrite(
            "/agents/${summary.id}/inbox",
            buildJsonObject {
                put("state", state)
                if (until != null) put("until", until)
            },
            method = "PUT",
            version = summary.version,
        )
        writing = true
        snoozeMessage = null
        scope.launch {
            try {
                write(operation)
                if (dialog is ActionDialog.Snooze) dialog = null
                if (summary.inbox == Inbox.PENDING && (state == Inbox.SETTLED || state == Inbox.SNOOZED)) {
                    mutableLeft.emit(LeftInbox(summary.id))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is ApiError && e.status == 412) INBOX_CHANGED else failureMessage(e)
                val snoozing = dialog
                if (state == Inbox.SNOOZED && snoozing is ActionDialog.Snooze && snoozing.agent == summary.id) {
                    snoozeMessage = message
                } else {
                    messages.show(message, agent = summary.id)
                }
            } finally {
                writing = false
            }
        }
    }

    /** Snoozes with a preset. */
    fun snooze(summary: RootSummary, choice: SnoozeChoice, now: Long, zone: ZoneId) =
        setInbox(summary, Inbox.SNOOZED, choice.until(now, zone))

    fun openSnooze(agent: String, fromList: Boolean = false) {
        if (dialog != null) return
        snoozeMessage = null
        dialog = ActionDialog.Snooze(agent, fromList)
    }

    /** Snoozes until a chosen time, which must be in the future. */
    fun snoozeUntil(summary: RootSummary, until: Long, now: Long) {
        if (writing) return
        if (until <= now) {
            snoozeMessage = FUTURE_TIME
            return
        }
        setInbox(summary, Inbox.SNOOZED, until)
    }

    /** Pins or unpins the agent, if its newest metadata version is still current. */
    fun setPinned(summary: RootSummary, details: AgentDetails?, pinned: Boolean) {
        if (writing) return
        val metadata = newestMetadata(summary, details) ?: return
        val operation = prepareWrite(
            "/agents/${summary.id}/pinned",
            buildJsonObject { put("pinned", pinned) },
            method = "PUT",
            version = metadata.metadataVersion,
        )
        writing = true
        scope.launch {
            try {
                write(operation)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ApiError && e.status == 412) {
                    messages.show(
                        PIN_CHANGED,
                        ShortMessage.Action(RETRY) { retryPin(summary.id, details, pinned) },
                        agent = summary.id,
                    )
                } else {
                    messages.show(failureMessage(e), agent = summary.id)
                }
            } finally {
                writing = false
            }
        }
    }

    /** Retries a pin with the summary as it is by then, so that it checks the newest version. */
    private fun retryPin(agent: String, details: AgentDetails?, pinned: Boolean) {
        val summary = summaries(agent) as? RootSummary ?: return
        setPinned(summary, details?.takeIf { it.id == agent }, pinned)
    }

    /** Opens **Rename agent** with the newest known title. */
    fun openRename(metadata: AgentMetadata, fromList: Boolean = false) {
        if (dialog != null || metadata.parent != null) return
        rename = TitleEdit(metadata)
        dialog = ActionDialog.Rename(metadata.id, fromList)
    }

    /**
     * Saves the rename. On success the dialog closes and the agent is read
     * again, to be merged by revision rather than set here. A conflict reads
     * the current title for review, keeping the draft.
     */
    fun saveTitle() {
        val edit = rename ?: return
        if (edit.saving || edit.conflict) return
        edit.saving = true
        edit.message = null
        scope.launch {
            try {
                edit.save(write)
                if (rename === edit) close()
                try {
                    publish(readAgent(edit.id))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The agent's subscription delivers the saved title.
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (rename !== edit) return@launch
                when {
                    e is ApiError && e.status == 412 -> reload(edit)
                    edit.operation != null -> edit.message = UNCONFIRMED_TITLE
                    else -> edit.message = "${(e as? TitleProblem)?.message ?: failureMessage(e)} Your draft is kept."
                }
            } finally {
                edit.saving = false
            }
        }
    }

    /** Reads the current title after a conflict, for **Load current title**. */
    fun reloadTitle() {
        val edit = rename ?: return
        if (edit.saving) return
        scope.launch { reload(edit) }
    }

    private suspend fun reload(edit: TitleEdit) {
        edit.saving = true
        try {
            val read = edit.refresh(this.read)
            publish(read)
            if (rename !== edit) return
            val current = edit.current?.let { "“$it”" } ?: "no title"
            edit.message = "The title changed elsewhere to $current. Your draft is kept. Review it, then save again."
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (rename === edit) edit.message = LOAD_FAILED
        } finally {
            edit.saving = false
        }
    }

    private suspend fun readAgent(id: String): AgentRead {
        val response = read("/agents/$id")
        return AgentRead(FleetJson.decodeFromJsonElement(AgentDetails.serializer(), response.data ?: JsonNull), response.revision)
    }

    private suspend fun publish(read: AgentRead) {
        mutableReads.emit(read)
    }

    /** Opens the confirmation for deleting [agent], showing a deletion already under way. */
    fun confirmDelete(agent: String, fromList: Boolean = false) {
        if (dialog != null) return
        val deletion = deletions.getOrPut(agent) { AgentDeletion(agent) }
        deletion.message = null
        dialog = ActionDialog.Delete(agent, fromList)
    }

    /**
     * Deletes [agent]. It stays listed until Fleet confirms, and then leaves
     * with its subagents. Retrying after an uncertain answer repeats the
     * same request.
     */
    fun delete(agent: String) {
        val deletion = deletions.getOrPut(agent) { AgentDeletion(agent) }
        if (deletion.deleting) return
        deletion.message = null
        requested += agent
        scope.launch {
            try {
                if (deletion.send(write)) removeTree(agent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!deletion.uncertain && deletions[agent] === deletion) deletions.remove(agent)
                if (!deletion.uncertain) requested -= agent
                val message = deletionError(e, deletion)
                if ((dialog as? ActionDialog.Delete)?.agent == agent) {
                    deletion.message = message
                } else {
                    messages.show(message, agent = agent)
                }
            }
        }
    }

    /** Whether the open dialog has a write in flight, which it must not be closed under. */
    val busy: Boolean
        get() = when (val open = dialog) {
            is ActionDialog.Rename -> rename?.saving == true
            is ActionDialog.Snooze -> writing
            is ActionDialog.Delete -> deletions[open.agent]?.deleting == true
            null -> false
        }

    /** Closes the open dialog, unless its write is in flight. */
    fun dismiss() {
        if (!busy) close()
    }

    private fun close() {
        dialog = null
        rename = null
        snoozeMessage = null
    }

    /** Forgets deleted agents: their dialogs and deletions. */
    fun forget(agents: Collection<String>) {
        if (dialog?.agent in agents) close()
        agents.forEach(deletions::remove)
    }

    private companion object {
        const val INBOX_CHANGED = "This agent changed. Review its state and try again."
        const val PIN_CHANGED = "This agent changed."
        const val FUTURE_TIME = "Choose a time in the future."
        const val RETRY = "Retry"
        const val UNCONFIRMED_TITLE = "Could not confirm the change. Your draft is kept; retry this save to confirm it."
        const val LOAD_FAILED = "Could not load the current title. Your draft is kept. Load it before saving again."
    }
}

/**
 * Does what the status menu's [action] asks for [agent]. [summary] is its
 * place in the list and [details] its own metadata, when known.
 * [stopBackground] stops its async tool calls. A long-press in the list
 * opens dialogs [fromList].
 */
fun AgentActions.perform(
    action: MenuAction,
    agent: String,
    summary: AgentSummary?,
    details: AgentDetails?,
    stopBackground: () -> Unit,
    clock: java.time.Clock,
    fromList: Boolean = false,
) {
    // Inbox and pin actions are for root agents only.
    val root = summary as? RootSummary
    when (action) {
        MenuAction.Rename -> newestMetadata(summary, details)?.let { openRename(it, fromList) }
        MenuAction.Pin -> root?.let { setPinned(it, details, pinned = pinnedAt(it, details) == null) }
        MenuAction.Restore -> root?.let { setInbox(it, Inbox.PENDING) }
        MenuAction.Settle -> root?.let { setInbox(it, Inbox.SETTLED) }
        MenuAction.SnoozeHour -> root?.let { snooze(it, SnoozeChoice.Hour, clock.millis(), clock.zone) }
        MenuAction.SnoozeThreeHours -> root?.let { snooze(it, SnoozeChoice.ThreeHours, clock.millis(), clock.zone) }
        MenuAction.SnoozeTomorrow -> root?.let { snooze(it, SnoozeChoice.TomorrowMorning, clock.millis(), clock.zone) }
        MenuAction.SnoozeChoose -> openSnooze(agent, fromList)
        MenuAction.StopBackground -> stopBackground()
        MenuAction.Delete -> confirmDelete(agent, fromList)
        // The agent screen switches its own view and opens its subagents.
        MenuAction.SearchMessages, MenuAction.ShowTrace, MenuAction.ShowChat, MenuAction.ShowSubagents -> Unit
    }
}
