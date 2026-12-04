package org.halo.fleet

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.SessionStore
import org.halo.fleet.session.TokenCipher

/** The app's long-lived objects, created once per process. */
class AppContainer(context: Context) {

    private val scope = CoroutineScope(SupervisorJob())

    val api = FleetApi(
        lazy {
            // Fleet's API answers where it is asked. A redirect usually means
            // the address is wrong, and following it could drop the token.
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        },
    )

    val sessions = SessionStore(context, TokenCipher())

    init {
        scope.launch { sessions.load() }
    }
}
