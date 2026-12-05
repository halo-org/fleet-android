package org.halo.fleet.skills

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.newId
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Lists, creates, edits over a conflict, uploads to, imports and deletes
 * skills on a running Fleet sandbox. Set FLEET_SANDBOX_URL and
 * FLEET_SANDBOX_TOKEN to run it. The skills are named `test-…` and are
 * deleted at the end.
 */
class SkillSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `a skill is created, edited, given files and deleted`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val store = SkillStore(read = { api.request(session, it) }, download = { api.download(session, it) }, write = { api.write(session, it) })
        val name = "test-android-${newId().takeLast(8)}"
        val imported = "test-zip-${newId().takeLast(8)}"
        try {
            assertTrue(store.list() != null)
            assertTrue(store.available.value)

            // A new skill is its SKILL.md, written from the template.
            val text = skillTemplate(name).replace("description: \n", "description: Tests the Android app.\n") + "# Use\n\nRead `notes/a.md`.\n"
            FileEdit(name, SKILL_FILE, text, version = null, create = true, store).save()
            assertTrue(store.list()!!.any { it.name == name && it.description == "Tests the Android app." })
            val again = FileEdit(name, SKILL_FILE, text, version = null, create = true, store)
            assertEquals(412, (runCatching { again.save() }.exceptionOrNull() as ApiError).status)
            assertFalse(again.conflict)

            // Fleet checks the frontmatter and says why it refuses a file.
            val read = store.file(name, SKILL_FILE)
            val broken = FileEdit(name, SKILL_FILE, "# No frontmatter\n", read.version, create = false, store)
            val refusal = runCatching { broken.save() }.exceptionOrNull() as ApiError
            assertEquals(400, refusal.status)
            assertTrue(refusal.message.orEmpty().isNotEmpty())

            // An upload of two files, each at the version read before it.
            val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1, 2, 3)
            val uploads = listOf(PendingFile("notes/a.md") { "café\n".encodeToByteArray() }, PendingFile("assets/dot.png") { png })
            store.writeFiles(name, uploads)
            val skill = store.skill(name)
            assertEquals(listOf("SKILL.md", "assets/dot.png", "notes/a.md"), skill.files.map { it.path })
            assertEquals(6L, skill.files.first { it.path == "notes/a.md" }.size)
            assertEquals(FileContent.Image("image/png"), fileContent(store.file(name, "assets/dot.png").bytes))
            assertArrayEquals("café\n".encodeToByteArray(), store.file(name, "notes/a.md").bytes)

            // An edit that another client overtook keeps its text and saves over the new version.
            val stale = store.file(name, "notes/a.md")
            val edit = FileEdit(name, "notes/a.md", "edited here\n", stale.version, create = false, store)
            store.writeFiles(name, listOf(PendingFile("notes/a.md") { "edited elsewhere\n".encodeToByteArray() }))
            assertEquals(412, (runCatching { edit.save() }.exceptionOrNull() as ApiError).status)
            assertTrue(edit.conflict)
            edit.refresh()
            edit.save()
            assertEquals("edited here\n", store.file(name, "notes/a.md").bytes.decodeToString())

            // A new file is empty, and a path in use is refused.
            store.createFile(name, PendingFile("notes/b.md") { ByteArray(0) })
            assertEquals(0, store.file(name, "notes/b.md").bytes.size)
            assertEquals("notes/b.md already exists in this skill.", runCatching { store.createFile(name, PendingFile("notes/b.md") { ByteArray(0) }) }.exceptionOrNull()?.message)

            // Deleting a file at an old version is refused, then succeeds at the current one.
            val old = store.skill(name).version
            store.writeFiles(name, listOf(PendingFile("notes/c.md") { "c".encodeToByteArray() }))
            assertEquals(412, (runCatching { store.send(store.deletion(name, "notes/b.md", old)) }.exceptionOrNull() as ApiError).status)
            store.send(store.deletion(name, "notes/b.md", store.skill(name).version))
            assertFalse(store.skill(name).files.any { it.path == "notes/b.md" })

            // A zip archive in a folder becomes a skill, SKILL.md first.
            val archive = ByteArrayOutputStream().also { bytes ->
                ZipOutputStream(bytes).use { zip ->
                    for ((path, content) in listOf("scripts/run.py" to "print(1)\n", "SKILL.md" to "---\nname: $imported\ndescription: Imported.\n---\n")) {
                        zip.putNextEntry(ZipEntry("$imported/$path"))
                        zip.write(content.encodeToByteArray())
                        zip.closeEntry()
                    }
                }
            }.toByteArray()
            val fromZip = archiveSkill(readZip(archive))
            store.writeFiles(fromZip.name, fromZip.files, create = true)
            assertEquals(listOf("SKILL.md", "scripts/run.py"), store.skill(imported).files.map { it.path })

            // Deleting the skill takes its files.
            store.send(store.deletion(name, null, store.skill(name).version))
            assertEquals("skill_not_found", (runCatching { store.skill(name) }.exceptionOrNull() as ApiError).code)
        } finally {
            for (skill in listOf(name, imported)) {
                runCatching { store.send(store.deletion(skill, null, store.skill(skill).version)) }
            }
        }
    }
}
