package org.halo.fleet.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * The places the signed-in app can show. Only [AgentList], [Agent] and
 * [NewAgent] have screens so far, and nothing navigates to the others yet.
 */
@Serializable
sealed interface Destination : NavKey {
    @Serializable
    data object AgentList : Destination

    /** An agent's conversation, scrolled to the tool [call] when one is given. */
    @Serializable
    data class Agent(val id: String, val call: String? = null) : Destination

    @Serializable
    data object NewAgent : Destination

    @Serializable
    data object Settings : Destination

    @Serializable
    data object Roles : Destination

    @Serializable
    data class Role(val name: String) : Destination

    @Serializable
    data object Providers : Destination

    @Serializable
    data class Provider(val name: String) : Destination

    @Serializable
    data class Plugin(val name: String) : Destination
}
