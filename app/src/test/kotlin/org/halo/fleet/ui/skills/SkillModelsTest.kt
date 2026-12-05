package org.halo.fleet.ui.skills

import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.ApiResponse
import org.halo.fleet.api.Download
import org.halo.fleet.api.FileWrite
import org.halo.fleet.skills.SkillStore
import androidx.navigation3.runtime.NavBackStack
import org.halo.fleet.ui.Destination
import org.halo.fleet.ui.roles.PageLoad
import org.halo.fleet.ui.roles.closeEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What the skill pages say and keep as imports, uploads, saves and deletes succeed, fail or go unconfirmed. */
@RunWith(RobolectricTestRunner::class)
class SkillModelsTest {

    private var version = 1
    private var files = """[{"path": "SKILL.md", "size": 30}]"""
    private val writes = mutableListOf<FileWrite>()
    private var write: (FileWrite) -> Unit = { version++ }
    private var readSkill: (String) -> ApiResponse = { path ->
        if (path == "/skills") {
            ApiResponse(Json.parseToJsonElement("""[{"name": "pdf", "version": "$version", "description": "Reads PDFs."}]"""), null)
        } else {
            ApiResponse(Json.parseToJsonElement("""{"name": "pdf", "version": "$version", "description": "Reads PDFs.", "files": $files}"""), null)
        }
    }

