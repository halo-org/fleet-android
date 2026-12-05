package org.halo.fleet.ui.newagent

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.form.FieldDefinition
import org.halo.fleet.form.FieldForm
import org.halo.fleet.form.FormRead
import org.halo.fleet.sync.RoleList
import org.halo.fleet.sync.RoleSummary
import org.halo.fleet.sync.Roles

/** What the new-agent page shows. */
@Immutable
sealed interface NewAgentPage {
    data object Loading : NewAgentPage

    data object Failed : NewAgentPage

    data object NoRoles : NewAgentPage

    /** The [role] chosen from those [offered], with its parameter [form]. */
    data class Ready(val role: RoleSummary, val offered: List<RoleSummary>, val form: FieldForm) : NewAgentPage
}

/** What `POST /agents` needs from the new-agent page, or why it cannot have it yet. */
sealed interface NewAgentInput {
    data class Ready(val role: String, val parameters: JsonObject) : NewAgentInput

    /** No role is chosen. Choosing one comes first. */
    data object NoRole : NewAgentInput

    /** A parameter cannot be read. The options open with its row showing the problem, and it takes focus. */
    data class Invalid(val message: String) : NewAgentInput
}

/**
 * The role and parameter values for a new agent. Each role keeps its own form
 * for as long as the view model lives, so switching roles and back keeps what
 * was entered, until the role's parameters change.
 */
class NewAgentViewModel(private val roles: Roles, private val lastRole: LastRole) : ViewModel() {

    val roleList: StateFlow<RoleList> = roles.list

    private var chosen by mutableStateOf<String?>(null)
    private var remembered by mutableStateOf<String?>(null)
    private var rememberedRead by mutableStateOf(false)
    private val forms = HashMap<String, FieldForm>()
    private val formParameters = HashMap<String, JsonObject>()
    private val restored = HashMap<String, JsonObject>()

    /** Whether the role's options are open. A send that an option stops opens them, to show why. */
    var optionsOpen by mutableStateOf(false)
        private set

    init {
        viewModelScope.launch {
            remembered = lastRole.read()
            rememberedRead = true
        }
    }

    /** The page for [list], read from snapshot state so that a composable follows it. */
    fun page(list: RoleList): NewAgentPage = when (list) {
        RoleList.Loading -> NewAgentPage.Loading
        RoleList.Failed -> NewAgentPage.Failed
        is RoleList.Loaded -> when {
            !rememberedRead -> NewAgentPage.Loading
            else -> selectedRole(list.offered, chosen, remembered)
                ?.let { NewAgentPage.Ready(it, list.offered, form(it)) }
                ?: NewAgentPage.NoRoles
        }
    }

    fun choose(role: String) {
        chosen = role
    }

    fun showOptions(open: Boolean) {
        optionsOpen = open
    }

    /** Tries reading the roles again after a failure. */
    fun retry() {
        viewModelScope.launch { roles.load() }
    }

    /**
     * The role and parameters to create an agent with. A parameter that
     * cannot be read opens the options, where it shows its problem and takes
     * focus.
     */
    fun newAgent(): NewAgentInput = when (val page = page(roles.list.value)) {
        is NewAgentPage.Ready -> when (val read = page.form.read()) {
            is FormRead.Values -> NewAgentInput.Ready(page.role.name, read.values)
            is FormRead.Problem -> {
                optionsOpen = true
                NewAgentInput.Invalid(read.message)
            }
        }
        else -> NewAgentInput.NoRole
    }

    /** Chooses [role] with the [parameters] of an earlier send, as **Restore** puts them back. */
    fun restore(role: String, parameters: JsonObject) {
        forms.remove(role)
        restored[role] = parameters
        chosen = role
    }

    /** Reads the roles again after [role] was saved or deleted, and draws its form again when next chosen. */
    fun roleChanged(role: String) {
        forms.remove(role)
        formParameters.remove(role)
        viewModelScope.launch { roles.refresh() }
    }

    /** Remembers the role an agent was created with, to start with it next time. */
    fun created(role: String) {
        remembered = role
        viewModelScope.launch { lastRole.save(role) }
    }

    private fun form(role: RoleSummary): FieldForm {
        val form = forms[role.name]
        if (form != null && formParameters[role.name] == role.parameters) return form
        val saved = restored.remove(role.name) ?: JsonObject(emptyMap())
        return FieldForm(role.parameters.map { (name, definition) -> FieldDefinition.fromJson(name, definition) }, saved).also {
            forms[role.name] = it
            formParameters[role.name] = role.parameters
        }
    }
}

/**
 * The role a new agent starts with: the one [chosen] on the page, else the
 * [remembered] one from the last agent created, else the first offered.
 */
fun selectedRole(offered: List<RoleSummary>, chosen: String?, remembered: String?): RoleSummary? =
    offered.find { it.name == chosen } ?: offered.find { it.name == remembered } ?: offered.firstOrNull()

/** The role of the last agent created, kept for each server. */
class LastRole(context: Context, private val server: String) {
    private val preferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    suspend fun read(): String? = withContext(Dispatchers.IO) { preferences.getString(server, null) }

    suspend fun save(role: String) = withContext(Dispatchers.IO + NonCancellable) {
        preferences.edit { putString(server, role) }
    }

    private companion object {
        const val FILE = "last_role"
    }
}
