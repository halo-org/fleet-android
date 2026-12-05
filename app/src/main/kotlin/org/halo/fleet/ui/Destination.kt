package org.halo.fleet.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The places the signed-in app can show. */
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

    /** The role editor for the role [name], or for a new role when it is null. */
    @Serializable
    data class EditRole(val name: String?) : Destination

    @Serializable
    data object Providers : Destination

    @Serializable
    data class Provider(val name: String) : Destination

    /** The provider editor for [name]. */
    @Serializable
    data class EditProvider(val name: String) : Destination

    /** Adding a provider: what to add when [plugin] is null, and then the form for a provider of [plugin]. */
    @Serializable
    data class NewProvider(val plugin: String? = null) : Destination

    @Serializable
    data object Plugins : Destination

    @Serializable
    data class Plugin(val name: String) : Destination

    @Serializable
    data class UpgradePlugin(val name: String) : Destination

    @Serializable
    data object AddPlugin : Destination
}
