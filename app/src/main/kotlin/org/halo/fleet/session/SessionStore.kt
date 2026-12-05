package org.halo.fleet.session

import android.content.Context
import android.util.Base64
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException

/**
 * Keeps the signed-in session in app-private preferences. The server address
 * is stored as text and the token only as Keystore ciphertext.
 */
class SessionStore(private val context: Context, private val cipher: TokenCipher) {

    private val mutableState = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    private val preferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
    private val writing = Mutex()

    suspend fun load() = withContext(Dispatchers.IO) {
        mutableState.value = read()?.let(SessionState::SignedIn) ?: SessionState.SignedOut(server())
    }

    suspend fun save(session: Session) = write {
        val token = cipher.encrypt(session.token.encodeToByteArray())
        preferences.edit(commit = true) {
            putString(SERVER, session.server.toString())
            putString(TOKEN, Base64.encodeToString(token, Base64.NO_WRAP))
        }
        mutableState.value = SessionState.SignedIn(session)
    }

    /** Signs out, forgetting the token. The address stays for the sign-in form. */
    suspend fun clear() = write {
        preferences.edit(commit = true) { remove(TOKEN) }
        mutableState.value = SessionState.SignedOut(server())
    }

    /**
     * Signs out because Fleet no longer accepts the session's token. The
     * address stays for the sign-in form. A session that has already been
     * replaced is left alone, since a late answer to its requests says
     * nothing about the current token.
     */
    suspend fun reject(session: Session) = write {
        if ((mutableState.value as? SessionState.SignedIn)?.session !== session) return@write
        preferences.edit(commit = true) { remove(TOKEN) }
        mutableState.value = SessionState.SignedOut(session.server, tokenRejected = true)
    }

    private suspend fun write(block: () -> Unit) = withContext(Dispatchers.IO + NonCancellable) {
        writing.withLock { block() }
    }

    private fun server(): ServerAddress? =
        (preferences.getString(SERVER, null)?.let(ServerAddress::parse) as? ServerAddress.Parsed.Valid)?.address

    private fun read(): Session? {
        val server = server()
        val token = preferences.getString(TOKEN, null)
        if (server == null || token == null) return null
        return try {
            val plaintext = cipher.decrypt(Base64.decode(token, Base64.NO_WRAP))
            Session(server, plaintext.decodeToString())
        } catch (_: GeneralSecurityException) {
            // The key is gone, for example after the app's data was restored
            // elsewhere. The token cannot be recovered, so sign in again.
            preferences.edit(commit = true) { clear() }
            null
        } catch (_: IllegalArgumentException) {
            preferences.edit(commit = true) { clear() }
            null
        }
    }

    private companion object {
        const val FILE = "session"
        const val SERVER = "server"
        const val TOKEN = "token"
    }
}
