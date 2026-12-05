package org.halo.fleet.skills

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.halo.fleet.api.ApiError
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.Collections

/** Fleet Web's skills.test.mjs, with requests sent through the app's own client. */
class SkillsTest {

    private val session = Session(
        (ServerAddress.parse("https://fleet.example.com/api") as ServerAddress.Parsed.Valid).address,
        "0123456789abcdef0123456789abcdef",
    )

    /** A request as Fleet saw it. */
    data class Seen(val method: String, val path: String, val precondition: String?, val key: String?, val type: String?, val body: ByteArray?)

    private val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())

    /** A store whose requests [respond] answers, as a status and JSON, or by throwing. */
    private fun store(respond: (Request) -> Pair<Int, String>): SkillStore {
        val client = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                val request = chain.request()
                val body = request.body?.let { Buffer().also(it::writeTo).readByteArray() }
                seen += Seen(
                    request.method,
                    request.url.encodedPath.removePrefix("/api"),
                    request.header("If-Match") ?: request.header("If-None-Match"),
                    request.header("Idempotency-Key"),
                    request.body?.contentType()?.toString(),
                    body,
                )
                val (code, text) = respond(request)
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
                    .body(text.toResponseBody("application/json".toMediaType())).build()
            },
        ).build()
        val api = FleetApi(lazyOf(client))
        return SkillStore(read = { api.request(session, it) }, download = { api.download(session, it) }, write = { api.write(session, it) })
    }

    private fun skillJson(version: Any, files: String = "[]") = """{"name": "pdf", "version": "$version", "description": "Reads PDFs.", "files": $files}"""

    @Test
    fun `encodes each segment of a file's path for the API`() {
        assertEquals("/skills/pdf/assets/caf%C3%A9%201.txt", filePath("pdf", "assets/café 1.txt"))
        assertEquals("/skills/pdf/a/100%25%23%3F.md", filePath("pdf", "a/100%#?.md"))
        // An address would resolve these to another file, or another skill.
        assertThrows(SkillProblem::class.java) { filePath("pdf", "./notes.txt") }
        val problem = assertThrows(SkillProblem::class.java) { filePath("pdf", "../other/SKILL.md") }
        assertEquals("Names and paths can’t have . or .. between slashes.", problem.message)
    }

    @Test
    fun `creates no file at a path that names another`() = runTest {
        val store = store { 200 to skillJson(1, """[{"path": "notes.txt", "size": 4}]""") }
        assertTrue(runCatching { store.createFile("pdf", PendingFile("./notes.txt") { ByteArray(0) }) }.exceptionOrNull() is SkillProblem)
        val taken = runCatching { store.createFile("pdf", PendingFile("notes.txt") { ByteArray(0) }) }.exceptionOrNull()
        assertEquals("notes.txt already exists in this skill.", taken?.message)
        assertEquals(listOf("GET"), seen.map { it.method })
    }

    @Test
    fun `reads instructions and the name around the frontmatter`() {
        val text = "---\nname: \"pdf\"\ndescription: Reads PDFs.\n---\n\n# Use\n"
        assertEquals("\n# Use\n", instructions(text))
        assertEquals("pdf", skillName(text))
        assertEquals("Body", instructions("---\r\nname: pdf\r\n---\r\nBody"))
        assertEquals("pdf", skillName("---\r\nname: pdf \r\n---\r\nBody"))
        assertEquals("pdf", skillName("---\nname: pdf # PDF files\n---\n"))
        assertEquals("No frontmatter\n---\n", instructions("No frontmatter\n---\n"))
        assertEquals("", skillName("Body\nname: pdf\n"))
        assertEquals("", skillName("---\ndescription: x\n---\nname: pdf\n"))
        assertEquals("---\nname: pdf\ndescription: \n---\n\n", skillTemplate("pdf"))
    }

    @Test
    fun `shows UTF-8 as text and recognises images among other bytes`() {
        assertEquals(FileContent.Text("\uFEFFcafé"), fileContent("\uFEFFcafé".encodeToByteArray()))
        assertEquals(FileContent.Text(""), fileContent(ByteArray(0)))
        val png = bytes(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0xff)
        assertEquals(FileContent.Image("image/png"), fileContent(png))
        assertEquals(FileContent.Image("image/webp"), fileContent("RIFF".encodeToByteArray() + bytes(0xff, 0, 0, 0) + "WEBP".encodeToByteArray()))
        assertEquals(FileContent.Image("image/gif"), fileContent("GIF89a\u0001\u0000\u0001\u0000".encodeToByteArray()))
        assertEquals(FileContent.Image("image/jpeg"), fileContent(bytes(0xff, 0xd8, 0xff, 0xe0)))
        assertEquals(FileContent.Other, fileContent(bytes(0xff, 0xfe, 0)))
    }

    @Test
    fun `takes skill names Fleet takes`() {
        assertTrue(skillNamed("pdf-tools_2"))
        assertTrue(skillNamed("a".repeat(64)))
        assertEquals(false, skillNamed("a".repeat(65)))
        assertEquals(false, skillNamed("café"))
        assertEquals(false, skillNamed(".."))
        assertEquals(false, skillNamed(""))
    }

    @Test
    fun `finds a skill at the top of an archive or in its one folder`() {
        fun entry(path: String, text: String = "") = ArchiveEntry(path, text.length.toLong()) { text.encodeToByteArray() }
        fun paths(vararg entries: ArchiveEntry) = archiveSkill(entries.toList()).files.map { it.path }
        val skill = "---\nname: pdf\n---\n"
        val root = archiveSkill(listOf(entry("scripts/run.py"), entry("SKILL.md", skill)))
        assertEquals("pdf", root.name)
        assertEquals(
            listOf("SKILL.md" to skill, "scripts/run.py" to ""),
            root.files.map { it.path to kotlinx.coroutines.runBlocking { it.content().decodeToString() } },
        )
        assertEquals(
            listOf("SKILL.md", "scripts/run.py"),
            paths(entry("pdf/scripts/run.py"), entry("pdf/SKILL.md", skill), entry("__MACOSX/pdf/._SKILL.md")),
        )

        fun refused(vararg entries: ArchiveEntry) = assertThrows(SkillProblem::class.java) { paths(*entries) }.message
        assertEquals("The archive has no SKILL.md at its top level or in a single folder.", refused(entry("a/SKILL.md", skill), entry("b/run.py")))
        assertEquals("SKILL.md has no name in its frontmatter.", refused(entry("SKILL.md", "# PDF")))
        assertEquals("The archive has more than one SKILL.md.", refused(entry("SKILL.md", skill), entry("SKILL.md", skill)))
        val large = ArchiveEntry("big.bin", 10L * 1024 * 1024 + 1) { fail("A file over the limit is not read"); ByteArray(0) }
        assertEquals("big.bin is larger than 10 MiB, the most a skill file can be.", refused(entry("SKILL.md", skill), large))
        val many = (1..256).map { entry("$it.md") }.toTypedArray()
        assertEquals("A skill can have at most 256 files.", refused(entry("SKILL.md", skill), *many))
        val halves = (1..5).map { ArchiveEntry("$it.bin", 9L * 1024 * 1024) { fail("Nothing is read"); ByteArray(0) } }.toTypedArray()
        assertEquals("The files add up to more than 40 MiB, the most a skill can hold.", refused(entry("SKILL.md", skill), *halves))
    }

    @Test
    fun `writes files in turn at the version read before each`() = runTest {
        var version = 1
        val store = store { request ->
            when {
                request.method == "GET" -> 200 to skillJson(version)
                request.url.encodedPath.endsWith("bad.md") -> 400 to """{"error": {"code": "invalid_request", "message": "Bad"}}"""
                else -> {
                    version++
                    204 to ""
                }
            }
        }
        val files = listOf("SKILL.md", "a.md", "bad.md", "c.md").map { path -> PendingFile(path) { "# $path".encodeToByteArray() } }

        val error = runCatching { store.writeFiles("pdf", files, create = true) }.exceptionOrNull() as FilesNotWritten

        assertEquals("Bad", error.message)
        assertEquals(listOf("SKILL.md", "a.md"), error.written)
        assertEquals(
            listOf(
                Triple("PUT", "/skills/pdf/SKILL.md", "*"),
                Triple("GET", "/skills/pdf", null),
                Triple("PUT", "/skills/pdf/a.md", "\"2\""),
                Triple("GET", "/skills/pdf", null),
                Triple("PUT", "/skills/pdf/bad.md", "\"3\""),
            ),
            seen.map { Triple(it.method, it.path, it.precondition) },
        )
        // Files are sent as they are, each under its own key.
        val puts = seen.filter { it.method == "PUT" }
        assertTrue(puts.all { it.type == "application/octet-stream" })
        assertArrayEquals("# a.md".encodeToByteArray(), puts[1].body)
        assertEquals(3, puts.map { it.key }.toSet().size)
        assertNull(files[2].operation)
    }

    @Test
    fun `keeps edited text through a conflict and saves at the current version`() = runTest {
        val store = store { request ->
            when {
                request.method == "GET" -> 200 to skillJson(9)
                seen.count { it.method == "PUT" } == 1 -> 412 to """{"error": {"code": "precondition_failed"}}"""
                else -> 204 to ""
            }
        }
        val edit = FileEdit("pdf", "SKILL.md", "old", version = "7", create = false, store)
        edit.text = "new"

        val conflict = runCatching { edit.save() }.exceptionOrNull()
        assertEquals(412, (conflict as ApiError).status)
        assertTrue(edit.conflict)
        edit.refresh()
        edit.save()

        assertEquals(listOf("\"7\"", "\"9\""), seen.filter { it.method == "PUT" }.map { it.precondition })
        assertEquals("new", seen.last().body?.decodeToString())
        assertEquals("new", edit.text)
    }

    @Test
    fun `repeats an uncertain write as it was`() = runTest {
        var version = 1
        var puts = 0
        val store = store { request ->
            if (request.method == "GET") return@store 200 to skillJson(version)
            puts++
            if (puts <= 3) throw IOException("Connection lost")
            version++
            204 to ""
        }
        val files = listOf(PendingFile("a.md") { "a".encodeToByteArray() })

        assertTrue(runCatching { store.writeFiles("pdf", files) }.exceptionOrNull() is FilesNotWritten)
        version = 5
        store.writeFiles("pdf", files)

        val sent = seen.filter { it.method == "PUT" }
        assertEquals(4, sent.size)
        assertEquals(1, sent.map { it.key to it.precondition }.toSet().size)
        assertEquals("\"1\"", sent.first().precondition)
        assertNull(files[0].operation)
    }

    @Test
    fun `reads a file with the version it was read at`() = runTest {
        val client = OkHttpClient.Builder().addInterceptor(
            Interceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                    .header("ETag", "\"42\"")
                    .body(bytes(1, 2, 3).toResponseBody("application/octet-stream".toMediaType())).build()
            },
        ).build()
        val api = FleetApi(lazyOf(client))
        val files = SkillStore(read = { api.request(session, it) }, download = { api.download(session, it) }, write = { api.write(session, it) })
        val file = files.file("pdf", "assets/logo.png")
        assertArrayEquals(bytes(1, 2, 3), file.bytes)
        assertEquals("42", file.version)
    }

    @Test
    fun `a Fleet without skills lists none`() = runTest {
        val missing = store { 404 to """{"error": {"code": "not_found", "message": "Not found"}}""" }
        assertNull(missing.list())
        assertEquals(false, missing.available.value)
        val present = store { 200 to """[{"name": "pdf", "version": "7", "description": "Reads PDFs."}]""" }
        assertEquals(listOf(SkillSummary("pdf", "7", "Reads PDFs.")), present.list())
        assertEquals(true, present.available.value)
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
