package org.halo.fleet.session

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The base URL of a Fleet API, such as `https://fleet.example.com/api`. */
class ServerAddress private constructor(private val url: HttpUrl) {

    /** The host and any explicit port, for display. */
    val label: String
        get() = if (url.port == HttpUrl.defaultPort(url.scheme)) url.host else "${url.host}:${url.port}"

    /** Whether requests travel unencrypted over a network, exposing the token. */
    val sendsTokenInClear: Boolean
        get() = !url.isHttps && !isLoopback(url.host)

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
        enum class Invalid : Parsed { Missing, UnsupportedScheme, Malformed, HasExtras }
    }

    companion object {
        private val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://")

        /**
         * Reads an address as a person would type it: surrounding space is
         * ignored, HTTPS is assumed without a scheme, and a trailing slash is
         * dropped.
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
            val segments = url.pathSegments.filter(String::isNotEmpty)
            val base = url.newBuilder().encodedPath("/").apply {
                segments.forEach(::addPathSegment)
            }.build()
            return Parsed.Valid(ServerAddress(base))
        }

        private fun isLoopback(host: String): Boolean =
            host == "localhost" || host == "::1" || host.matches(Regex("""127\.\d{1,3}\.\d{1,3}\.\d{1,3}"""))
    }
}
