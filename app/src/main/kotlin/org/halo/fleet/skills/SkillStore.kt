package org.halo.fleet.skills

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.Download
import org.halo.fleet.api.FileWrite
import org.halo.fleet.api.failureMessage

/** A file's bytes and the version of the skill they were read at. */
class FileRead(val bytes: ByteArray, val version: String?)

/**
 * A file to write to a skill at [path], whose bytes [content] gives when
 * its write is prepared. A write whose outcome is unknown stays in
 * [operation], so writing the file again repeats it exactly.
 */
class PendingFile(var path: String, val content: suspend () -> ByteArray) {
    var operation: FileWrite? = null
}

/** Files written before one failed: their paths in [written], and why the next one failed as [cause]. */
class FilesNotWritten(val written: List<String>, override val cause: Exception) : Exception(cause.message, cause)

/**
 * Fleet's skills: reading them, and writing their files one at a time.
 * Fleet does not say the version a write gives a skill, so each write
 * reads the version first.
 */
class SkillStore(
    private val read: suspend (path: String) -> ApiResponse,
    private val download: suspend (path: String) -> Download,
    private val write: suspend (FileWrite) -> ApiResponse,
) {
    private val mutableAvailable = MutableStateFlow(false)

    /** Whether this Fleet stores skills, as [list] last found. */
    val available: StateFlow<Boolean> = mutableAvailable.asStateFlow()

    /** Every skill, or null when this Fleet has none to list. */
    suspend fun list(): List<SkillSummary>? {
        val skills = try {
            json.decodeFromJsonElement(ListSerializer(SkillSummary.serializer()), read("/skills").data!!)
        } catch (e: ApiError) {
            if (e.status != 404) throw e
            null
        }
        mutableAvailable.value = skills != null
        return skills
    }

    suspend fun skill(name: String): Skill = json.decodeFromJsonElement(Skill.serializer(), read(skillPath(name)).data!!)

    suspend fun file(name: String, path: String): FileRead {
        val download = download(filePath(name, path))
        return FileRead(download.bytes, download.etag?.replace("\"", ""))
    }

    /**
     * Writes [files] in turn, reading the skill's version before each. With
     * [create], the first is the `SKILL.md` of a new skill. [onProgress]
     * hears how many are written as each starts.
     *
     * @throws FilesNotWritten when one fails, naming those written before it.
     */
    suspend fun writeFiles(name: String, files: List<PendingFile>, create: Boolean = false, onProgress: (Int) -> Unit = {}) {
        val written = ArrayList<String>()
        try {
            for (file in files) {
                onProgress(written.size)
                val operation = file.operation ?: FileWrite(
                    path = filePath(name, file.path),
                    method = "PUT",
                    content = file.content(),
                    version = if (create && written.isEmpty()) null else skill(name).version,
                    create = create && written.isEmpty(),
                )
                file.operation = operation
                send(file, operation)
                written += file.path
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw FilesNotWritten(written, e)
        }
    }

    /** Adds an empty file at [file]'s path, unless the skill has one there. */
    suspend fun createFile(name: String, file: PendingFile) {
        val operation = file.operation ?: run {
            val path = filePath(name, file.path)
            val skill = skill(name)
            if (skill.files.any { it.path == file.path }) throw SkillProblem("${file.path} already exists in this skill.")
            FileWrite(path, "PUT", ByteArray(0), version = skill.version, create = false)
        }
        file.operation = operation
        send(file, operation)
    }

    /** A deletion of the file at [path], or of the skill when it is null, at [version]. */
    fun deletion(name: String, path: String?, version: String?): FileWrite =
        FileWrite(if (path != null) filePath(name, path) else skillPath(name), "DELETE", null, version, create = false)

    suspend fun send(operation: FileWrite) {
        write(operation)
    }

    private suspend fun send(file: PendingFile, operation: FileWrite) {
        try {
            write(operation)
            file.operation = null
        } catch (e: ApiError) {
            if (e.status < 500) file.operation = null
            throw e
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/**
 * A file being edited as text, saved at the [version] it was read at, or
 * with [create] as the `SKILL.md` of a new skill. A save whose outcome is
 * unknown keeps its request, to retry it exactly. Use it from the main
 * thread.
 */
@Stable
class FileEdit(
    val name: String,
    val path: String,
    var text: String,
    version: String?,
    val create: Boolean,
    private val store: SkillStore,
) {
    var version: String? by mutableStateOf(version)
        private set

    /** The save sent without a known outcome, kept to be repeated exactly. */
    var operation: FileWrite? by mutableStateOf(null)
        private set

    /** The skill changed since the file was read, and its current version must be loaded before saving. */
    var conflict: Boolean by mutableStateOf(false)
        private set

    var saving: Boolean by mutableStateOf(false)

    /** Whether the text must stay as it is: while saving, or while a save's outcome is unknown. */
    val locked: Boolean get() = saving || operation != null

    /**
     * @throws ApiError when Fleet refuses it. A 412 while editing sets [conflict].
     */
    suspend fun save() {
        val operation = operation ?: FileWrite(
            filePath(name, path),
            "PUT",
            text.encodeToByteArray(),
            version = if (create) null else version,
            create = create,
        )
        this.operation = operation
        try {
            store.send(operation)
            this.operation = null
        } catch (e: ApiError) {
            if (e.status < 500) {
                this.operation = null
                conflict = e.status == 412 && !create
            }
            throw e
        }
    }

    /** Moves to the skill's current version, keeping the text. */
    suspend fun refresh() {
        version = store.skill(name).version
        conflict = false
    }
}

/** What to say of a failure in the skill pages: the problem as said, or what went wrong with Fleet. */
fun skillFailure(error: Throwable): String = when (error) {
    is SkillProblem, is ZipProblem -> error.message.orEmpty()
    is FilesNotWritten -> skillFailure(error.cause)
    else -> failureMessage(error)
}
