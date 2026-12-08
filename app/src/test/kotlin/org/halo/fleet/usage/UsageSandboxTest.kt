package org.halo.fleet.usage

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.halo.fleet.api.FleetApi
import org.halo.fleet.session.ServerAddress
import org.halo.fleet.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.ZoneId

/**
 * Reads usage from a running Fleet sandbox with `GET /usage`, Fleet #81.
 * Set FLEET_SANDBOX_URL and FLEET_SANDBOX_TOKEN to run it.
 */
class UsageSandboxTest {

    private val url: String? = System.getenv("FLEET_SANDBOX_URL")

    @Test
    fun `Fleet answers every period, across daylight saving changes too`() = runBlocking {
        assumeTrue("FLEET_SANDBOX_URL is not set", url != null)
        val server = (ServerAddress.parse(url!!) as ServerAddress.Parsed.Valid).address
        val session = Session(server, System.getenv("FLEET_SANDBOX_TOKEN").orEmpty())
        val api = FleetApi(lazyOf(OkHttpClient()))
        val paths = mutableListOf<String>()
        val reader = UsageReader(read = { path -> paths += path; api.request(session, path) })

        reader.find()
        assertTrue(reader.available.value)

        // New York's offset changes within a year, so the year is read in parts.
        val zone = ZoneId.of("America/New_York")
        val now = System.currentTimeMillis()
        for (period in Period.entries) {
            val data = reader.read(period, now, zone)
            val rows = checkNotNull(data.rows)
            assertTrue(rows.all { it.bucket in data.buckets.indices })
            val view = presentUsage(data, Dimension.Model, null, mapOf(Dimension.Model to HashMap(), Dimension.Role to HashMap()))
            assertEquals(rows.sumOf { it.input + it.output }, view.sum?.tokens ?: 0L)
        }
        assertTrue(paths.count { it.startsWith("/usage?") } > Period.entries.size + 1)
    }
}
