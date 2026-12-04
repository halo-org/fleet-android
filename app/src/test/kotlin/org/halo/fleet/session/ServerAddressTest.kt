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
}
