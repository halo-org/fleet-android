package org.halo.fleet.notifications

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.Session
import java.io.IOException

/** Reads Fleet's VAPID public key, in base64url, from `GET /notifications`. */
suspend fun FleetApi.serverKey(session: Session): String {
    val data = request(session, "/notifications").data as? JsonObject
    val key = ((data?.get("web_push") as? JsonObject)?.get("public_key") as? JsonPrimitive)?.takeIf { it.isString }?.content
    return key?.ifEmpty { null } ?: throw IOException("Fleet sent no notification key.")
}

/**
 * Registers this device, or replaces its registration. Fleet takes the
 * device's origin from the `Origin` header, and uses it to name itself to the
 * push service and to link to agents, so it is the server's own.
 */
suspend fun FleetApi.putDevice(session: Session, id: String, label: String, subscription: PushSubscription) {
    val body = buildJsonObject {
        put("transport", "web_push")
        put("label", label)
        put("endpoint", subscription.endpoint)
        putJsonObject("keys") {
            put("p256dh", subscription.p256dh)
            put("auth", subscription.auth)
        }
    }
    request(session, "/notifications/devices/$id", method = "PUT", body = body, headers = mapOf("Origin" to session.server.origin))
}

/** Removes this device from Fleet. Removing a device Fleet does not know succeeds. */
suspend fun FleetApi.deleteDevice(session: Session, id: String) {
    request(session, "/notifications/devices/$id", method = "DELETE")
}

/** How Fleet lists this device, such as “Fleet on Pixel 8”. */
fun deviceLabel(model: String?): String {
    val name = model?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_MODEL && it.none(Char::isISOControl) }
    return "Fleet on ${name ?: "Android"}"
}

private const val MAX_MODEL = 60
