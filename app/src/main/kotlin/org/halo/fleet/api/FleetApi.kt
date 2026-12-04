package org.halo.fleet.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.halo.fleet.session.ServerAddress
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** The outcome of checking a server address and admin token with Fleet. */
sealed interface SignInCheck {
    data object Accepted : SignInCheck

    sealed interface Failure : SignInCheck

    data object TokenRejected : Failure

    /** The address answered, but not as a Fleet API. */
    data object NotFleet : Failure

    data class Redirected(val location: String?) : Failure

    data class Unreachable(val reason: Reason) : Failure {
        enum class Reason { UnknownHost, Refused, TimedOut, UntrustedCertificate, Insecure, Other }
    }

    data class ServerError(val status: Int, val message: String?) : Failure
}

/**
 * Talks to a Fleet server. The client is created on first use, off the main
 * thread, since setting up TLS reads the system's certificates.
 */
class FleetApi(client: Lazy<OkHttpClient>) {

    private val client by client

    /** Asks for the role list, which needs the token and is cheap to answer. */
    suspend fun checkSignIn(server: ServerAddress, token: String): SignInCheck = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(server.endpoint("roles"))
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            return@withContext SignInCheck.Unreachable(reason(e))
        }
        response.use(::signInCheck)
    }

    private fun signInCheck(response: Response): SignInCheck = when {
        response.code == 401 -> SignInCheck.TokenRejected
        response.isRedirect -> SignInCheck.Redirected(response.header("Location"))
        response.code == 404 -> SignInCheck.NotFleet
        response.isSuccessful ->
            if (response.body.contentType()?.subtype == "json") SignInCheck.Accepted else SignInCheck.NotFleet
        else -> SignInCheck.ServerError(response.code, errorMessage(response))
    }

    private fun errorMessage(response: Response): String? = try {
        json.decodeFromString<ErrorBody>(response.peekBody(MAX_ERROR_BYTES).string()).error.message
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun reason(e: IOException): SignInCheck.Unreachable.Reason = when (e) {
        is UnknownHostException -> SignInCheck.Unreachable.Reason.UnknownHost
        is ConnectException -> SignInCheck.Unreachable.Reason.Refused
        is InterruptedIOException -> SignInCheck.Unreachable.Reason.TimedOut
        is SSLPeerUnverifiedException -> SignInCheck.Unreachable.Reason.UntrustedCertificate
        is SSLHandshakeException ->
            if (e.cause is CertificateException) {
                SignInCheck.Unreachable.Reason.UntrustedCertificate
            } else {
                SignInCheck.Unreachable.Reason.Insecure
            }
        is SSLException -> SignInCheck.Unreachable.Reason.Insecure
        else -> SignInCheck.Unreachable.Reason.Other
    }

    @Serializable
    private class ErrorBody(val error: Detail) {
        @Serializable
        class Detail(val message: String? = null)
    }

    private companion object {
        const val MAX_ERROR_BYTES = 64L * 1024
        val json = Json { ignoreUnknownKeys = true }
    }
}
