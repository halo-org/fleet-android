package org.halo.fleet.providers

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.halo.fleet.roles.pathSegment
import org.halo.fleet.sync.FleetJson
import kotlin.time.Duration.Companion.seconds

/** The sign-in a connection offers now, with a [note] saying why there is none or why it is asked for again. */
@Immutable
data class SignInChoices(val note: String?, val methods: List<SignInMethod>)

/**
 * What a connection's card offers: its API keys and available OAuth methods
 * while signed out, and once signed in, its OAuth methods only when the
 * service asked for more access. A single such method is “Grant access”.
 */
fun signInChoices(connection: Connection): SignInChoices {
    val methods = connection.methods.filter { it.offered }
    if (!connection.connected) return SignInChoices(if (methods.isEmpty()) "No sign-in offered." else null, methods)
    if (connection.requestedScopes.isNullOrEmpty()) return SignInChoices(null, emptyList())
    val oauth = methods.filter { it.oauth }
    return SignInChoices(
        "This service asked for more access.",
        if (oauth.size == 1) listOf(oauth[0].copy(title = "Grant access")) else oauth,
    )
}

/** An authorization attempt as Fleet reports it. */
@Immutable
@Serializable
data class Authorization(
    val id: String,
    val url: String,
    @SerialName("redirect_uri") val redirectUri: String? = null,
    val issuer: String? = null,
    val status: String = PENDING,
    val error: String? = null,
) {
    val failed: Boolean get() = status == FAILED
    val complete: Boolean get() = status == COMPLETE
}

private const val PENDING = "pending"
private const val FAILED = "failed"
private const val COMPLETE = "complete"

/**
 * A sign-in to the connection [connection] with [method], from the moment
 * it is chosen. Fleet's [authorization] arrives once the attempt has
 * started, and [resource] is the method's protected resource, if any.
 */
@Immutable
data class SignInAttempt(
    val connection: String,
    val provider: String,
    val method: String,
    val resource: String? = null,
    val authorization: Authorization? = null,
) {
    val started: Boolean get() = authorization != null

    /** Where the browser goes to sign in. */
    val url: String? get() = authorization?.url

    /** “Sign in at <issuer host> to connect <resource host>.”, or “Complete sign-in in the browser.”. */
    val text: String get() = attemptText(authorization?.issuer, resource)

    /** Whether the browser returns to a loopback address, or to none Fleet names, so the address may need pasting. */
    val offersPaste: Boolean get() = authorization?.let { offersPaste(it.redirectUri) } == true

    /**
     * Whether [address] is where this attempt's sign-in page finished: a
     * plain HTTP loopback address whose `state` is this attempt.
     */
    fun finishedAt(address: String): Boolean {
        val url = address.trim().toHttpUrlOrNull() ?: return false
        return url.scheme == "http" && url.loopback && url.queryParameter("state") == authorization?.id
    }
}

fun attemptText(issuer: String?, resource: String?): String {
    val issuerHost = issuer?.toHttpUrlOrNull()?.hostAndPort
    val resourceHost = resource?.toHttpUrlOrNull()?.hostAndPort
    if (issuerHost == null || resourceHost == null) return "Complete sign-in in the browser."
    return "Sign in at $issuerHost to connect $resourceHost."
}

fun offersPaste(redirectUri: String?): Boolean = redirectUri == null || redirectUri.toHttpUrlOrNull()?.loopback == true

/** The first web address in shared text, such as a page a browser shares with its title. */
fun sharedAddress(text: String): String? =
    text.split(Regex("\\s+")).firstNotNullOfOrNull { word -> word.takeIf { it.toHttpUrlOrNull() != null } }

private val HttpUrl.loopback: Boolean get() = host in LOOPBACK

/** The host as a URL's authority writes it, with the port only when it is not the scheme's default. */
private val HttpUrl.hostAndPort: String
    get() {
        val name = if (':' in host) "[$host]" else host
        return if (port == HttpUrl.defaultPort(scheme)) name else "$name:$port"
    }

private val LOOPBACK = setOf("127.0.0.1", "localhost", "::1")

/**
 * Starts signing in to [connection] with [method]. The app sends no
 * `redirect_uri`: it cannot receive a loopback redirect, so Fleet listens
 * itself or uses its own callback, and the address can be pasted back.
 */
suspend fun startAuthorization(send: Send, connection: String, method: String): Authorization {
    val body = buildJsonObject { put("method", JsonPrimitive(method)) }
    return decodeAuthorization(send(FleetRequest("${connectionPath(connection)}/authorizations", "POST", body)).data)
}

/** Reads the attempt [id], allowing Fleet [POLL_TIMEOUT] to answer as Fleet Web does. */
suspend fun readAuthorization(send: Send, connection: String, id: String): Authorization =
    decodeAuthorization(send(FleetRequest("${connectionPath(connection)}/authorizations/${pathSegment(id)}", timeout = POLL_TIMEOUT)).data)

/** Passes the address a sign-in page finished on to the attempt [id]. */
suspend fun sendCallback(send: Send, connection: String, id: String, url: String) {
    val body = buildJsonObject { put("url", JsonPrimitive(url)) }
    send(FleetRequest("${connectionPath(connection)}/authorizations/${pathSegment(id)}/callback", "POST", body))
}

suspend fun saveApiKey(send: Send, connection: String, method: String, key: String) {
    val body = buildJsonObject {
        put("method", JsonPrimitive(method))
        put("key", JsonPrimitive(key))
    }
    send(FleetRequest("${connectionPath(connection)}/credential", "PUT", body))
}

/** Signs out of [connection], returning whether the service confirmed it revoked the sign-in. */
suspend fun removeCredential(send: Send, connection: String): Boolean {
    val answer = send(FleetRequest("${connectionPath(connection)}/credential", "DELETE")).data as? JsonObject
    return answer?.get("revocation_confirmed")?.jsonPrimitive?.booleanOrNull == true
}

private fun decodeAuthorization(data: kotlinx.serialization.json.JsonElement?): Authorization =
    FleetJson.decodeFromJsonElement(Authorization.serializer(), data ?: JsonObject(emptyMap()))

private fun connectionPath(id: String) = "/connections/${pathSegment(id)}"

private val POLL_TIMEOUT = 40.seconds
