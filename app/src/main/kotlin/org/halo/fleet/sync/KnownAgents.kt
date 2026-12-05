package org.halo.fleet.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The newest metadata of agents as last seen outside the agent list, such
 * as subagents that were opened or read, until they are deleted. The list
 * holds a subagent only once its parent's children are listed, and starts
 * again without them after a reconnect, so a nested subagent's parent is
 * named from here. Use it from the main thread.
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
