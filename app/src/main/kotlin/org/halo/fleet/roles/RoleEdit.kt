package org.halo.fleet.roles

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.prepareWrite

/** What is kept of an unsaved edit: the fields, and the version they were editing. */
@Serializable
data class RoleDraft(val fields: RoleFields, val version: String?)

/**
 * An edit of the role Fleet gave as [role], or of a new role when it is
 * null, starting from a [draft] when one was kept. A save or delete whose
 * outcome is unknown keeps its exact request, key and precondition, so that
 * retrying cannot apply it twice. Use it from the main thread.
 */
@Stable
class RoleEdit(
    role: JsonObject?,
    draft: RoleDraft?,
    private val write: suspend (WriteOperation) -> ApiResponse,
    private val read: suspend (path: String) -> ApiResponse,
) {
    /** The role's name, or null for a new role. */
    val name: String? = role?.string("name")

    /** The version a save replaces. A draft keeps the one it was editing. */
    var version: String? by mutableStateOf(if (draft != null) draft.version else role?.string("version"))
        private set

    /** The version a delete removes, which moves on its own after a conflict. */
    var deleteVersion: String? = role?.string("version")
        private set

    val initial: RoleFields = roleFields(role)

    var fields: RoleFields by mutableStateOf(draft?.fields ?: initial)

    /** The save sent without a known outcome, kept to be repeated exactly. */
    var operation: WriteOperation? by mutableStateOf(null)
        private set

    /** The delete sent without a known outcome, kept to be repeated exactly. */
    var deletion: WriteOperation? by mutableStateOf(null)
        private set

    /** Another client changed the role, and the current version must be loaded before saving. */
    var conflict: Boolean by mutableStateOf(false)
        private set

    var saving: Boolean by mutableStateOf(false)
    var deleting: Boolean by mutableStateOf(false)

    /** The key drafts are kept under: the role's name, or empty for a new role. */
    val key: String get() = name.orEmpty()

    /** Whether anything differs from the role as loaded. The fields may reorder its settings. */
    val changed: Boolean
        get() = fields.copy(settings = "") != initial.copy(settings = "") || !sameSettings(fields.settings, initial.settings)

    val draft: RoleDraft get() = RoleDraft(fields, version)

    /** Whether the fields must stay as they are: while saving or deleting, or while a request's outcome is unknown. */
    val locked: Boolean get() = saving || deleting || operation != null || deletion != null

    /**
     * Saves the role and returns its name: creating it only if the name is
     * free, or replacing the version that was edited.
     *
     * @throws RoleEditProblem when the fields cannot be sent.
     * @throws ApiError when Fleet refuses it. A 412 on an update sets [conflict].
     */
    suspend fun save(): String {
        if (conflict) throw RoleEditProblem("Load the current role before saving again.")
        val name = this.name ?: fields.name.trim()
        val operation = operation ?: run {
            if (name.isEmpty()) throw RoleEditProblem("Enter a role name.")
            if (!roleName.matches(name)) throw RoleEditProblem("Role names may contain only ASCII letters, digits, - and _.")
            prepareWrite(
                "/roles/${pathSegment(name)}",
                roleDefinition(fields),
                method = "PUT",
                version = if (this.name != null) version else null,
                create = this.name == null,
            )
        }
        this.operation = operation
        try {
            write(operation)
        } catch (e: ApiError) {
            // Fleet answered, so the request is settled. Anything else may have reached it.
            if (e.status < 500) {
                this.operation = null
                conflict = e.status == 412 && this.name != null
            }
            throw e
        }
        this.operation = null
        return name
    }

    /**
     * Deletes the version that was loaded. When it has changed since, only
     * the delete moves to the current version, and the caller asks again.
     * A role that is already gone counts as deleted.
     */
    suspend fun delete() {
        val path = "/roles/${pathSegment(name!!)}"
        val deletion = deletion ?: prepareWrite(path, null, method = "DELETE", version = deleteVersion)
        this.deletion = deletion
        try {
            write(deletion)
        } catch (e: ApiError) {
            if (e.status >= 500) throw e
            this.deletion = null
            if (e.status != 412) throw e
            val current = try {
                read(path)
            } catch (c: CancellationException) {
                throw c
            } catch (c: Exception) {
                if (c is ApiError && c.status == 404) return
                throw RoleEditProblem("Could not check the current role. Try again.")
            }
            // Only the deletion moves to the current version. The draft still saves against its own.
            deleteVersion = (current.data as? JsonObject)?.string("version")
            throw e
        }
        this.deletion = null
    }

    /** Loads the current version to save over, keeping the fields as they are. */
    suspend fun refresh(): JsonObject {
        val role = read("/roles/${pathSegment(name!!)}").data as JsonObject
        version = role.string("version")
        conflict = false
        return role
    }

    private companion object {
        val roleName = Regex("[\\w-]+")
    }
}
