package org.halo.fleet.ui.signin

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.SignInCheck
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.session.SessionState
import org.halo.fleet.session.SessionStore
import org.halo.fleet.session.tokenProblem

/**
 * The sign-in form's state. It checks the address and token with Fleet
 * before saving them, and shows the saved address and why a session ended
 * after a sign-out. An address that may be on the local network needs
 * Android's permission to reach it, which [needsLocalNetworkAccess]
 * reports. Without it the check still runs, since a VPN reaches such
 * addresses too, and an unreachable server is then put down to it.
 */
class SignInViewModel(
    private val api: FleetApi,
    private val sessions: SessionStore,
    private val needsLocalNetworkAccess: (ServerAddress) -> Boolean,
) : ViewModel() {

    val server = TextFieldState()
    val token = TextFieldState()

    var status: SignInStatus by mutableStateOf(SignInStatus.Editing)
        private set

    init {
        showSignedOut(sessions.state.value)
        viewModelScope.launch {
            snapshotFlow { server.text.toString() to token.text.toString() }
                .drop(1)
                .collect { if (status is SignInStatus.Failed) status = SignInStatus.Editing }
        }
        // The view model outlives a session, so a later sign-out must reach it too.
        viewModelScope.launch { sessions.state.drop(1).collect(::showSignedOut) }
    }

    private fun showSignedOut(state: SessionState) {
        if (state !is SessionState.SignedOut) return
        val address = state.server?.toString()
        if (address != null && server.text.isEmpty()) server.setTextAndPlaceCursorAtEnd(address)
        if (state.tokenRejected) fail(SignInProblem.TokenNoLongerAccepted)
    }

    /** Whether signing in should ask for the local network permission first. */
    fun needsLocalNetworkAccess(): Boolean =
        (ServerAddress.parse(server.text.toString()) as? ServerAddress.Parsed.Valid)?.address?.let(needsLocalNetworkAccess) == true

    fun signIn() {
        if (status == SignInStatus.Checking) return
        val address = when (val parsed = ServerAddress.parse(server.text.toString())) {
            is ServerAddress.Parsed.Valid -> parsed.address
            is ServerAddress.Parsed.Invalid -> return fail(SignInProblem.InvalidAddress(parsed))
        }
        val token = token.text.trim().toString()
        tokenProblem(token)?.let { return fail(SignInProblem.InvalidToken(it)) }

        status = SignInStatus.Checking
        viewModelScope.launch {
            when (val check = api.checkSignIn(address, token)) {
                SignInCheck.Accepted -> {
                    sessions.save(Session(address, token))
                    this@SignInViewModel.token.clearText()
                    status = SignInStatus.Editing
                }
                is SignInCheck.Unreachable if needsLocalNetworkAccess(address) -> fail(SignInProblem.LocalNetworkDenied(address.label))
                is SignInCheck.Failure -> fail(SignInProblem.Refused(address.label, check))
            }
        }
    }

    private fun fail(problem: SignInProblem) {
        status = SignInStatus.Failed(problem)
    }
}
