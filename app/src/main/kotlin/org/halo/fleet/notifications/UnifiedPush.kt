package org.halo.fleet.notifications

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.GeneralSecurityException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/**
 * Web Push through UnifiedPush (spec AND_3): a distributor app, such as ntfy,
 * holds the connection and passes messages on by broadcast. The app keeps
 * its own keys and decrypts messages itself. [onMessage] hears each
 * message, and [onChanged] a new endpoint, or null when the distributor
 * ends the subscription.
 */
class UnifiedPush(
    private val context: Context,
    private val keys: PushKeyStore,
    private val onMessage: suspend (ByteArray?) -> Unit,
    private val onChanged: (PushSubscription?) -> Unit,
) : PushTransport {

    private val preferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val answers = ConcurrentHashMap<String, CompletableDeferred<Answer>>()
    @Volatile private var choice: CompletableDeferred<String?>? = null

    override suspend fun register(serverKey: String): PushRegistration {
        val distributor = distributor() ?: return PushRegistration.NoService
        return withContext(Dispatchers.IO) {
            val saved = registration()
            val current = keys.current()
            val renew = saved != null && current != null && saved.distributor == distributor && saved.serverKey == serverKey
            val token = if (renew) saved.token else UUID.randomUUID().toString()
            if (!renew && saved != null) sendUnregister(saved)
            val pushKeys = if (renew) current else keys.create()
            save(Registration(distributor, token, serverKey, saved?.endpoint.takeIf { renew }))
            val answer = CompletableDeferred<Answer>().also { answers[token] = it }
            sendRegister(distributor, token, serverKey)
            val result = withTimeoutOrNull(ANSWER_TIMEOUT) { answer.await() }
            answers.remove(token)
            val endpoint = (result as? Answer.Endpoint)?.url ?: saved?.endpoint.takeIf { renew && result == null }
            if (endpoint != null) {
                PushRegistration.Subscribed(PushSubscription(endpoint, pushKeys.p256dh, pushKeys.authSecret))
            } else {
                end()
                PushRegistration.Failed((result as? Answer.Refused)?.reason.message())
            }
        }
    }

    override suspend fun unregister() = withContext(Dispatchers.IO) { end() }

    /** Handles a broadcast from the distributor, off the main thread. */
    suspend fun receive(intent: Intent) {
        val token = intent.getStringExtra(EXTRA_TOKEN) ?: return
        val saved = registration()?.takeIf { it.token == token } ?: return
        when (intent.action) {
            ACTION_NEW_ENDPOINT -> {
                val endpoint = intent.getStringExtra(EXTRA_ENDPOINT) ?: return
                save(saved.copy(endpoint = endpoint))
                val waiting = answers[token]
                if (waiting != null) {
                    waiting.complete(Answer.Endpoint(endpoint))
                } else if (endpoint != saved.endpoint) {
                    keys.current()?.let { onChanged(PushSubscription(endpoint, it.p256dh, it.authSecret)) }
                }
                acknowledge(saved, intent)
            }
            ACTION_REGISTRATION_FAILED -> answers[token]?.complete(Answer.Refused(intent.getStringExtra(EXTRA_REASON)))
            ACTION_UNREGISTERED -> {
                end(tell = false)
                answers[token]?.complete(Answer.Refused(null)) ?: onChanged(null)
            }
            ACTION_MESSAGE -> {
                val message = intent.getByteArrayExtra(EXTRA_BYTES_MESSAGE) ?: return
                val plaintext = keys.current()?.let { pushKeys ->
                    try {
                        decryptWebPush(message, pushKeys)
                    } catch (_: GeneralSecurityException) {
                        null
                    }
                }
                onMessage(plaintext)
                acknowledge(saved, intent)
            }
        }
    }

    /** The distributor the user picked in its link activity, or null if they did not. */
    fun chosen(distributor: String?) {
        distributor?.let { preferences.edit { putString(DISTRIBUTOR, it) } }
        choice?.complete(distributor)
    }

    /**
     * The distributor to use: the one used before while it is installed,
     * else the default one, asking the user to pick when there are several.
     */
    private suspend fun distributor(): String? {
        val installed = installedDistributors()
        preferences.getString(DISTRIBUTOR, null)?.takeIf { it in installed }?.let { return it }
        val link = context.packageManager
            .resolveActivity(linkIntent(), PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        val picked = when {
            link in installed -> link
            // The system asks which distributor to use.
            link != null -> pick()
            else -> installed.singleOrNull()
        }
        return picked?.takeIf { it in installed }?.also { preferences.edit { putString(DISTRIBUTOR, it) } }
    }

    private suspend fun pick(): String? = withContext(Dispatchers.Main) {
        val picked = CompletableDeferred<String?>()
        choice?.complete(null)
        choice = picked
        context.startActivity(Intent(context, DistributorChoiceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        picked.await()
    }

    private fun installedDistributors(): Set<String> =
        context.packageManager
            .queryBroadcastReceivers(Intent(ACTION_REGISTER), PackageManager.ResolveInfoFlags.of(0))
            .filter { it.activityInfo.exported && it.activityInfo.packageName != context.packageName }
            .mapTo(HashSet()) { it.activityInfo.packageName }

    private fun sendRegister(distributor: String, token: String, serverKey: String) = send(
        Intent(ACTION_REGISTER).setPackage(distributor)
            .putExtra(EXTRA_TOKEN, token)
            .putExtra(EXTRA_VAPID, serverKey.trimEnd('='))
            // Distributors from before AND_3 identify apps by these.
            .putExtra(EXTRA_APPLICATION, context.packageName)
            .putExtra(EXTRA_FEATURES, arrayOf(FEATURE_BYTES_MESSAGE)),
    )

    private fun sendUnregister(registration: Registration) = send(
        Intent(ACTION_UNREGISTER).setPackage(registration.distributor)
            .putExtra(EXTRA_TOKEN, registration.token)
            .putExtra(EXTRA_APPLICATION, context.packageName),
    )

    private fun acknowledge(registration: Registration, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_MESSAGE_ID) ?: return
        context.sendBroadcast(
            Intent(ACTION_MESSAGE_ACK).setPackage(registration.distributor)
                .putExtra(EXTRA_TOKEN, registration.token)
                .putExtra(EXTRA_MESSAGE_ID, id),
        )
    }

    /** Sends to a distributor, which learns who is asking from the shared identity. */
    private fun send(intent: Intent) =
        context.sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())

    /** Forgets the subscription and its keys, telling the distributor unless it ended it itself. */
    @Synchronized
    private fun end(tell: Boolean = true) {
        val saved = registration() ?: return
        if (tell) sendUnregister(saved)
        preferences.edit(commit = true) { remove(TOKEN); remove(SERVER_KEY); remove(ENDPOINT); remove(REGISTERED_WITH) }
        keys.delete()
    }

    @Synchronized
    private fun registration(): Registration? {
        val token = preferences.getString(TOKEN, null) ?: return null
        return Registration(
            distributor = preferences.getString(REGISTERED_WITH, null) ?: return null,
            token = token,
            serverKey = preferences.getString(SERVER_KEY, null) ?: return null,
            endpoint = preferences.getString(ENDPOINT, null),
        )
    }

    @Synchronized
    private fun save(registration: Registration) = preferences.edit(commit = true) {
        putString(REGISTERED_WITH, registration.distributor)
        putString(TOKEN, registration.token)
        putString(SERVER_KEY, registration.serverKey)
        putString(ENDPOINT, registration.endpoint)
    }

    private data class Registration(val distributor: String, val token: String, val serverKey: String, val endpoint: String?)

    private sealed interface Answer {
        data class Endpoint(val url: String) : Answer
        data class Refused(val reason: String?) : Answer
    }

    companion object {
        const val ACTION_NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
        const val ACTION_REGISTRATION_FAILED = "org.unifiedpush.android.connector.REGISTRATION_FAILED"
        const val ACTION_UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
        const val ACTION_MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
        const val ACTION_REGISTER = "org.unifiedpush.android.distributor.REGISTER"
        const val ACTION_UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"
        const val ACTION_MESSAGE_ACK = "org.unifiedpush.android.distributor.MESSAGE_ACK"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_ENDPOINT = "endpoint"
        const val EXTRA_REASON = "reason"
        const val EXTRA_VAPID = "vapid"
        const val EXTRA_BYTES_MESSAGE = "bytesMessage"
        const val EXTRA_MESSAGE_ID = "id"
        private const val EXTRA_APPLICATION = "application"
        private const val EXTRA_FEATURES = "features"
        private const val FEATURE_BYTES_MESSAGE = "org.unifiedpush.android.distributor.feature.BYTES_MESSAGE"

        private const val FILE = "unifiedpush"
        private const val DISTRIBUTOR = "distributor"
        private const val REGISTERED_WITH = "registered_with"
        private const val TOKEN = "token"
        private const val SERVER_KEY = "server_key"
        private const val ENDPOINT = "endpoint"
        private val ANSWER_TIMEOUT = 20.seconds

        /** Opens the default distributor's link activity, which answers with which app it is. */
        fun linkIntent() = Intent(Intent.ACTION_VIEW, "unifiedpush://link".toUri())

        /** Where people can find a distributor to install. */
        val distributorsPage: Uri = "https://unifiedpush.org/users/distributors/".toUri()

        private fun String?.message(): String = when (this) {
            "NETWORK" -> "The push service could not be reached."
            "ACTION_REQUIRED" -> "The push service app needs attention. Open it, then try again."
            null -> "The push service did not answer."
            else -> "The push service could not register this device."
        }
    }
}
