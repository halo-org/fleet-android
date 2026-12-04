package org.halo.fleet.api

/** What a subscription reports: its connection status, each event, and a final reset. */
sealed interface SubscriptionUpdate {
    data class Status(val status: SubscriptionStatus) : SubscriptionUpdate

    /**
     * Fleet cannot resume the subscription, with 400, 404 or 410, for example
     * because the agent was deleted. The subscription ends here.
     */
    data class Reset(val status: Int) : SubscriptionUpdate
}

enum class SubscriptionStatus { Connecting, Live, Offline }
