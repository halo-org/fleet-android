package org.halo.fleet.roles

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Unsaved role edits by role name, or by the empty name for a new role,
 * kept in [file] in app-private storage until they are saved or discarded.
 * The file is read once, and written whole off the main thread, a newer
 * state replacing one not yet written. Use it from the main thread.
 */
class RoleDrafts(private val file: File, scope: CoroutineScope, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val pending = MutableStateFlow<Map<String, RoleDraft>?>(null)
    private val loaded = scope.async(io, start = CoroutineStart.LAZY) { read().toMutableMap() }

    init {
        scope.launch(io) { pending.filterNotNull().collect(::write) }
    }

    suspend operator fun get(key: String): RoleDraft? = loaded.await()[key]

    suspend fun put(key: String, draft: RoleDraft) = change { it[key] = draft }

    suspend fun remove(key: String) = change { it.remove(key) }

    private suspend fun change(edit: (MutableMap<String, RoleDraft>) -> Unit) {
        val drafts = loaded.await()
        edit(drafts)
        pending.value = drafts.toMap()
    }

    private fun read(): Map<String, RoleDraft> = try {
        if (file.exists()) json.decodeFromString(serializer, file.readText()) else emptyMap()
    } catch (_: IOException) {
        emptyMap()
    } catch (_: SerializationException) {
        emptyMap()
    } catch (_: IllegalArgumentException) {
        emptyMap()
    }

    private fun write(drafts: Map<String, RoleDraft>) {
        try {
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, "${file.name}.tmp")
            temporary.writeText(json.encodeToString(serializer, drafts))
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            // Storage may be full or gone. Drafts stay in memory for this session.
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val serializer = MapSerializer(String.serializer(), RoleDraft.serializer())
    }
}
