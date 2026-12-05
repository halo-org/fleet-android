package org.halo.fleet.ui.signin

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.SessionState
import org.halo.fleet.session.SessionStore
import org.halo.fleet.session.StandInCipher
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SignInViewModelTest {

    private val sessions = SessionStore(ApplicationProvider.getApplicationContext<Application>(), StandInCipher)
    private val token = "0123456789abcdef0123456789abcdef"

    private val api = FleetApi(
        lazyOf(
            OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                            .body("[]".toResponseBody("application/json".toMediaType()))
                            .build()
                    },
                )
                .build(),
        ),
    )

    private fun awaitState(done: (SessionState) -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done(sessions.state.value)) return
            Thread.sleep(5)
        }
        error("Still ${sessions.state.value}")
    }

    @Test
    fun `an accepted token signs in, and signing out again keeps the address in the form`() {
        runBlocking { sessions.load() }
        val form = SignInViewModel(api, sessions)
        form.server.setTextAndPlaceCursorAtEnd("fleet.example.com/api")
        form.token.setTextAndPlaceCursorAtEnd(token)

        form.signIn()
        awaitState { it is SessionState.SignedIn }
        assertEquals("", form.token.text.toString())

        runBlocking { sessions.clear() }
        val restarted = SignInViewModel(api, SessionStore(ApplicationProvider.getApplicationContext(), StandInCipher).also { runBlocking { it.load() } })
        assertEquals("https://fleet.example.com/api", restarted.server.text.toString())
    }
}
