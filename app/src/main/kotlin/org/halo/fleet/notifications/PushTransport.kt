package org.halo.fleet.notifications

/**
 * A way for Fleet to reach this device with Web Push, such as UnifiedPush.
 * A transport hands each incoming message, decrypted, or null when it could
 * not be read, to the callback it was made with, and reports a subscription
 * that changes or ends on its own.
 */
interface PushTransport {
    /**
     * Subscribes for messages signed with Fleet's VAPID [serverKey], in
     * base64url. A subscription for another key is replaced, and one for
     * the same key is renewed.
     */
    suspend fun register(serverKey: String): PushRegistration

    /** Ends the subscription, if there is one. */
    suspend fun unregister()
}

/** Where Fleet sends this device's messages and the keys it encrypts them with, as `PUT /notifications/devices/{id}` takes them. */
data class PushSubscription(val endpoint: String, val p256dh: String, val auth: String)

sealed interface PushRegistration {
    data class Subscribed(val subscription: PushSubscription) : PushRegistration

    /** Nothing on this device can deliver push messages. */
    data object NoService : PushRegistration

    data class Failed(val message: String) : PushRegistration
}
