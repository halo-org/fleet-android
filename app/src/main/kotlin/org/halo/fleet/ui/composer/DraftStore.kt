package org.halo.fleet.ui.composer

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.isBlobId
import org.halo.fleet.session.ServerAddress
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.nio.file.StandardCopyOption

/** An uploaded attachment kept with a draft: a reference to Fleet's copy, never its bytes. */
@Serializable
data class AttachmentRef(
    @SerialName("blob_id") val blobId: String,
    val name: String?,
    val size: Long,
    @SerialName("media_type") val mediaType: String? = null,
)

/** What a send carried, to tell a retry of it from a different message. */
@Serializable
data class SendFingerprint(
    /** The agent messaged, or null for a new agent. */
    val agent: String?,
    val text: String,
    val images: List<AttachmentRef>,
    val mode: String,
    val role: String? = null,
    val parameters: JsonObject? = null,
)

/**
 * A send that has not been confirmed: Fleet may or may not have it. Repeating
 * [operation] exactly, with its IDs and idempotency key, cannot duplicate it.
 */
@Serializable
data class UnconfirmedSend(
    val fingerprint: SendFingerprint,
    /** The agent written to, or created. */
    @SerialName("agent_id") val agentId: String,
    val operation: WriteOperation,
)

/** Drafts by key (an agent ID, or [NEW_AGENT]), and the unconfirmed send. */
@Serializable
data class SavedDrafts(
    val texts: Map<String, String> = emptyMap(),
    val images: Map<String, List<AttachmentRef>> = emptyMap(),
    val unconfirmed: UnconfirmedSend? = null,
)

/**
 * The file in [directory] that keeps the drafts written for [server]. Drafts
 * belong to their server rather than to a sign-in, so signing out leaves
 * them, and signing in to the same server again finds them.
 */
fun draftFile(directory: File, server: ServerAddress): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(server.toString().encodeToByteArray())
    return File(directory, digest.take(16).joinToString("") { "%02x".format(it) } + ".json")
}

/** The draft key of the new-agent page. Agent IDs are digits, so it cannot clash. */
const val NEW_AGENT = "new"

/**
 * Keeps [SavedDrafts] in [file], in app-private storage. Writes happen in
 * order off the main thread, and a newer state replaces one not yet
 * written. Each file is replaced whole, so a crash leaves the old or the
 * new state and never a mix.
 */
class DraftStore(
    private val file: File,
    scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val pending = MutableStateFlow(Versioned(0, SavedDrafts()))
    private val written = MutableStateFlow(0L)
    private var version = 0L

    init {
        scope.launch(io) {
            pending.collect { state ->
                if (state.version == 0L) return@collect
                write(state.drafts)
                written.value = state.version
            }
        }
    }

    /** Reads what was saved, or nothing when there is no file or it cannot be read. */
    suspend fun read(): SavedDrafts = withContext(io) {
        try {
            if (!file.exists()) return@withContext SavedDrafts()
            sanitized(json.decodeFromString(SavedDrafts.serializer(), file.readText()))
        } catch (_: IOException) {
            SavedDrafts()
        } catch (_: SerializationException) {
            SavedDrafts()
        } catch (_: IllegalArgumentException) {
            SavedDrafts()
        }
    }

    /** Saves [drafts] soon. Call it from one thread. */
    fun save(drafts: SavedDrafts) {
        version++
        pending.value = Versioned(version, drafts)
    }

    /** Saves [drafts] and returns once they, or a newer state, are in storage. */
    suspend fun saveNow(drafts: SavedDrafts) {
        save(drafts)
        val target = version
        written.first { it >= target }
    }

    private fun write(drafts: SavedDrafts) {
        try {
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, "${file.name}.tmp")
            temporary.writeText(json.encodeToString(SavedDrafts.serializer(), drafts))
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            // Storage may be full or gone. Drafts stay in memory for this session.
        }
    }

    /** Drops what a damaged or tampered file could not be trusted to hold, such as file references that are not blob IDs. */
    private fun sanitized(drafts: SavedDrafts) = drafts.copy(
        images = drafts.images.mapValues { (_, images) -> images.filter { isBlobId(it.blobId) } }.filterValues { it.isNotEmpty() },
    )

    private class Versioned(val version: Long, val drafts: SavedDrafts)

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
