package org.halo.fleet.providers

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fleet Web's providers.test.mjs cases on access wording, grants and choices. */
class AccessTest {

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun texts(capabilities: String) = accessLines(json(capabilities)).map { it.text }

    @Test
    fun `only the administrator selects the model workspace and edits keep it`() {
        val requested = json("""{"workspace":true,"workspaces":true}""")
        val workspace = json("""{"name":"compute:default","config":{"setup":"first\nsecond"}}""")
        val review = AccessReview(requested, null, false, listOf("tools"))
        assertEquals(json("{}"), review.capabilities)
        assertThrows(FormProblem::class.java) { review.toGrant() }
        review.choices.select(workspace)
        review.choices.choose("tools", true)
        val granted = review.toGrant()
        assertEquals(workspace, granted["workspace"])
        assertEquals(listOf("Run commands and access files and credentials in compute:default", "Use workspaces from tools"), accessLines(granted).map { it.text })
        assertTrue(accessLines(granted).first().risk)
        assertEquals(granted, grant(requested, bindings(granted)))
        val edit = AccessReview(json("""{"workspace":false}"""), granted, true, emptyList())
        assertEquals(workspace, edit.toGrant()["workspace"])
        edit.editJson("{}")
        assertThrows(FormProblem::class.java) { edit.toGrant() }
    }

    @Test
    fun `describes each capability in plain words`() {
        assertEquals(
            listOf(
                "Read and create attachments",
                "Send requests to https://api.openai.com",
                "Send requests to https://*.example.com",
                "Open WebSockets to wss://api.example.com",
                "Mount a directory at /state",
                "Mount ./files read-only at /files",
                "Keep private workers between calls",
                "Read saved sign-ins for this provider",
                "Use workspaces from sandbox",
                "Use workspaces from agents",
                "Read roles",
                "Create agents, message them and read their history",
                "Read and cancel the agent’s other tool calls",
                "View plugins and providers",
            ),
            texts(
                """{
                  "blobs": true,
                  "http": ["https://api.openai.com", "https://*.example.com"],
                  "websockets": ["wss://api.example.com"],
                  "filesystem": [
                    {"guest_path": "/state", "read_only": false},
                    {"host_path": "./files", "guest_path": "/files", "read_only": true}
                  ],
                  "process": false,
                  "workers": true,
                  "credentials": true,
                  "workspaces": ["sandbox", "agents"],
                  "roles": "read",
                  "agents": true,
                  "tool_calls": true,
                  "registry": "read"
                }""",
            ),
        )
        assertEquals(
            listOf("Use workspaces"),
            texts("""{"workspaces": true, "roles": false, "http": [], "blobs": false, "registry": false}"""),
        )
    }

    @Test
    fun `marks running any program, writing roles and skills and managing plugins as high risk`() {
        assertEquals(
            listOf(
                AccessLine("Run any program on the server", risk = true),
                AccessLine("Read and write roles", risk = true),
                AccessLine("Read and write skills", risk = true),
                AccessLine("Manage plugins and providers, with full control of Fleet", risk = true),
            ),
            accessLines(json("""{"process": true, "roles": true, "skills": true, "registry": true}""")),
        )
        assertEquals(listOf(AccessLine("Read skills")), accessLines(json("""{"skills": "read"}""")))
        assertEquals(emptyList<AccessLine>(), accessLines(json("""{"skills": false}""")))
    }

