package org.halo.fleet.providers

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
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
import org.halo.fleet.form.FormRead
import org.halo.fleet.form.GroupControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.workspaceForm
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Collections

/** Fleet Web's providers.test.mjs cases on requests, sent through the app's own client. */
class ProviderRequestsTest {

    @Test
    fun `workspace metadata gives both editors the backend setup fields`() = runTest {
        val options = listWorkspaces(send {
            200 to """[{"name":"compute:default","extensions":{"fleet.schema":{
                "type":"object", "additionalProperties":false,
                "properties":{"setup":{"type":"string","contentMediaType":"text/plain"}}
            }}}]"""
        })
        assertEquals("/workspaces", seen.single().path)
        val option = options.single()
        assertEquals("compute:default", option.name)
        val provider = workspaceForm(option, null, role = false)
        val role = workspaceForm(option, null, role = true)
        assertEquals(listOf("id", "config"), role.fields.map { it.name })
        val setup = (provider.fields.single().control as GroupControl).fields.single().control as TextControl
        assertEquals(true, setup.multiline)
        setup.edit("first\nsecond")
        val values = (provider.read() as FormRead.Values).values
        assertEquals(Json.parseToJsonElement("""{"config":{"setup":"first\nsecond"}}"""), values)
    }

    @Test
    fun `roles can leave workspace fields for parameters but providers cannot`() {
        val backend = WorkspaceOption("host:default", json("""{"fleet.schema":{
            "type":"object", "additionalProperties":false,
            "properties":{"cwd":{"type":"string"}}, "required":["cwd"]
        }}"""))
        val role = workspaceForm(backend, null, role = true)
        assertEquals(json("{}"), (role.read() as FormRead.Values).values)
        val provider = workspaceForm(backend, null, role = false)
        assertEquals(true, provider.read() is FormRead.Problem)
    }

    private val session = Session(
        (ServerAddress.parse("https://fleet.example.com/api") as ServerAddress.Parsed.Valid).address,
        "0123456789abcdef0123456789abcdef",
    )

    /** A request as Fleet saw it. */
    data class Seen(val path: String, val method: String, val ifMatch: String?, val ifNoneMatch: String?, val key: String?, val body: JsonElement?)

