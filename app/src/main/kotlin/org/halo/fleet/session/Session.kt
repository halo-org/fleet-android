package org.halo.fleet.session

/** A Fleet server and the admin token that every request carries. */
class Session(val server: ServerAddress, val token: String) {
    override fun toString() = "Session($server)"
}

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class SignedIn(val session: Session) : SessionState
}