    @Test
    fun `sums up access in a few words, keeping high-risk ones marked`() {
        val capabilities = json(
            """{"http": ["https://mcp.linear.app"], "credentials": true, "process": [{"program": "git"}, {"program": "gh"}],
                "websockets": ["wss://api.example.com"], "roles": true, "filesystem": [{"guest_path": "/a"}, {"guest_path": "/b"}], "workers": false, "gpu": 1}""",
        )
        assertEquals(
            listOf(
                AccessPart("1 web address"),
                AccessPart("Sign-ins"),
                AccessPart("Runs programs"),
                AccessPart("1 WebSocket address"),
                AccessPart("Writes roles", risk = true),
                AccessPart("2 directories"),
                AccessPart("gpu"),
            ),
            accessSummary(capabilities),
        )
        assertEquals(listOf(AccessPart("Runs any program", risk = true), AccessPart("Views plugins")), accessSummary(json("""{"process": true, "registry": "read"}""")))
        assertEquals(
            listOf(AccessPart("Reads skills"), AccessPart("Writes skills", risk = true)),
            accessSummary(json("""{"skills": "read"}""")) + accessSummary(json("""{"skills": true}""")),
        )
        assertEquals(emptyList<AccessPart>(), accessSummary(json("""{"http": [], "blobs": false}""")))
    }

    @Test
    fun `spells out each allowed command`() {
        assertEquals(
            listOf(
                "Run: npx -y @example/server",
                "Run: node server.js \"two words\" (in /srv/example, setting EXAMPLE_API_KEY, DEBUG, with Fleet’s environment)",
            ),
            texts(
                """{"process": [
                  {"program": "npx", "args": ["-y", "@example/server"]},
                  {"program": "node", "args": ["server.js", "two words"], "cwd": "/srv/example",
                   "env": ["EXAMPLE_API_KEY", "DEBUG"], "inherit_env": true}
                ]}""",
            ),
        )
        assertEquals(emptyList<String>(), texts("""{"process": []}"""))
        assertNotEquals(
            texts("""{"process": [{"program": "show", "args": ["in", "data"]}]}""")[0],
            texts("""{"process": [{"program": "show", "cwd": "data"}]}""")[0],
        )
        assertEquals(
            listOf("process: {\"program\":\"show\",\"args\":null}"),
            texts("""{"process": [{"program": "show", "args": null}]}"""),
        )
    }

    @Test
    fun `shows unknown capabilities by name`() {
        assertEquals(
            listOf("gpu: true", "quota: {\"hours\":2}", "roles: \"admin\""),
            texts("""{"gpu": true, "quota": {"hours": 2}, "roles": "admin", "off": false}"""),
        )
    }

    @Test
    fun `lists added and removed access`() {
        val changes = accessChanges(
            json("""{"blobs": true, "http": ["https://a.example.com"], "process": false}"""),
            json("""{"blobs": true, "http": ["https://b.example.com"], "process": true}"""),
        )
        assertEquals(listOf("Send requests to https://b.example.com", "Run any program on the server"), changes.added.map { it.text })
        assertEquals(listOf("Send requests to https://a.example.com"), changes.removed.map { it.text })
        assertTrue(accessChanges(json("""{"blobs": true}"""), json("""{"blobs": true, "http": []}""")).none)
        assertEquals(
            AccessChanges(
                added = listOf(AccessLine("Manage plugins and providers, with full control of Fleet", risk = true)),
                removed = listOf(AccessLine("View plugins and providers")),
            ),
            accessChanges(json("""{"registry": "read"}"""), json("""{"registry": true}""")),
        )
        assertEquals(
            AccessChanges(added = emptyList(), removed = listOf(AccessLine("Manage plugins and providers, with full control of Fleet", risk = true))),
            accessChanges(json("""{"registry": true}"""), json("""{"registry": false}""")),
        )
    }

    private val requirements = json(
        """{
          "blobs": true,
          "http": ["https://api.example.com"],
          "filesystem": [{"guest_path": "/state", "read_only": false}, {"guest_path": "/cache", "read_only": true}],
          "process": false,
          "workers": false,
          "credentials": true,
          "workspaces": true,
          "roles": false,
          "agents": false,
          "tool_calls": false
        }""",
    )

