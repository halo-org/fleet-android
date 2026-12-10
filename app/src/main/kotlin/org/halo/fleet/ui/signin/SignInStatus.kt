package org.halo.fleet.ui.signin

import org.halo.fleet.api.SignInCheck
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.TokenProblem

sealed interface SignInStatus {
    data object Editing : SignInStatus
    data object Checking : SignInStatus
    data class Failed(val problem: SignInProblem) : SignInStatus
}

sealed interface SignInProblem {
    data class InvalidAddress(val problem: ServerAddress.Parsed.Invalid) : SignInProblem
    data class InvalidToken(val problem: TokenProblem) : SignInProblem
    data class Refused(val host: String, val check: SignInCheck.Failure) : SignInProblem

    /** [host] could not be reached, and Android was not allowed to reach the local network. */
    data class LocalNetworkDenied(val host: String) : SignInProblem

    /** Fleet stopped accepting the stored token, so the app signed out. */
    data object TokenNoLongerAccepted : SignInProblem
}
