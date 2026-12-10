package org.halo.fleet.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {

    private fun valid(input: String): ServerAddress {
        val parsed = ServerAddress.parse(input)
        check(parsed is ServerAddress.Parsed.Valid) { "$input gave $parsed" }
        return parsed.address
    }

    @Test
    fun `assumes https when no scheme is typed`() {
        assertEquals("https://fleet.example.com", valid("fleet.example.com").toString())
    }

    @Test
    fun `trims space and trailing slashes and lowercases the host`() {
        assertEquals("https://fleet.example.com/api", valid("  HTTPS://Fleet.Example.com/api/ \n").toString())
        assertEquals("https://fleet.example.com", valid("https://fleet.example.com/").toString())
    }

    @Test
    fun `keeps a path prefix and port`() {
        val address = valid("http://192.168.1.20:3000/api")
        assertEquals("http://192.168.1.20:3000/api", address.toString())
        assertEquals("192.168.1.20:3000", address.label)
    }

    @Test
    fun `labels a default port by host alone`() {
        assertEquals("fleet.example.com", valid("https://fleet.example.com:443/api").label)
    }

    @Test
    fun `places endpoints under the path prefix`() {
        assertEquals("https://fleet.example.com/api/roles", valid("fleet.example.com/api/").endpoint("roles").toString())
        assertEquals("https://fleet.example.com/roles", valid("fleet.example.com").endpoint("roles").toString())
        assertEquals(
            "https://fleet.example.com/api/agents/12/events?direction=backward&limit=100",
            valid("fleet.example.com/api").endpoint("/agents/12/events?direction=backward&limit=100").toString(),
        )
    }

    @Test
    fun `rejects what is not an http address`() {
        assertEquals(ServerAddress.Parsed.Invalid.Missing, ServerAddress.parse("   "))
        assertEquals(ServerAddress.Parsed.Invalid.UnsupportedScheme, ServerAddress.parse("ftp://fleet.example.com"))
        assertEquals(ServerAddress.Parsed.Invalid.Malformed, ServerAddress.parse("fleet example.com"))
        assertEquals(ServerAddress.Parsed.Invalid.Malformed, ServerAddress.parse("https://"))
        assertEquals(ServerAddress.Parsed.Invalid.HasExtras, ServerAddress.parse("https://fleet.example.com/?a=1"))
        assertEquals(ServerAddress.Parsed.Invalid.HasExtras, ServerAddress.parse("https://fleet.example.com/#top"))
        assertEquals(ServerAddress.Parsed.Invalid.HasExtras, ServerAddress.parse("https://me:secret@fleet.example.com"))
    }

    @Test
    fun `warns about cleartext only off this device`() {
        assertTrue(valid("http://192.168.1.20:1337").sendsTokenInClear)
        assertTrue(valid("http://fleet.lan").sendsTokenInClear)
        assertFalse(valid("http://127.0.0.1:1337").sendsTokenInClear)
        assertFalse(valid("http://localhost:3000/api").sendsTokenInClear)
        assertFalse(valid("http://[::1]:1337").sendsTokenInClear)
        assertFalse(valid("https://192.168.1.20").sendsTokenInClear)
    }

    @Test
    fun `needs the local network for local addresses other than this device`() {
        assertTrue(valid("http://192.168.1.20:1337").onLocalNetwork)
        assertTrue(valid("https://fleet.lan").onLocalNetwork)
        assertFalse(valid("https://box.tail1234.ts.net").onLocalNetwork)
        assertFalse(valid("http://localhost:3000").onLocalNetwork)
        assertFalse(valid("http://127.0.0.1").onLocalNetwork)
        assertFalse(valid("https://fleet.example.com").onLocalNetwork)
    }

    @Test
    fun `allows cleartext only on this device or a local network`() {
        for (local in listOf(
            "http://10.0.0.5", "http://172.20.1.1:1337", "http://192.168.1.20", "http://169.254.1.1",
            "http://100.101.102.103", "http://[fd12::1]", "http://[fe80::1]", "http://fleet-box",
            "http://fleet.local", "http://fleet.lan", "http://box.home.arpa", "http://box.tail1234.ts.net",
        )) {
            valid(local)
        }
        for (public in listOf("http://fleet.example.com", "http://8.8.8.8", "http://172.32.0.1", "http://[2001:db8::1]", "fleet.example.com.lan.evil.com")) {
            val parsed = ServerAddress.parse(if (public.startsWith("http")) public else "http://$public")
            assertEquals(public, ServerAddress.Parsed.Invalid.CleartextOutsideLocalNetwork, parsed)
        }
        valid("https://fleet.example.com")
    }
}
