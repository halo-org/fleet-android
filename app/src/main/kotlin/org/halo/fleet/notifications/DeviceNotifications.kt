package org.halo.fleet.notifications

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.failureMessage
import org.halo.fleet.api.newId
import org.halo.fleet.session.Session
import kotlin.time.Duration.Companion.hours

@Immutable
data class NotificationState(val status: NotificationStatus = NotificationStatus.Off, val busy: Boolean = false)

sealed interface NotificationStatus {
    data object Off : NotificationStatus
    data object On : NotificationStatus

    /** The user refused notifications, which only system settings can undo. */
    data object Blocked : NotificationStatus

    /** No app on the device can deliver push messages. */
    data object NoPushService : NotificationStatus

    data class Failed(val message: String) : NotificationStatus
}

/**
 * Whether Fleet notifies this device when its agents finish: the device's
 * push subscription and its registration with Fleet. Changes run one at a
 * time, in order, and the state is busy until they all have. Use it from
 * the main thread.
 */
class DeviceNotifications(
    context: Context,
    private val transport: PushTransport,
    private val api: FleetApi,
    private val scope: CoroutineScope,
    private val label: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val context = context.applicationContext
    private val preferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val queue = Mutex()
    private var pending = 0
    private var problem: NotificationStatus? = null
    private val mutableState = MutableStateFlow(NotificationState())

    val state: StateFlow<NotificationState> = mutableState.asStateFlow()

    /** Turns notifications on. Ask for the notification permission first. */
    fun turnOn(session: Session) = run(clearProblem = true) { enable(session) }

    fun turnOff(session: Session) = run(clearProblem = true) { disable(session) }

    /** Turns notifications off before signing out, so Fleet stops sending to this device. */
    suspend fun signOut(session: Session) = run(clearProblem = true) { disable(session) }.join()

    /** The user refused the notification permission. */
    fun denied() = run {
        preferences.edit { putBoolean(DENIED, true) }
    }

    /**
     * Brings the subscription in line with the permission and Fleet, as the
     * app returns to the foreground: without either, the device is removed,
     * and with both, it is registered again at most once an hour.
     */
    fun sync(session: Session) = run { resync(session) }

    /** The transport's subscription changed, or ended when [subscription] is null. */
    fun subscriptionChanged(session: Session?, subscription: PushSubscription?) = run {
        if (subscription == null) {
            preferences.edit(commit = true) { putBoolean(ENABLED, false) }
            if (session != null) forget(session)
        } else if (enabled() && session != null) {
            preferences.edit(commit = true) { putLong(SYNCED, 0) }
            register(session, subscription)
        }
    }

    private suspend fun enable(session: Session) {
        if (!permitted()) return
        try {
            when (val registration = transport.register(api.serverKey(session))) {
                PushRegistration.NoService -> problem = NotificationStatus.NoPushService
                is PushRegistration.Failed -> problem = failed(registration.message)
                is PushRegistration.Subscribed -> try {
                    register(session, registration.subscription)
                } catch (e: Exception) {
                    transport.unregister()
                    throw e
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = failed(failureMessage(e))
        }
    }

    private suspend fun disable(session: Session) {
        transport.unregister()
        preferences.edit(commit = true) { putBoolean(ENABLED, false) }
        forget(session)
    }

    private suspend fun resync(session: Session) {
        val server = preferences.getString(SERVER, null)
        if (enabled() && server != null && server != session.server.toString()) {
            // Registered with another Fleet, whose token is gone.
            transport.unregister()
            preferences.edit(commit = true) { putBoolean(ENABLED, false); remove(DEVICE) }
            return
        }
        if (!enabled() || !permitted()) {
            if (enabled()) {
                transport.unregister()
                preferences.edit(commit = true) { putBoolean(ENABLED, false); putBoolean(DENIED, true) }
            }
            forget(session)
            return
        }
        if (now() - preferences.getLong(SYNCED, 0) < SYNC_INTERVAL) return
        when (val registration = transport.register(api.serverKey(session))) {
            is PushRegistration.Subscribed -> register(session, registration.subscription)
            // The distributor was uninstalled.
            PushRegistration.NoService -> disable(session)
            is PushRegistration.Failed -> Log.w(TAG, "Could not renew the push subscription: ${registration.message}")
        }
    }

    /** Registers the device under its lasting ID, made the first time. */
    private suspend fun register(session: Session, subscription: PushSubscription) {
        val id = preferences.getString(DEVICE, null) ?: newId().also { id ->
            preferences.edit(commit = true) { putString(DEVICE, id) }
        }
        api.putDevice(session, id, label, subscription)
        preferences.edit(commit = true) {
            putString(SERVER, session.server.toString())
            putBoolean(ENABLED, true)
            putLong(SYNCED, now())
        }
    }

    /** Removes the device from Fleet, and forgets its ID once Fleet has. */
    private suspend fun forget(session: Session) {
        val id = preferences.getString(DEVICE, null) ?: return
        val server = preferences.getString(SERVER, null)
        if (server == null || server == session.server.toString()) api.deleteDevice(session, id)
        preferences.edit(commit = true) { remove(DEVICE); remove(SERVER) }
    }

    private fun run(clearProblem: Boolean = false, task: suspend () -> Unit): Job {
        if (clearProblem) problem = null
        pending++
        publish()
        return scope.launch {
            try {
                queue.withLock { task() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not update notifications", e)
            } finally {
                pending--
                publish()
            }
        }
    }

    /** Shows the state as it now is, for example after a permission changed in system settings. */
    fun publish() {
        if (permitted() && preferences.getBoolean(DENIED, false)) preferences.edit { remove(DENIED) }
        val status = problem ?: when {
            !permitted() && preferences.getBoolean(DENIED, false) -> NotificationStatus.Blocked
            enabled() -> NotificationStatus.On
            else -> NotificationStatus.Off
        }
        mutableState.value = NotificationState(status, busy = pending > 0)
    }

    private fun enabled() = preferences.getBoolean(ENABLED, false)

    private fun permitted() =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun failed(message: String) = NotificationStatus.Failed("Notifications could not be turned on. $message")

    private companion object {
        const val TAG = "Notifications"
        const val FILE = "notifications"
        const val DEVICE = "device"
        const val SERVER = "server"
        const val ENABLED = "enabled"
        const val SYNCED = "synced"
        const val DENIED = "denied"
        val SYNC_INTERVAL = 1.hours.inWholeMilliseconds
    }
}
