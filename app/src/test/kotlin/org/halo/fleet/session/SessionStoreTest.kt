package org.halo.fleet.session

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.halo.fleet.ui.composer.DraftStore
import org.halo.fleet.ui.composer.NEW_AGENT
import org.halo.fleet.ui.composer.SavedDrafts
import org.halo.fleet.ui.composer.draftFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SessionStoreTest {

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val server = (ServerAddress.parse("https://fleet.example.com/api") as ServerAddress.Parsed.Valid).address
    private val token = "0123456789abcdef0123456789abcdef"

    private fun store() = SessionStore(application, StandInCipher)

    @Test
    fun `the session survives a new process, and signing out keeps only the address`() = runTest {
        store().save(Session(server, token))

        val restarted = store().apply { load() }
        val session = (restarted.state.value as SessionState.SignedIn).session
        assertEquals(listOf(server, token), listOf(session.server, session.token))

        restarted.clear()
        assertEquals(SessionState.SignedOut(server), restarted.state.value)
        assertEquals(SessionState.SignedOut(server), store().apply { load() }.state.value)
    }

    @Test
    fun `drafts belong to their server and stay through signing out`() = runTest {
        val directory = File(application.filesDir, "drafts")
        val other = (ServerAddress.parse("http://192.168.1.20:1337") as ServerAddress.Parsed.Valid).address
        assertEquals(draftFile(directory, server), draftFile(directory, server))
        assertNotEquals(draftFile(directory, server), draftFile(directory, other))

        val drafts = SavedDrafts(texts = mapOf(NEW_AGENT to "Plan a trip"))
        DraftStore(draftFile(directory, server), backgroundScope).saveNow(drafts)
        store().apply { save(Session(server, token)) }.clear()

        assertTrue(draftFile(directory, server).exists())
        assertEquals(drafts, DraftStore(draftFile(directory, server), backgroundScope).read())
    }
}
