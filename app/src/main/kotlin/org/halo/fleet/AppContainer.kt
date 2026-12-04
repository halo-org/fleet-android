package org.halo.fleet

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.halo.fleet.api.AppForeground
import org.halo.fleet.api.DefaultNetwork
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.Session
import org.halo.fleet.session.SessionState
import org.halo.fleet.session.SessionStore
import org.halo.fleet.session.TokenCipher

/** The app's long-lived objects, created once per process. */
class AppContainer(application: Application) {

    private val scope = CoroutineScope(SupervisorJob())

    val sessions = SessionStore(application, TokenCipher())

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

    private var signedIn: SignedInSession? = null

    init {
        scope.launch { sessions.load() }
        // A session's connections and state end with it.
        scope.launch(Dispatchers.Main.immediate) {
            sessions.state.collect { state ->
                if ((state as? SessionState.SignedIn)?.session !== signedIn?.session) {
                    signedIn?.close()
                    signedIn = null
                }
            }
        }
    }

    /** The objects for [session], made on first use. Call it from the main thread. */
    fun signedIn(session: Session): SignedInSession {
        signedIn?.takeIf { it.session === session }?.let { return it }
        signedIn?.close()
        return SignedInSession(session, api, network).also { signedIn = it }
    }
}
