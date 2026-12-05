package org.halo.fleet.ui.roles

import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.WriteOperation
import org.halo.fleet.form.GroupControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.roles.RoleDraft
import org.halo.fleet.roles.RoleDrafts
import org.halo.fleet.roles.roleFields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.IOException

/** What the editor says and keeps as saves and deletes succeed, conflict or go unconfirmed. */
@RunWith(RobolectricTestRunner::class)
class RoleEditorModelTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val role = SampleRole.reviewer
    private val newer = JsonObject(role + ("version" to JsonPrimitive("13")))
    private val writes = mutableListOf<WriteOperation>()
    private val changed = mutableListOf<String>()
    private var write: (WriteOperation) -> ApiResponse = { ApiResponse(null, null) }
    private var reads = mutableListOf<() -> JsonObject>({ role })

    private val drafts by lazy { RoleDrafts(folder.root.resolve("roles.json"), CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined) }

    private fun open(name: String? = "reviewer"): RoleEditorModel {
        val model = RoleEditorModel(
            name,
            read = { ApiResponse((if (reads.size > 1) reads.removeAt(0) else reads[0])(), null) },
            write = {
                writes += it
                write(it)
            },
            drafts = drafts,
            onChanged = { changed += it },
        )
        idle()
        return model
    }

    private val RoleEditorModel.editing get() = (state as PageLoad.Loaded).value

    private fun RoleEditorModel.type(description: String) {
        edit(editing.edit.fields.copy(description = description))
        idle()
    }

    @Test
    fun `saving discards the draft and opens the role`() {
        runBlocking { drafts.put("reviewer", RoleDraft(roleFields(role).copy(description = "Kept from before."), "12")) }
        val model = open()
        assertTrue(model.editing.restored)
        assertEquals("Kept from before.", model.editing.edit.fields.description)

        model.save()
        idle()

        assertEquals(EditorExit.Saved("reviewer"), model.exit)
        assertEquals(listOf("reviewer"), changed)
        assertNull(runBlocking { drafts["reviewer"] })
        assertEquals(JsonPrimitive("Kept from before."), (writes.single().body as JsonObject)["description"])
    }

    @Test
    fun `Discard on a restored draft drops it and loads the role again`() {
        runBlocking { drafts.put("reviewer", RoleDraft(roleFields(role).copy(description = "Kept from before."), "12")) }
        reads = mutableListOf({ role }, { newer })
        val model = open()
        assertTrue(model.editing.restored)

        model.discardRestored()
        idle()

        assertFalse(model.editing.restored)
        assertEquals((role.getValue("description") as JsonPrimitive).content, model.editing.edit.fields.description)
        assertEquals("13", model.editing.edit.version)
        assertNull(runBlocking { drafts["reviewer"] })
    }

    @Test
    fun `each change is kept as a draft, and undoing it drops the draft`() {
        val model = open()
        model.type("Reviews quickly.")
        assertEquals(RoleDraft(model.editing.edit.fields, "12"), runBlocking { drafts["reviewer"] })
        model.type(role.getValue("description").let { (it as JsonPrimitive).content })
        assertNull(runBlocking { drafts["reviewer"] })
    }

    @Test
    fun `a conflict keeps the changes and loads the current version`() {
        reads = mutableListOf({ role }, { newer })
        write = { if (writes.size == 1) throw ApiError(412, "precondition_failed", "Precondition failed") else ApiResponse(null, null) }
        val model = open()
        model.type("Reviews quickly.")

        model.save()
        idle()

        val editing = model.editing
        assertEquals(
            "This role changed while you were editing. Your changes are kept. Save again to replace it, or cancel to keep the current version.",
            editing.message,
        )
        assertFalse(editing.edit.conflict)
        assertEquals("13", editing.edit.version)
        assertEquals("Reviews quickly.", editing.edit.fields.description)
        assertEquals("13", runBlocking { drafts["reviewer"] }?.version)
        model.save()
        idle()
        assertEquals("13", writes.last().version)
        assertEquals(EditorExit.Saved("reviewer"), model.exit)
    }

    @Test
    fun `saving waits for the current version once loading it fails`() {
        reads = mutableListOf({ role }, { throw IOException("offline") }, { newer })
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        val model = open()
        model.type("Reviews quickly.")

        model.save()
        idle()
        assertEquals("Could not load the current role. Your changes are kept. Load it before saving again.", model.editing.message)
        assertTrue(model.editing.edit.conflict)
        model.save()
        idle()
        assertEquals(1, writes.size)

        model.reload()
        idle()
        assertFalse(model.editing.edit.conflict)
        assertEquals("13", model.editing.edit.version)
    }

    @Test
    fun `a role deleted while editing says so`() {
        reads = mutableListOf({ role }, { throw ApiError(404, "role_not_found", "Role not found") })
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        val model = open()
        model.type("Reviews quickly.")

        model.save()
        idle()

        assertEquals("This role was deleted while you were editing.", model.editing.message)
    }

    @Test
    fun `an unconfirmed save says so and is retried as it was`() {
        write = { if (writes.size == 1) throw IOException("Connection lost") else ApiResponse(null, null) }
        val model = open()
        model.type("Reviews quickly.")

        model.save()
        idle()
        assertEquals("Could not confirm the save. Your changes are kept. Retry to confirm it.", model.editing.message)
        assertNotNull(model.editing.edit.operation)
        model.save()
        idle()

        assertEquals(writes[0], writes[1])
        assertEquals(EditorExit.Saved("reviewer"), model.exit)
    }

    @Test
    fun `a taken name asks for another`() {
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        val model = open(name = null)
        val settings = model.editing.settings.form!!.fields.first { it.name == "model" }.control as GroupControl
        (settings.fields.first { it.name == "name" }.control as TextControl).edit("work:model")
        model.settingsChanged()
        model.edit(model.editing.edit.fields.copy(name = "reviewer"))

        model.save()
        idle()

        assertEquals("A role with this name already exists. Choose another name.", model.editing.message)
        assertTrue(writes.single().create)
    }

    @Test
    fun `settings that cannot be read stop the save`() {
        val model = open(name = null)
        model.edit(model.editing.edit.fields.copy(name = "assistant"))

        model.save()
        idle()

        assertEquals("Model: Name: Enter a value.", model.editing.message)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `a changed role asks to delete again in the confirmation`() {
        reads = mutableListOf({ role }, { newer })
        write = { if (writes.size == 1) throw ApiError(412, "precondition_failed", "Precondition failed") else ApiResponse(null, null) }
        val model = open()
        model.confirmDelete()

        model.delete()
        idle()
        assertTrue(model.editing.confirmingDelete)
        assertEquals("This role changed since you opened it. Delete again to delete the current version.", model.editing.deleteMessage)
        model.delete()
        idle()

        assertEquals(listOf("12", "13"), writes.map { it.version })
        assertEquals(EditorExit.Deleted, model.exit)
        assertFalse(model.editing.confirmingDelete)
        assertEquals(listOf("reviewer"), changed)
    }

    @Test
    fun `cancelling discards the draft`() {
        val model = open()
        model.type("Reviews quickly.")

        model.discard()
        idle()

        assertNull(runBlocking { drafts["reviewer"] })
        assertEquals(EditorExit.Discarded, model.exit)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