    private val store = SkillStore(
        read = { readSkill(it) },
        download = { Download("---\nname: pdf\ndescription: Reads PDFs.\n---\n# Use\nRun it.\n".encodeToByteArray(), "\"$version\"") },
        write = {
            writes += it
            write(it)
            ApiResponse(null, null)
        },
    )

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun archive(vararg files: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((path, text) in files) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(text.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private val skillFile = "SKILL.md" to "---\nname: pdf\ndescription: Reads PDFs.\n---\n"

    @Test
    fun `an import opens the skill it created`() {
        val model = SkillListModel(store, Dispatchers.Unconfined)
        model.import { archive(skillFile, "scripts/run.py" to "print(1)\n") }
        idle()
        assertEquals("pdf", model.imported)
        assertEquals(listOf("/skills/pdf/SKILL.md", "/skills/pdf/scripts/run.py"), writes.map { it.path })
        assertTrue(writes.first().create)
        assertEquals("2", writes[1].version)
        assertNull(model.alert)
        assertNull(model.importing)
    }

    @Test
    fun `an import that fails partway names the files written`() {
        write = { if (it.path.endsWith("bad.md")) throw ApiError(400, "invalid_request", "Bad") else version++ }
        val model = SkillListModel(store, Dispatchers.Unconfined)
        model.import { archive(skillFile, "a.md" to "a", "bad.md" to "b", "c.md" to "c") }
        idle()
        assertEquals("Imported SKILL.md, a.md to pdf. Could not import bad.md. Bad", model.alert)
        assertNull(model.imported)
        assertTrue(model.state is PageLoad.Loaded)
    }

    @Test
    fun `an import says when the skill exists or a write went unconfirmed`() {
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        val model = SkillListModel(store, Dispatchers.Unconfined)
        model.import { archive(skillFile) }
        idle()
        assertEquals("A skill named pdf already exists.", model.alert)

        write = { if (it.create) version++ else throw IOException("Connection lost") }
        model.import { archive(skillFile, "a.md" to "a") }
        idle()
        assertEquals("Imported SKILL.md to pdf. Could not confirm that a.md was imported.", model.alert)
    }

    @Test
    fun `an archive Fleet would refuse writes nothing`() {
        val model = SkillListModel(store, Dispatchers.Unconfined)
        model.import { archive("notes.md" to "notes") }
        idle()
        assertEquals("The archive has no SKILL.md at its top level or in a single folder.", model.alert)
        assertEquals(emptyList<FileWrite>(), writes)
    }

    @Test
    fun `a new skill's name must be valid and free`() {
        val naming = SkillNaming(store, kotlinx.coroutines.MainScope())
        naming.name.edit { replace(0, length, "café") }
        naming.submit()
        assertEquals("Skill names have up to 64 ASCII letters, digits, - and _.", naming.error)

        naming.name.edit { replace(0, length, " pdf ") }
        naming.submit()
        idle()
        assertEquals("A skill named pdf already exists.", naming.error)

        readSkill = { throw ApiError(404, "skill_not_found", "No skill") }
        naming.submit()
        idle()
        assertNull(naming.error)
        assertEquals("pdf", naming.chosen)
    }

    @Test
    fun `uploads leave the form as they are written`() {
        val model = SkillPageModel("pdf", store, Dispatchers.Unconfined)
        model.load()
        idle()
        val picked = listOf("a.md", "b.md", "c.md").map { name -> PickedFile(name, 1) { name.encodeToByteArray() } }
        model.startUpload(picked)
        val form = model.upload!!
        form.rows[0].path = "references/a.md"
        form.rows[2].path = " "
        model.upload()
        assertEquals("Enter a path for each file.", form.error)
        assertEquals(emptyList<FileWrite>(), writes)

        form.rows[2].path = "c.md"
        write = { if (it.path.endsWith("b.md")) throw IOException("Connection lost") else version++ }
        model.upload()
        idle()
        assertEquals("Uploaded references/a.md. Could not confirm that b.md was uploaded. Upload again to retry it.", form.error)
        assertEquals(listOf("b.md", "c.md"), form.rows.map { it.path })

        // The unconfirmed upload is repeated as it was, then the rest follow.
        val unconfirmed = writes.last()
        write = { version++ }
        model.upload()
        idle()
        assertSame(unconfirmed, writes[writes.size - 2])
        assertEquals("/skills/pdf/c.md", writes.last().path)
        assertNull(model.upload)
    }

    @Test
    fun `a changed path is uploaded afresh`() {
        val model = SkillPageModel("pdf", store, Dispatchers.Unconfined)
        model.startUpload(listOf(PickedFile("a.md", 1) { "a".encodeToByteArray() }))
        val form = model.upload!!
        write = { throw IOException("Connection lost") }
        model.upload()
        idle()
        val unconfirmed = writes.last()
        form.rows[0].path = "notes/a.md"
        write = { version++ }
        model.upload()
        idle()
        assertEquals("/skills/pdf/notes/a.md", writes.last().path)
        assertFalse(unconfirmed.key == writes.last().key)
    }

    @Test
    fun `a new file opens in the editor unless its path is taken`() {
        files = """[{"path": "SKILL.md", "size": 30}, {"path": "notes.md", "size": 5}]"""
        val model = SkillPageModel("pdf", store, Dispatchers.Unconfined)
        model.startNewFile()
        val form = model.newFile!!
        model.createFile()
        assertEquals("Enter a path.", form.error)

        form.path.edit { replace(0, length, "notes.md") }
        model.createFile()
        idle()
        assertEquals("notes.md already exists in this skill.", form.error)

        form.path.edit { replace(0, length, "references/forms.md") }
        write = { throw IOException("Connection lost") }
        model.createFile()
        idle()
        assertEquals("Could not confirm that references/forms.md was created. Create it again to retry.", form.error)

        write = { version++ }
        model.createFile()
        idle()
        assertEquals(writes[writes.size - 2].key, writes.last().key)
        assertEquals("references/forms.md", model.created)
        assertNull(model.newFile)
    }

    @Test
    fun `a deletion keeps its request until it is confirmed`() {
        val model = SkillPageModel("pdf", store, Dispatchers.Unconfined)
        model.load()
        idle()
        model.deletion.ask()
        write = { throw IOException("Connection lost") }
        model.delete()
        idle()
        assertEquals("Could not confirm the deletion. Retry to confirm it.", model.deletion.message)
        assertTrue(model.deletion.confirming)

        write = { }
        model.delete()
        idle()
        assertEquals(1, writes.map { it.key to it.version }.toSet().size)
        assertEquals("DELETE", writes.last().method)
        assertEquals("/skills/pdf", writes.last().path)
        assertTrue(model.deletion.done)
    }

    @Test
    fun `a skill that changed is shown again before it is deleted`() {
        val model = SkillFileModel("pdf", "notes.md", store, { null }, Dispatchers.Unconfined)
        model.load()
        idle()
        model.deletion.ask()
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        model.delete()
        idle()
        assertFalse(model.deletion.confirming)
        assertEquals("This skill changed since it was loaded. Check the file before deleting it.", model.alert)
        assertEquals("1", writes.single().version)
    }

    @Test
    fun `the editor keeps the text through a conflict and an unconfirmed save`() {
        val model = SkillEditorModel("pdf", "SKILL.md", create = false, store)
        idle()
        val editing = (model.state as PageLoad.Loaded).value!!
        editing.text.edit { append("More.\n") }
        assertTrue(editing.changed)
        version = 4
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        model.save()
        idle()
        assertEquals(
            "This skill changed while you were editing. Your changes are kept. Save again to replace the file, or cancel to keep the current version.",
            editing.message,
        )
        assertFalse(editing.edit.conflict)

        write = { throw IOException("Connection lost") }
        model.save()
        idle()
        assertEquals("Could not confirm the save. Your changes are kept. Retry to confirm it.", editing.message)
        assertTrue(editing.edit.locked)

        write = { }
        model.save()
        idle()
        assertEquals(listOf("\"1\"", "\"4\"", "\"4\""), writes.map { "\"${it.version}\"" })
        assertEquals(writes[1].key, writes[2].key)
        assertTrue(writes.last().content!!.decodeToString().endsWith("Run it.\nMore.\n"))
        assertEquals(EditorExit.Saved, model.exit)
    }

    @Test
    fun `the editor says when the current version cannot be loaded`() {
        val model = SkillEditorModel("pdf", "SKILL.md", create = false, store)
        idle()
        val editing = (model.state as PageLoad.Loaded).value!!
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        readSkill = { throw IOException("Connection lost") }
        model.save()
        idle()
        assertEquals("Could not load the current skill. Your changes are kept. Load it before saving again.", editing.message)
        assertTrue(editing.edit.conflict)

        readSkill = { throw ApiError(404, "skill_not_found", "No skill") }
        model.reload()
        idle()
        assertEquals("This skill was deleted while you were editing.", editing.message)
    }

    @Test
    fun `a missing skill is not retried, and other failures are`() {
        readSkill = { throw ApiError(404, "skill_not_found", "No skill") }
        val missing = SkillPageModel("pdf", store, Dispatchers.Unconfined)
        missing.load()
        idle()
        assertEquals(PageLoad.Failed(missing = true, detail = null), missing.state)

        readSkill = { throw ApiError(500, "internal", "Something broke") }
        val failed = SkillPageModel("pdf", store, Dispatchers.Unconfined)
        failed.load()
        idle()
        assertEquals(PageLoad.Failed(missing = false, detail = "Something broke"), failed.state)
    }

    @Test
    fun `the list is sorted by name and an import reports its progress`() {
        readSkill = {
            ApiResponse(Json.parseToJsonElement("""[{"name": "pdf", "version": "1"}, {"name": "changelog", "version": "2"}]"""), null)
        }
        val model = SkillListModel(store, Dispatchers.Unconfined)
        model.load()
        idle()
        assertEquals(listOf("changelog", "pdf"), (model.state as PageLoad.Loaded).value!!.map { it.name })

        val progress = mutableListOf<String?>()
        write = {
            progress += model.importing
            version++
        }
        readSkill = { ApiResponse(Json.parseToJsonElement("""{"name": "pdf", "version": "$version"}"""), null) }
        model.import { archive(skillFile, "a.md" to "a") }
        idle()
        assertEquals(listOf("Importing pdf: 1 of 2 files…", "Importing pdf: 2 of 2 files…"), progress)
    }

    @Test
    fun `a new skill's SKILL md is created from the template`() {
        val model = SkillEditorModel("pdf", "SKILL.md", create = true, store)
        idle()
        val editing = (model.state as PageLoad.Loaded).value!!
        assertEquals("---\nname: pdf\ndescription: \n---\n\n", editing.text.text.toString())
        write = { throw ApiError(412, "precondition_failed", "Precondition failed") }
        model.save()
        idle()
        assertEquals("A skill named pdf already exists.", editing.message)
        assertTrue(writes.single().create)
        assertNull(writes.single().version)
    }

    @Test
    fun `a file that is not text cannot be edited`() {
        val binary = SkillStore(
            read = { error("No reads") },
            download = { Download(byteArrayOf(0xff.toByte(), 0xfe.toByte(), 0), "\"1\"") },
            write = { error("No writes") },
        )
        val model = SkillEditorModel("pdf", "data.bin", create = false, binary)
        idle()
        assertEquals(PageLoad.Loaded(null), model.state)
    }

    @Test
    fun `files are shown as text in chunks, images or neither`() {
        val text = (1..100).joinToString("\n") { "line $it" }
        val view = fileView(text.encodeToByteArray(), "3") { null } as FileView.Text
        assertEquals(text, view.chunks.joinToString("\n"))
        assertEquals(3, view.chunks.size)
        assertEquals(FileView.Other(empty = true, 0, "3"), fileView(ByteArray(0), "3") { null })
        assertEquals(FileView.Other(empty = false, 2, "3"), fileView(byteArrayOf(0xff.toByte(), 0), "3") { null })
        assertTrue(fileView(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte()), "3") { null } is FileView.Image)
    }

    @Test
    fun `a saved or deleted file returns to the page it belongs to`() {
        val created = Destination.EditSkillFile("pdf", "SKILL.md", create = true)
        val stack = NavBackStack<Destination>(Destination.AgentList, Destination.Skills, created)
        stack.closeEditor(created.saved())
        assertEquals(listOf(Destination.AgentList, Destination.Skills, Destination.Skill("pdf")), stack.toList())

        // A new file opened from the skill's page opens its own page once saved, over the skill.
        val added = Destination.EditSkillFile("pdf", "notes.md")
        stack.add(added)
        stack.closeEditor(added.saved())
        assertEquals(Destination.SkillFile("pdf", "notes.md"), stack.last())
        val edited = Destination.EditSkillFile("pdf", "notes.md")
        stack.add(edited)
        stack.closeEditor(edited.saved())
        assertEquals(listOf(Destination.Skills, Destination.Skill("pdf"), Destination.SkillFile("pdf", "notes.md")), stack.drop(1))

        // Deleting the file returns to its skill, and deleting the skill to the list.
        stack.closeEditor(Destination.Skill("pdf"))
        stack.closeEditor(Destination.Skills)
        assertEquals(listOf(Destination.AgentList, Destination.Skills), stack.toList())
    }
}
