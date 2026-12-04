package org.halo.fleet.session

/** A Fleet server and the admin token that every request carries. */
class Session(val server: ServerAddress, val token: String) {
    override fun toString() = "Session($server)"
}

sealed interface SessionState {
    data object Loading : SessionState

    /**
     * No token is stored. [server] is the last address used, to fill in the
     * sign-in form, and [tokenRejected] says Fleet stopped accepting the token.
     */
    data class SignedOut(val server: ServerAddress? = null, val tokenRejected: Boolean = false) : SessionState

    data class SignedIn(val session: Session) : SessionState
}