    @Test
    fun `fills in requirements with chosen directories and workspace providers`() {
        assertEquals(
            json(
                """{
                  "blobs": true,
                  "http": ["https://api.example.com"],
                  "filesystem": [
                    {"host_path": "/srv/state", "guest_path": "/state", "read_only": false},
                    {"guest_path": "/cache", "read_only": true}
                  ],
                  "credentials": true,
                  "workspaces": ["sandbox"]
                }""",
            ),
            grant(requirements, Choices(mounts = mapOf("/state" to "/srv/state"), workspaces = listOf("sandbox"))),
        )
        assertEquals(
            json(
                """{
                  "blobs": true,
                  "http": ["https://api.example.com"],
                  "filesystem": [{"guest_path": "/state", "read_only": false}, {"guest_path": "/cache", "read_only": true}],
                  "credentials": true
                }""",
            ),
            grant(JsonObject(requirements + ("workspaces" to kotlinx.serialization.json.JsonPrimitive(false))), Choices(workspaces = listOf("sandbox"))),
        )
        assertEquals(JsonObject(emptyMap()), grant())
    }

    @Test
    fun `applies changed choices to edited capabilities`() {
        val edited = json("""{"http": ["https://other.example.com"], "filesystem": [{"guest_path": "/state"}]}""")
        assertEquals(
            json("""{"http": ["https://other.example.com"], "filesystem": [{"host_path": "data", "guest_path": "/state"}], "workspaces": ["a"]}"""),
            applyChoices(edited, mapOf("/state" to "data"), listOf("a")),
        )
        assertEquals(
            json("""{"filesystem": [{"guest_path": "/state"}]}"""),
            applyChoices(json("""{"filesystem": [{"host_path": "data", "guest_path": "/state"}]}"""), mapOf("/state" to "")),
        )
    }

    @Test
    fun `an upgrade keeps the directories and workspace providers a provider was given`() {
        val current = json(
            """{
              "filesystem": [{"host_path": "/srv/state", "guest_path": "/state", "read_only": true}],
              "workspaces": ["sandbox", "agents"],
              "http": ["https://old.example.com"]
            }""",
        )
        assertEquals(Choices(mapOf("/state" to "/srv/state"), listOf("sandbox", "agents")), bindings(current))
        assertEquals(
            json(
                """{
                  "blobs": true,
                  "http": ["https://api.example.com"],
                  "filesystem": [
                    {"host_path": "/srv/state", "guest_path": "/state", "read_only": false},
                    {"guest_path": "/cache", "read_only": true}
                  ],
                  "credentials": true,
                  "workspaces": ["sandbox", "agents"]
                }""",
            ),
            grant(requirements, bindings(current)),
        )
    }

    @Test
    fun `compares grants by what they allow`() {
        assertTrue(
            sameGrant(
                json("""{"blobs": true, "http": [], "process": false, "workspaces": ["a"]}"""),
                json("""{"workspaces": ["a"], "blobs": true}"""),
            ),
        )
        assertFalse(
            sameGrant(
                json("""{"process": [{"program": "show", "args": ["in", "data"]}]}"""),
                json("""{"process": [{"program": "show", "cwd": "data"}]}"""),
            ),
        )
    }

    @Test
    fun `finds mounts without a server directory`() {
        assertEquals(
            listOf("/state", "/cache"),
            missingMounts(
                json(
                    """{"filesystem": [
                      {"host_path": "data", "guest_path": "/data"},
                      {"guest_path": "/state", "read_only": false},
                      {"host_path": "", "guest_path": "/cache"}
                    ]}""",
                ),
            ),
        )
        assertEquals(emptyList<String>(), missingMounts(JsonObject(emptyMap())))
    }

    @Test
    fun `checks names and capabilities JSON`() {
        assertTrue(validName("work_2-a"))
        assertFalse(validName("work space"))
        assertFalse(validName("café"))
        assertFalse(validName(""))
        assertEquals(JsonObject(emptyMap()), parseCapabilities(""))
        assertEquals("Access must be a JSON object.", assertThrows(FormProblem::class.java) { parseCapabilities("[]") }.message)
        assertTrue(assertThrows(FormProblem::class.java) { parseCapabilities("{") }.message!!.startsWith("Access is not valid JSON. "))
    }
}
