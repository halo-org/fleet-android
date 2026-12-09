package org.halo.fleet.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse

/**
 * The newest metadata of agents as last seen outside the agent list, such
 * as subagents that were opened or read, until they are deleted. The list
 * holds a subagent only as it opens from a list of subagents, and starts
 * again without them after a reconnect, so a nested subagent's parent is
 * named from here, and its root's deletion finds it here. Use it from the
 * main thread.
 */
class KnownAgents {
    private val mutableState = MutableStateFlow<Map<String, AgentMetadata>>(emptyMap())

    val state: StateFlow<Map<String, AgentMetadata>> = mutableState.asStateFlow()

    operator fun get(id: String): AgentMetadata? = mutableState.value[id]

    /** Keeps [agent] unless what is known of it is newer. */
    fun remember(agent: AgentMetadata) {
        val known = mutableState.value[agent.id]
        if (known != agent && newestMetadata(known, agent) === agent) mutableState.value += agent.id to agent
    }

    fun forget(ids: Collection<String>) {
        if (ids.any(mutableState.value::containsKey)) mutableState.value -= ids.toSet()
    }
}

/**
 * Remembers [agent], seen outside the agent list, unless [agents] holds its
 * parent deleted: a subagent goes only with its root, so then it is gone
 * too, and is deleted with what is known below it. Returns whether it was
 * remembered.
 */
fun KnownAgents.link(agent: AgentMetadata, agents: AgentCollection): Boolean {
    if (agents.isDeleted(agent.id)) return false
    if (agent.parent?.agent?.let(agents::isDeleted) == true) {
        agents.deleteTree(agent.id, parent = null)
        return false
    }
    remember(agent)
    return true
}

/**
 * Reads agent [id] from Fleet with [read] and remembers it as [link] does.
 * When Fleet no longer has it, its tree is gone, so [agents] deletes the
 * tree as far as it is known. Returns the agent, or null when it is gone;
 * other failures are thrown. [decoding] decodes what it reads.
 */
suspend fun KnownAgents.readAgent(
    id: String,
    agents: AgentCollection,
    read: suspend (path: String) -> ApiResponse,
    decoding: CoroutineDispatcher = Dispatchers.Default,
): AgentDetails? {
    val response = try {
        read("/agents/$id")
    } catch (e: ApiError) {
        if (e.status != 404) throw e
        agents.deleteTree(id, parent = (agents.state.value.agents[id] ?: this[id])?.parent?.agent)
        return null
    }
    val details = withContext(decoding) { FleetJson.decodeFromJsonElement(AgentDetails.serializer(), response.data ?: JsonNull) }
    return details.takeIf { link(it, agents) }
}

/**
 * Remembers the agents from [parent] up to their root, reading each that
 * neither [agents] nor this store holds, as [readAgent] does. Fleet reports
 * only a root's deletion to the root subscription, and deleting a root
 * deletes the subagents known below it, so a subagent's screens close with
 * their root only once this chain is known, as after process death, when
 * nothing of it is.
 */
suspend fun KnownAgents.rememberAncestors(
    parent: String,
    agents: AgentCollection,
    read: suspend (path: String) -> ApiResponse,
    decoding: CoroutineDispatcher = Dispatchers.Default,
) {
    var id: String? = parent
    val seen = HashSet<String>()
    while (id != null && seen.add(id) && !agents.isDeleted(id)) {
        val above = agents.state.value.agents[id] ?: this[id] ?: readAgent(id, agents, read, decoding) ?: return
        id = above.parent?.agent
    }
}
