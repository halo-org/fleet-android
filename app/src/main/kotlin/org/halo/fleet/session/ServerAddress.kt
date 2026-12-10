package org.halo.fleet.session

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The base URL of a Fleet API, such as `https://fleet.example.com/api`. */
class ServerAddress private constructor(private val url: HttpUrl) {

    /** The host and any explicit port, for display. */
    val label: String
        get() = if (url.port == HttpUrl.defaultPort(url.scheme)) url.host else "${url.host}:${url.port}"

    /** The scheme, host and any explicit port, as an `Origin` header gives them. */
    val origin: String
        get() = url.newBuilder().encodedPath("/").build().toString().removeSuffix("/")

    /** Whether requests travel unencrypted over a network, exposing the token. */
    val sendsTokenInClear: Boolean
        get() = !url.isHttps && !isLoopback(url.host)

    /**
     * Whether Fleet may be on a local network, which Android lets the app
     * reach only with permission. A Tailscale name travels over a VPN,
     * which Android does not count as local.
     */
    val onLocalNetwork: Boolean
        get() = isLocal(url.host) && !isLoopback(url.host) && !url.host.endsWith(".ts.net")

    /** Resolves an API path as Fleet Web writes it, such as `/agents?limit=100`, already encoded. */
    fun endpoint(path: String): HttpUrl = url.newBuilder()
        .addEncodedPathSegments(path.substringBefore('?').removePrefix("/"))
        .encodedQuery(path.substringAfter('?', "").ifEmpty { null })
        .build()

    override fun equals(other: Any?) = other is ServerAddress && other.url == url

    override fun hashCode() = url.hashCode()

    override fun toString() = url.toString().removeSuffix("/")

    sealed interface Parsed {
        data class Valid(val address: ServerAddress) : Parsed
        enum class Invalid : Parsed { Missing, UnsupportedScheme, Malformed, HasExtras, CleartextOutsideLocalNetwork }
    }

    companion object {
        private val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://")

        /**
         * Reads an address as a person would type it: surrounding space is
         * ignored, HTTPS is assumed without a scheme, and a trailing slash is
         * dropped. Typing `http://` chooses cleartext, which is allowed only
         * on this device or a local network.
         */
        fun parse(input: String): Parsed {
            val text = input.trim()
            if (text.isEmpty()) return Parsed.Invalid.Missing
            val typedScheme = scheme.find(text)?.groupValues?.get(1)?.lowercase()
            if (typedScheme != null && typedScheme != "http" && typedScheme != "https") {
                return Parsed.Invalid.UnsupportedScheme
            }
            if (text.any(Char::isWhitespace)) return Parsed.Invalid.Malformed
            val url = (if (typedScheme == null) "https://$text" else text).toHttpUrlOrNull()
                ?: return Parsed.Invalid.Malformed
            if (url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.query != null || url.fragment != null
            ) {
                return Parsed.Invalid.HasExtras
            }
            if (!url.isHttps && !isLocal(url.host)) return Parsed.Invalid.CleartextOutsideLocalNetwork
            val segments = url.pathSegments.filter(String::isNotEmpty)
            val base = url.newBuilder().encodedPath("/").apply {
                segments.forEach(::addPathSegment)
            }.build()
            return Parsed.Valid(ServerAddress(base))
        }

        private fun isLoopback(host: String): Boolean =
            host == "localhost" || host == "::1" || host.matches(Regex("""127\.\d{1,3}\.\d{1,3}\.\d{1,3}"""))

        /**
         * Whether [host] is on this device or a local network: a private,
         * shared (as Tailscale uses) or link-local address, a name without
         * dots, or a name under a suffix kept for local networks.
         */
        private fun isLocal(host: String): Boolean {
            if (isLoopback(host)) return true
            val ipv4 = host.split('.').map { it.toIntOrNull() }
            if (ipv4.size == 4 && ipv4.all { it != null && it in 0..255 }) {
                val a = ipv4[0]!!
                val b = ipv4[1]!!
                return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                    (a == 169 && b == 254) || (a == 100 && b in 64..127)
            }
            if (':' in host) {
                val first = host.substringBefore(':').ifEmpty { "0" }.toIntOrNull(16) ?: return false
                return first and 0xfe00 == 0xfc00 || first and 0xffc0 == 0xfe80
            }
            return '.' !in host || LOCAL_SUFFIXES.any { host.endsWith(it) }
        }

        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal", ".localhost", ".ts.net")
    }
}
