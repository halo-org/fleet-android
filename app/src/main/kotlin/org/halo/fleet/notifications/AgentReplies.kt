package org.halo.fleet.notifications

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.failureMessage
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.session.SessionState
import org.halo.fleet.session.SessionStore
import java.io.InterruptedIOException
import kotlin.time.Duration.Companion.seconds

/**
 * Sends replies written in a notification. A reply is queued, so it waits
 * for any turn the agent started since and is not mixed into it.
 */
class AgentReplies(
    private val sessions: SessionStore,
    private val api: FleetApi,
    private val notifications: AgentNotifications,
) {
    /**
     * Sends [reply] to [agent], from its notification titled [title] and
     * [posted] then. Sent, that notification closes. Otherwise it says why,
     * and offers to retry the same request when Fleet may have it, since
     * only a repeat under the same key cannot arrive twice. A reply goes
     * only to the Fleet it was written for.
     */
    suspend fun send(agent: String, title: String, reply: ReplyOperation, posted: Long) {
        val rejection = try {
            // Android stops a receiver of a notification's action within ten seconds.
            withTimeout(TIME_LIMIT) {
                val session = (sessions.state.first { it != SessionState.Loading } as? SessionState.SignedIn)?.session
                when {
                    session == null -> NOT_SIGNED_IN
                    session.server.toString() != reply.server -> OTHER_FLEET
                    else -> {
                        api.write(session, reply.operation)
                        null
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            return notifications.replyFailed(agent, title, reply, failureMessage(InterruptedIOException()), retry = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            if (e.status in 400..499 && e.status != 409) e.message.orEmpty() else return unconfirmed(agent, title, reply, e)
        } catch (e: Exception) {
            return unconfirmed(agent, title, reply, e)
        }
        if (rejection == null) {
            notifications.replied(agent, posted)
        } else {
            notifications.replyFailed(agent, title, reply, rejection, retry = false)
        }
    }

    private fun unconfirmed(agent: String, title: String, reply: ReplyOperation, error: Exception) =
        notifications.replyFailed(agent, title, reply, failureMessage(error), retry = true)

    private companion object {
        const val NOT_SIGNED_IN = "Sign in to Fleet to reply."
        const val OTHER_FLEET = "Fleet is now signed in to another server."
        val TIME_LIMIT = 8.seconds
    }
}

/** A reply's text and the one request that sends it to [server], which every retry repeats. */
@Serializable
data class ReplyOperation(val server: String, val text: String, val operation: WriteOperation)

/** Prepares [text] as a queued message to [agent] on [server]. */
fun replyOperation(server: String, agent: String, text: String) = ReplyOperation(
    server,
    text,
    prepareWrite(
        "/agents/$agent/messages",
        buildJsonObject {
            put("id", newId())
            put("mode", "queue")
            putJsonArray("content") {
                addJsonObject {
                    put("type", "text")
                    put("text", text)
                }
            }
        },
    ),
)
