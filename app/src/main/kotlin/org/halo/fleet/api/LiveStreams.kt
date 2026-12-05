package org.halo.fleet.api

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the streams the app relies on are live: the agent list's stream
 * always, and the update stream of the conversation on screen once it has
 * loaded. Only the latest conversation's report counts, since a closing
 * conversation may report after the next one opens.
 */
class LiveStreams {
    private var listLive = false
    private var conversationLive = true
    private var conversationOwner: Any? = null
    private val mutableLive = MutableStateFlow(false)

    val live: StateFlow<Boolean> = mutableLive.asStateFlow()

    fun list(status: SubscriptionStatus) {
        listLive = status == SubscriptionStatus.Live
        publish()
    }

    /** Reports the update stream of the conversation [owner] shows, or null when it stops. */
    fun conversation(owner: Any, status: SubscriptionStatus?) {
        if (status == null) {
            if (conversationOwner !== owner) return
            conversationOwner = null
            conversationLive = true
        } else {
            conversationOwner = owner
            conversationLive = status == SubscriptionStatus.Live
        }
        publish()
    }

    private fun publish() {
        mutableLive.value = listLive && conversationLive
    }
}
