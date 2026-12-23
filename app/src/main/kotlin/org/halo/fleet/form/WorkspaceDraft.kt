package org.halo.fleet.form

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.halo.fleet.providers.WorkspaceOption
import org.halo.fleet.roles.settingsSchema
import org.halo.fleet.roles.string

/** Holds even incomplete workspace edits across activity recreation. */
@Stable
class WorkspaceDraft {
    var name by mutableStateOf<String?>(null)
        private set
    var form by mutableStateOf<FieldForm?>(null)
        private set

    fun start(option: WorkspaceOption?, saved: JsonObject?, role: Boolean) {
        name = option?.name
        form = workspaceForm(option, saved, role)
    }

    fun close() {
        form = null
        name = null
    }
}

/** The same backend fields for both owners. Only a role may supply a shared ID. */
internal fun workspaceForm(option: WorkspaceOption?, saved: JsonObject?, role: Boolean): FieldForm {
    val workspace = (settingsSchema["properties"] as JsonObject)["workspace"] as JsonObject
    val fields = workspace["properties"] as JsonObject
    val schema = option?.extensions?.get("fleet.schema") as? JsonObject
    val definitions = buildList {
        if (option == null) add(FieldDefinition("name", fields["name"] as JsonObject, required = true))
        if (role) add(FieldDefinition("id", fields["id"] as JsonObject))
        val backend = schema?.takeIf { it.string("type") == "object" }
        val config = when {
            backend == null -> fields["config"] as JsonObject
            role -> JsonObject(backend - "required")
            else -> backend
        }
        add(FieldDefinition("config", config, title = "Configuration", required = !(config["required"] as? JsonArray).isNullOrEmpty()))
    }
    return FieldForm(definitions, saved ?: JsonObject(emptyMap()))
}