    private val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())

    private fun send(respond: (Request) -> Pair<Int, String> = { 204 to "" }): Send {
        val api = FleetApi(
            lazyOf(
                OkHttpClient.Builder().addInterceptor(
                    Interceptor { chain ->
                        val request = chain.request()
                        val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }?.ifEmpty { null }
                        seen += Seen(
                            request.url.encodedPath.removePrefix("/api"),
                            request.method,
                            request.header("If-Match"),
                            request.header("If-None-Match"),
                            request.header("Idempotency-Key"),
                            body?.let(Json::parseToJsonElement),
                        )
                        val (code, text) = respond(request)
                        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
                            .body(text.toResponseBody("application/json".toMediaType())).build()
                    },
                ).build(),
            ),
        )
        return { request -> with(request) { api.request(session, path, method, body, null, version, create, timeout) } }
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test
    fun `creates, replaces and deletes providers with preconditions`() = runTest {
        val send = send()
        val config = json("""{"base_url": "https://a"}""")
        saveProvider(send, "work", "models", config, JsonObject(emptyMap()), version = null)
        saveProvider(send, "work", "models", config, JsonObject(emptyMap()), version = "7")
        deleteProvider(send, "work", "8")
        val body = json("""{"plugin": "models", "config": {"base_url": "https://a"}, "capabilities": {}}""")
        assertEquals(
            listOf(
                Seen("/providers/work", "PUT", null, "*", null, body),
                Seen("/providers/work", "PUT", "\"7\"", null, null, body),
                Seen("/providers/work", "DELETE", "\"8\"", null, null, null),
            ),
            seen,
        )
    }

    @Test
    fun `installs, upgrades and removes plugins with preconditions`() = runTest {
        val send = send()
        val url = "oci://ghcr.io/owner/custom@sha256:abc"
        val replacement = json("""{"work": {"version": "5", "capabilities": {"blobs": true}}}""")
        installPlugin(send, "custom", url, "one")
        upgradePlugin(send, "custom", url, "two", JsonObject(emptyMap()), "3")
        upgradePlugin(send, "custom", url, "two", replacement, "3")
        removePlugin(send, "custom", "4")
        assertEquals(
            listOf(
                Triple("PUT", "*", json("""{"url": "$url", "sha256": "one"}""")),
                Triple("PUT", "\"3\"", json("""{"url": "$url", "sha256": "two"}""")),
                Triple("PUT", "\"3\"", json("""{"url": "$url", "sha256": "two", "providers": $replacement}""")),
                Triple("DELETE", "\"4\"", null),
            ),
            seen.map { Triple(it.method, it.ifMatch ?: it.ifNoneMatch, it.body) },
        )
        assertEquals(setOf("/plugins/custom"), seen.map { it.path }.toSet())
        assertEquals(listOf<String?>(null), seen.map { it.key }.distinct())
    }

    @Test
    fun `an upgrade fails with Fleet's message when a provider changed`() = runTest {
        val send = send { 412 to """{"error": {"code": "precondition_failed", "message": "Provider work changed"}}""" }
        val error = runCatching {
            upgradePlugin(send, "custom", "https://example.com/a.wasm", "two", json("""{"work": {"version": "4"}}"""), "3")
        }.exceptionOrNull() as ApiError
        assertEquals(412, error.status)
        assertEquals("Provider work changed", error.message)
    }

    @Test
    fun `previews send their bodies and return the result`() = runTest {
        val send = send { request ->
            200 to if (request.url.encodedPath.endsWith("/plugin-previews")) """{"sha256": "abc", "imports": []}""" else "{}"
        }
        assertNull(previewProvider(send, "models", JsonObject(emptyMap()), "work"))
        assertEquals(PluginPreview("abc", emptyList()), previewPlugin(send, "https://example.com/a.wasm", null))
        assertEquals(
            listOf(
                Triple("/provider-previews", "POST", json("""{"plugin": "models", "config": {}, "name": "work"}""")),
                Triple("/plugin-previews", "POST", json("""{"url": "https://example.com/a.wasm"}""")),
            ),
            seen.map { Triple(it.path, it.method, it.body) },
        )
    }

    @Test
    fun `a preview reads requirements and each provider's needs`() = runTest {
        val send = send { request ->
            200 to if (request.url.encodedPath.endsWith("/plugin-previews")) {
                """{"sha256": "abc", "imports": ["fleet:providers/roles@0.0.0"], "schema": {},
                    "providers": [{"name": "work", "current": {"roles": "read"}, "proposed": {"blobs": true}}, {"name": "old", "error": "Bad"}]}"""
            } else {
                """{"requirements": {"tool_calls": true, "process": false}}"""
            }
        }
        assertEquals(json("""{"tool_calls": true, "process": false}"""), previewProvider(send, "tasks", JsonObject(emptyMap()), null))
        val preview = previewPlugin(send, "oci://example/custom", "custom")
        assertEquals(
            listOf(
                UpgradeEntry("work", current = json("""{"roles": "read"}"""), proposed = json("""{"blobs": true}""")),
                UpgradeEntry("old", error = "Bad"),
            ),
            preview.providers,
        )
    }

    @Test
    fun `hides management when Fleet has no plugins endpoint`() = runTest {
        val send = send { 404 to """{"error": {"code": "not_found", "message": "Not found"}}""" }
        assertNull(listPlugins(send))
    }

    @Test
    fun `reports other failures to list plugins`() = runTest {
        val send = send { 500 to """{"error": {"code": "internal", "message": "Store unavailable"}}""" }
        assertEquals("Store unavailable", runCatching { listPlugins(send) }.exceptionOrNull()?.message)
    }

    @Test
    fun `lists providers even when plugins fail, and says why`() = runTest {
        val send = send { request ->
            when (request.url.encodedPath.removePrefix("/api")) {
                "/providers" -> 200 to """[{"name": "work", "plugin": "models", "status": "loaded", "capabilities": {}, "version": "1"}]"""
                "/connections" -> 200 to "[]"
                else -> 500 to """{"error": {"code": "internal", "message": "Store unavailable"}}"""
            }
        }
        val lists = loadLists(send)
        assertEquals(listOf("work"), lists.providers.map { it.name })
        assertNull(lists.plugins)
        assertEquals("Could not load plugins. Store unavailable", lists.warning)
        assertEquals(false, lists.managed)
        assertEquals(false, lists.unmanageable)
    }

    @Test
    fun `a Fleet without plugins is read-only without a warning`() = runTest {
        val send = send { request ->
            when (request.url.encodedPath.removePrefix("/api")) {
                "/plugins" -> 404 to """{"error": {"code": "not_found", "message": "Not found"}}"""
                else -> 200 to "[]"
            }
        }
        val lists = loadLists(send)
        assertNull(lists.warning)
        assertEquals(true, lists.unmanageable)
    }

    @Test
    fun `a provider list Fleet cannot give fails the load`() = runTest {
        val send = send { request -> if (request.url.encodedPath.endsWith("/providers")) 500 to "{}" else 200 to "[]" }
        assertThrows(ApiError::class.java) { kotlinx.coroutines.runBlocking { loadLists(send) } }
    }

    @Test
    fun `names are sent as one path segment`() = runTest {
        val send = send()
        deleteProvider(send, "work mail", "1")
        assertEquals("/providers/work%20mail", seen.single().path)
    }
}
