package org.halo.fleet.ui.newagent

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.api.newId
import org.halo.fleet.api.prepareWrite
import org.halo.fleet.form.ChoiceControl
import org.halo.fleet.form.FieldDefinition
import org.halo.fleet.form.FieldForm
import org.halo.fleet.form.FormRead
import org.halo.fleet.form.GroupControl
import org.halo.fleet.form.OptionsControl
import org.halo.fleet.form.TextControl
import org.halo.fleet.form.ToggleControl
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.halo.fleet.sync.RoleList
import org.halo.fleet.sync.Roles
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Creates an agent with every kind of parameter on a running Fleet sandbox.
 * Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it. It needs a role
 * named `showcase` with the parameters these fields fill.
 */
class NewAgentSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `Fleet accepts the parameters a form reads`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val roles = Roles(read = { api.request(session, it) })
        roles.load()
        val role = (roles.list.value as RoleList.Loaded).offered.find { it.name == "showcase" }
        assumeTrue("The sandbox has no showcase role", role != null)
        val form = FieldForm(role!!.parameters.map { (name, definition) -> FieldDefinition.fromJson(name, definition) })
        fun control(name: String) = form.fields.single { it.name == name }.control
        (control("effort") as ChoiceControl).select(0)
        (control("verbose") as ToggleControl).toggle(true)
        (control("max_steps") as TextControl).edit("5")
        (control("allowed") as TextControl).edit("helper\nassistant")
        (control("access") as OptionsControl).check(0, true)
        ((control("server") as GroupControl).fields.first().control as TextControl).edit("example.com")
        val parameters = (form.read() as FormRead.Values).values
        assertEquals(
            """{"access":["read"],"allowed":["helper","assistant"],"effort":"low","max_steps":5,""" +
                """"server":{"host":"example.com"},"verbose":true}""",
            parameters.toString(),
        )

        val id = newId()
        api.write(
            session,
            prepareWrite(
                "/agents",
                buildJsonObject {
                    put("id", id)
                    put("role", role.name)
                    put("parameters", parameters)
                    put("title", "Android parameters test")
                },
            ),
        )
        api.request(session, "/agents/$id", method = "DELETE")
        println("Sandbox: created and deleted $id with $parameters")
    }
}
