package org.halo.fleet

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.halo.fleet.api.AppForeground
import org.halo.fleet.api.DefaultNetwork
import org.halo.fleet.api.FleetApi
import org.halo.fleet.notifications.AgentNotifications
import org.halo.fleet.notifications.AgentReplies
import org.halo.fleet.notifications.DeviceNotifications
import org.halo.fleet.notifications.PushKeyStore
import org.halo.fleet.notifications.UnifiedPush
import org.halo.fleet.notifications.deviceLabel
import org.halo.fleet.ui.Shortcut
import org.halo.fleet.ui.openWebPage
import org.halo.fleet.ui.composer.draftFile
import org.halo.fleet.session.Session
import org.halo.fleet.session.SessionState
import org.halo.fleet.session.SessionStore
import org.halo.fleet.session.KeystoreTokenCipher
import org.halo.fleet.shortcuts.AgentShortcuts
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** Content shared to the app: to the [agent] whose shortcut it was shared to, or else for a new agent. */
data class Shared(val agent: String?, val text: String?, val images: List<Uri>)

/** The app's long-lived objects, created once per process. */
class AppContainer(private val application: Application) {

    private val scope = CoroutineScope(SupervisorJob())

    val sessions = SessionStore(application, KeystoreTokenCipher())

    val network = DefaultNetwork(application, scope)

    val foreground = AppForeground(application)

    val api = FleetApi(
        lazy {
            // Fleet's API answers where it is asked. A redirect usually means
            // the address is wrong, and following it could drop the token.
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        },
        onTokenRejected = sessions::reject,
        // A stream may have died unnoticed on the old network or while the
        // app was in the background, so both start a fresh connection.
        reconnects = merge(network.regained, foreground.returns),
    )

    /** Shortcuts to the agents waiting for the user. */
    val agentShortcuts = AgentShortcuts(application)

    /** Shows Fleet's notifications. */
    val notifications = AgentNotifications(application, agentShortcuts)

    /** Sends replies written in notifications. */
    val replies = AgentReplies(sessions, api, notifications)

    val unifiedPush: UnifiedPush = UnifiedPush(
        application,
        PushKeyStore(application),
        onMessage = { message -> notifications.receive(message, server = signedInServer()) },
        onChanged = { subscription ->
            scope.launch(Dispatchers.Main) { device.subscriptionChanged(currentSession(), subscription) }
        },
    )

    /** Whether Fleet notifies this device, through the one push transport the app has. */
    val device = DeviceNotifications(
        application,
        transport = unifiedPush,
        api = api,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        label = deviceLabel(Build.MODEL),
    )

    /** An agent to open, such as one whose notification was tapped. */
    val openAgent = MutableStateFlow<String?>(null)

    /** Whether to open the new-agent page, as the launcher's **New agent** shortcut asks. */
    val openNewAgent = MutableStateFlow(false)

    /** Keyboard shortcuts pressed, for the signed-in app to act on. */
    val shortcuts = MutableSharedFlow<Shortcut>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val mutableSigningOut = MutableStateFlow(false)

    /** Whether sign-out is turning off notifications before forgetting the token. */
    val signingOut: StateFlow<Boolean> = mutableSigningOut.asStateFlow()

    private var signedIn: SignedInSession? = null

    /** Content shared to the app, in order, waiting for drafts to take it. */
    val shared = MutableStateFlow<List<Shared>>(emptyList())

    /** Text shared to the app, such as the address a sign-in page finished on, waiting for its sign-in. */
    val sharedText = MutableStateFlow<String?>(null)

    // Changes to the share target are made one at a time, in order.
    private val packageChanges = Dispatchers.IO.limitedParallelism(1)

    init {
        scope.launch { sessions.load() }
        // No sign-in survives the process, so none waits for an address.
        acceptSignInAddresses(false)
        // A session's connections and state end with it.
        scope.launch(Dispatchers.Main.immediate) {
            sessions.state.collect { state ->
                if ((state as? SessionState.SignedIn)?.session !== signedIn?.session) {
                    signedIn?.close()
                    signedIn = null
                }
                // Another server's agents may come next.
                if (state is SessionState.SignedOut) {
                    notifications.dismissAll()
                    launch(Dispatchers.IO) { agentShortcuts.clear() }
                }
            }
        }
    }

    /** The objects for [session], made on first use. Call it from the main thread. */
    fun signedIn(session: Session): SignedInSession {
        signedIn?.takeIf { it.session === session }?.let { return it }
        signedIn?.close()
        val drafts = draftFile(File(application.filesDir, "drafts"), session.server)
        return SignedInSession(
            session,
            api,
            network,
            drafts,
            notifications,
            agentShortcuts,
            device,
            openWebPage = application::openWebPage,
            acceptSignInAddresses = ::acceptSignInAddresses,
        ).also { signedIn = it }
    }

    /**
     * Signs out: notifications for this device are turned off first, so
     * Fleet stops sending to it, and signing out goes on if that fails.
     */
    fun signOut(session: Session) {
        if (mutableSigningOut.value) return
        mutableSigningOut.value = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                withTimeoutOrNull(SIGN_OUT_TIMEOUT) { device.signOut(session) }
                sessions.clear()
            } finally {
                mutableSigningOut.value = false
            }
        }
    }

    /**
     * Offers Fleet in the share sheet for text, so that a browser can share
     * the address a sign-in page finished on, only while a sign-in waits for
     * one.
     */
    private fun acceptSignInAddresses(accept: Boolean) {
        val target = ComponentName(application.packageName, "org.halo.fleet.SignInAddress")
        val state = if (accept) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        scope.launch(packageChanges) {
            application.packageManager.setComponentEnabledSetting(target, state, PackageManager.DONT_KILL_APP)
        }
    }

    private fun currentSession(): Session? = (sessions.state.value as? SessionState.SignedIn)?.session

    /** The address of the server signed in to, once the stored session is read. */
    private suspend fun signedInServer(): String? =
        (sessions.state.first { it != SessionState.Loading } as? SessionState.SignedIn)?.session?.server?.toString()

    private companion object {
        val SIGN_OUT_TIMEOUT = 10.seconds
    }
}
