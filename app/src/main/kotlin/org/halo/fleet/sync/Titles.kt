package org.halo.fleet.sync

/**
 * The title to show for an agent: its own title, or its role's title and the
 * last six digits of its ID. Pass the [newestMetadata] of the agent's feeds.
 */
fun agentTitle(agent: AgentMetadata, roleTitle: String = agent.role): String =
    agent.title?.takeIf(String::isNotEmpty) ?: "$roleTitle · ${agent.id.takeLast(6)}"
