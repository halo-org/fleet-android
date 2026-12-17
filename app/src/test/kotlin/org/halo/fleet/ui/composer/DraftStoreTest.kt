package org.halo.fleet.ui.composer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.prepareWrite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DraftStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file: File get() = File(folder.root, "drafts/server.json")

    @Test
    fun `drafts, image references and the unconfirmed send survive a new process`() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val unconfirmed = UnconfirmedSend(
            SendFingerprint("7", "Hello", emptyList(), "steer"),
            "7",
            prepareWrite("/agents/7/messages", JsonObject(emptyMap())),
        )
        val saved = SavedDrafts(
            texts = mapOf("7" to "Hello", NEW_AGENT to "Plan a trip"),
            images = mapOf("7" to listOf(AttachmentRef("42", "cat.png", 1234))),
            unconfirmed = unconfirmed,
        )
        DraftStore(file, backgroundScope, io).saveNow(saved)

        assertEquals(saved, DraftStore(file, backgroundScope, io).read())
    }

    @Test
    fun `only the latest state is written, and saving waits for it`() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val store = DraftStore(file, backgroundScope, io)
        runCurrent()
        store.save(SavedDrafts(texts = mapOf("7" to "H")))
        store.save(SavedDrafts(texts = mapOf("7" to "He")))
        store.saveNow(SavedDrafts(texts = mapOf("7" to "Hey")))

        assertEquals(mapOf("7" to "Hey"), store.read().texts)
        assertFalse(File(file.parentFile, "server.json.tmp").exists())
    }

    @Test
    fun `a missing or damaged file reads as no drafts, and image references must be blob IDs`() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val store = DraftStore(file, backgroundScope, io)
        assertEquals(SavedDrafts(), store.read())

        file.parentFile!!.mkdirs()
        file.writeText("{not json")
        assertEquals(SavedDrafts(), store.read())

        file.writeText("""{"images":{"7":[{"blob_id":"https://example.com/x.png","name":"x","size":1},{"blob_id":"5","name":"y","size":2}]}}""")
        assertEquals(mapOf("7" to listOf(AttachmentRef("5", "y", 2))), store.read().images)
    }
}
