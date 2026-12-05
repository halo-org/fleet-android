package org.halo.fleet.providers

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateSetOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.halo.fleet.api.failureMessage
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The session's connection writes and OAuth sign-ins. Sign-ins run for the
 * session rather than for a page, so they continue while the user moves
 * around, and a page shows the attempts in progress when it opens again.
 * Errors go to the provider's page, or wait for it to open. Use it from the
 * main thread.
 *
 * [openPage] opens a sign-in page in the browser, and says whether an app
 * could open it.
 */
@Stable
class SignIns(
    private val registry: ProviderRegistry,
    private val openPage: (String) -> Boolean,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private val attempts = mutableStateMapOf<String, SignInAttempt>()
    private val busy = mutableStateSetOf<String>()
    private val addresses = HashMap<String, TextFieldState>()

    /** The sign-in in progress for the connection [id]. */
    fun attempt(id: String): SignInAttempt? = attempts[id]

    /** Whether a started attempt waits for an address that may need pasting. */
    val awaitingAddress: Boolean get() = attempts.values.any { it.offersPaste }

    fun signingOut(connection: String): Boolean = "sign-out:$connection" in busy

    fun savingKey(connection: String, method: String): Boolean = savingKeyOf(connection, method) in busy

    fun finishing(attempt: SignInAttempt): Boolean = finishingOf(attempt) in busy

    /** The paste field of a started [attempt], kept with it while the user moves around. */
    fun address(attempt: SignInAttempt): TextFieldState =
        addresses.getOrPut(attempt.authorization?.id.orEmpty()) { TextFieldState() }

    /**
     * Signs in to [connection] with the OAuth [method]: starts the attempt,
     * opens its page unless the method has a protected resource, whose card
     * names the servers first, and polls Fleet until it completes, fails or
     * runs out of time.
     */
    fun signIn(connection: Connection, method: SignInMethod) {
        if (attempts[connection.id] != null) return
        val provider = connection.provider
        var attempt = SignInAttempt(connection.id, provider, method.name, method.resource)
        attempts[connection.id] = attempt
        registry.showFailure(provider, null)
        registry.launch {
            try {
                // Fleet discovers a resource's sign-in server as it starts, from what it last checked.
                if (method.resource != null) registry.refresh()
                val authorization = startAuthorization(registry.send, connection.id, method.name)
                // Signing out meanwhile ends the attempt.
                if (attempts[connection.id] === attempt) {
                    attempt = attempt.copy(authorization = authorization)
                    attempts[connection.id] = attempt
                    if (method.resource == null && !openPage(authorization.url)) registry.showFailure(provider, NO_BROWSER)
                    registry.refreshLater()
                    poll(attempt)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempts[connection.id] === attempt) registry.showFailure(provider, (e as? SignInEnded)?.message ?: failureMessage(e))
            } finally {
                attempt.authorization?.let { addresses.remove(it.id) }
                if (attempts[connection.id] === attempt) attempts.remove(connection.id)
            }
            try {
                registry.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                registry.showFailure(provider, failureMessage(e))
            }
        }
    }

    private suspend fun poll(attempt: SignInAttempt) {
        val id = attempt.authorization!!.id
        val deadline = timeSource.markNow() + POLL_LIMIT
        while (deadline.hasNotPassedNow()) {
            delay(POLL_INTERVAL)
            if (attempts[attempt.connection] !== attempt) return
            val status = readAuthorization(registry.send, attempt.connection, id)
            if (status.failed) throw SignInEnded(status.error?.ifEmpty { null } ?: "Sign-in failed. Please try again.")
            if (status.complete) return
        }
        throw SignInEnded("Sign-in expired. Please try again.")
    }

    /** Opens the sign-in page of a started [attempt] again. */
    fun open(attempt: SignInAttempt) {
        val url = attempt.url ?: return
        if (!openPage(url)) registry.showFailure(attempt.provider, NO_BROWSER)
    }

    /**
     * Passes the address in the [attempt]'s paste field to Fleet, and clears
     * the field if it still holds what was sent. Polling reports the outcome.
     */
    fun finish(attempt: SignInAttempt) {
        val id = attempt.authorization?.id ?: return
        val key = finishingOf(attempt)
        if (key in busy) return
        val field = address(attempt)
        val value = field.text.toString().trim()
        if (value.isEmpty()) return
        busy += key
        registry.showFailure(attempt.provider, null)
        registry.launch {
            try {
                sendCallback(registry.send, attempt.connection, id, value)
                if (field.text.toString().trim() == value) field.clearText()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                registry.showFailure(attempt.provider, failureMessage(e))
            } finally {
                busy -= key
            }
        }
    }

    /**
     * Fills the paste field of the attempt that waits for [text], an address
     * shared to the app, and returns the provider whose page shows it. The
     * attempt the address names is preferred, then the only one waiting.
     */
    fun receive(text: String): String? {
        val address = sharedAddress(text) ?: return null
        val waiting = attempts.values.filter { it.offersPaste }
        val attempt = waiting.find { it.finishedAt(address) } ?: waiting.singleOrNull() ?: return null
        address(attempt).setTextAndPlaceCursorAtEnd(address)
        return attempt.provider
    }

    /** Fills the empty paste field of [attempt] with [clip], when it is where the attempt's sign-in page finished. */
    fun prefill(attempt: SignInAttempt, clip: String) {
        val field = address(attempt)
        if (field.text.isEmpty() && attempt.finishedAt(clip)) field.setTextAndPlaceCursorAtEnd(clip.trim())
    }

    /**
     * Saves the API key in [field] for [connection], and clears the field if
     * it still holds the key that was sent.
     */
    fun saveKey(connection: Connection, method: SignInMethod, field: TextFieldState) {
        val key = savingKeyOf(connection.id, method.name)
        val value = field.text.toString()
        if (key in busy || value.isEmpty()) return
        busy += key
        registry.showFailure(connection.provider, null)
        registry.launch {
            try {
                saveApiKey(registry.send, connection.id, method.name, value)
                busy -= key
                if (field.text.toString() == value) field.clearText()
                registry.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                busy -= key
                registry.showFailure(connection.provider, failureMessage(e))
            }
        }
    }

    /**
     * Signs out of [connection] and ends its sign-in in progress. When the
     * service did not confirm it revoked the sign-in, the page says so.
     */
    fun signOut(connection: Connection) {
        val key = "sign-out:${connection.id}"
        if (key in busy) return
        busy += key
        registry.showFailure(connection.provider, null)
        registry.launch {
            try {
                val confirmed = removeCredential(registry.send, connection.id)
                attempts.remove(connection.id)
                registry.refresh()
                if (!confirmed) registry.showFailure(connection.provider, UNCONFIRMED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                registry.showFailure(connection.provider, failureMessage(e))
            } finally {
                busy -= key
            }
        }
    }

    private fun savingKeyOf(connection: String, method: String) = "save-key:$connection\u0000$method"

    private fun finishingOf(attempt: SignInAttempt) = "finish:${attempt.authorization?.id}"

    /** How a sign-in ended without completing, in words for the page. */
    private class SignInEnded(message: String) : Exception(message)

    private companion object {
        val POLL_INTERVAL = 1.seconds
        val POLL_LIMIT = 11.minutes
        const val NO_BROWSER = "No browser could open the sign-in page."
        const val UNCONFIRMED =
            "Signed out locally. Remote revocation could not be confirmed. You can disconnect the app in your provider’s settings."
    }
}
