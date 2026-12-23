package org.halo.fleet.ui.roles

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.api.failureMessage
import org.halo.fleet.providers.listWorkspaces
import org.halo.fleet.roles.RoleDrafts
import org.halo.fleet.roles.RoleEdit
import org.halo.fleet.roles.RoleEditProblem
import org.halo.fleet.roles.RoleFields
import org.halo.fleet.roles.RoleSettings
import org.halo.fleet.roles.pathSegment
import org.halo.fleet.roles.string

/** An open edit, with what the editor says of it. */
@Stable
class RoleEditing(val role: JsonObject?, val edit: RoleEdit, val settings: RoleSettings, val restored: Boolean) {
    /** The role's title, or its name, for the editor's own title. */
    val title: String? = role?.let { it.string("title")?.ifEmpty { null } ?: it.string("name") }

    /** What the last save, reload or delete came to, when there is something to say. */
    var message: String? by mutableStateOf(null)
        internal set

    var confirmingDelete: Boolean by mutableStateOf(false)
        internal set

    /** What the last delete came to, said in the confirmation while it is open. */
    var deleteMessage: String? by mutableStateOf(null)
        internal set
}

/** How the editor closed. */
sealed interface EditorExit {
    data class Saved(val name: String) : EditorExit

    data object Deleted : EditorExit

    data object Discarded : EditorExit
}

/**
 * The editor of the role [name], or of a new role when it is null. Every
 * change is kept as a draft until it is saved or discarded. [onChanged]
 * hears of each role saved or deleted, to refresh what shows roles.
 */
class RoleEditorModel(
    private val name: String?,
    private val read: suspend (path: String) -> ApiResponse,
    private val write: suspend (WriteOperation) -> ApiResponse,
    private val drafts: RoleDrafts,
    private val onChanged: (name: String) -> Unit,
) : ViewModel() {
    private val loader = PageLoader(viewModelScope, { roleLoadError(name, it) }) {
        val role = name?.let { read("/roles/${pathSegment(it)}").data as JsonObject }
        val draft = drafts[name.orEmpty()]
        val edit = RoleEdit(role, draft, write, read)
        RoleEditing(role, edit, RoleSettings(edit.fields.settings) { listWorkspaces { read(it.path) } }, restored = draft != null)
    }

    val state: PageLoad<RoleEditing> get() = loader.state

    /** Set once the editor is done, for the screen to leave it. */
    var exit: EditorExit? by mutableStateOf(null)
        private set

    private val editing: RoleEditing? get() = (state as? PageLoad.Loaded)?.value

    init {
        loader.load()
    }

    fun retry() = loader.load()

    /** Takes the plain fields as typed. */
    fun edit(fields: RoleFields) {
        val edit = editing?.edit ?: return
        if (edit.locked) return
        edit.fields = fields.copy(settings = edit.fields.settings)
        keepDraft()
    }

    /** Takes the settings as the fields or the JSON now hold them. */
    fun settingsChanged() {
        val editing = editing ?: return
        val edit = editing.edit
        edit.fields = edit.fields.copy(settings = editing.settings.keep(edit.fields.settings))
        keepDraft()
    }

    /** Shows the settings as fields, or as JSON when [fields] is false, if they can be shown that way. */
    fun showFields(fields: Boolean) {
        val editing = editing ?: return
        val edit = editing.edit
        edit.fields = edit.fields.copy(settings = editing.settings.show(fields, edit.fields.settings))
        keepDraft()
    }

    fun save() {
        val editing = editing ?: return
        val edit = editing.edit
        if (edit.saving || edit.conflict) return
        try {
            edit.fields = edit.fields.copy(settings = editing.settings.check(edit.fields.settings))
        } catch (problem: RoleEditProblem) {
            editing.message = problem.message
            return
        }
        edit.saving = true
        editing.message = null
        viewModelScope.launch {
            val message = try {
                val saved = edit.save()
                drafts.remove(edit.key)
                onChanged(saved)
                exit = EditorExit.Saved(saved)
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when {
                    e is ApiError && e.status == 412 && edit.conflict -> {
                        edit.saving = false
                        loadCurrent()
                        return@launch
                    }
                    e is ApiError && e.status == 412 -> "A role with this name already exists. Choose another name."
                    edit.operation != null -> "Could not confirm the save. Your changes are kept. Retry to confirm it."
                    else -> problemMessage(e)
                }
            } finally {
                edit.saving = false
            }
            editing.message = message
        }
    }

    /** **Load current version**, after another client changed the role. */
    fun reload() {
        viewModelScope.launch { loadCurrent() }
    }

    private suspend fun loadCurrent() {
        val editing = editing ?: return
        val edit = editing.edit
        edit.saving = true
        val message = try {
            edit.refresh()
            keepDraft()
            "This role changed while you were editing. Your changes are kept. Save again to replace it, or cancel to keep the current version."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiError && e.status == 404) {
                "This role was deleted while you were editing."
            } else {
                "Could not load the current role. Your changes are kept. Load it before saving again."
            }
        } finally {
            edit.saving = false
        }
        editing.message = message
    }

    fun confirmDelete() {
        val editing = editing ?: return
        editing.deleteMessage = null
        editing.confirmingDelete = true
    }

    /** Closes the confirmation, unless the delete is under way. */
    fun dismissDelete() {
        val editing = editing ?: return
        if (!editing.edit.deleting) editing.confirmingDelete = false
    }

    fun delete() {
        val editing = editing ?: return
        val edit = editing.edit
        if (edit.deleting) return
        edit.deleting = true
        editing.deleteMessage = null
        viewModelScope.launch {
            val draft = drafts[edit.key]
            val message = try {
                edit.delete()
                // A draft written while deleting belongs to someone's later edit.
                if (drafts[edit.key] == draft) drafts.remove(edit.key)
                onChanged(edit.name!!)
                editing.confirmingDelete = false
                exit = EditorExit.Deleted
                return@launch
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                when {
                    e is ApiError && e.status == 412 -> "This role changed since you opened it. Delete again to delete the current version."
                    edit.deletion != null -> "Could not confirm the deletion. Retry to confirm it."
                    else -> problemMessage(e)
                }
            } finally {
                edit.deleting = false
            }
            if (editing.confirmingDelete) editing.deleteMessage = message else editing.message = message
        }
    }

    /** **Discard** after a draft was restored: the role as Fleet has it. */
    fun discardRestored() {
        val edit = editing?.edit ?: return
        viewModelScope.launch {
            drafts.remove(edit.key)
            loader.load()
        }
    }

    /** Cancels the edit, discarding its draft. */
    fun discard() {
        val edit = editing?.edit
        viewModelScope.launch {
            if (edit != null) drafts.remove(edit.key)
            exit = EditorExit.Discarded
        }
    }

    private fun keepDraft() {
        val edit = editing?.edit ?: return
        val draft = edit.draft
        val changed = edit.changed
        viewModelScope.launch { if (changed) drafts.put(edit.key, draft) else drafts.remove(edit.key) }
    }

    private fun problemMessage(e: Exception): String = if (e is RoleEditProblem) e.message.orEmpty() else failureMessage(e)
}
