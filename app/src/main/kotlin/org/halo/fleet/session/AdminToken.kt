package org.halo.fleet.session

/** Why text cannot be a Fleet admin token, matching the server's own rule. */
enum class TokenProblem { Missing, TooShort, UnsupportedCharacters }

private const val MIN_TOKEN_LENGTH = 32
private const val TOKEN_SYMBOLS = "-._~+/="

/** Checks [token], after trimming, against the form Fleet accepts. */
fun tokenProblem(token: String): TokenProblem? = when {
    token.isEmpty() -> TokenProblem.Missing
    !token.all { it.isAsciiLetterOrDigit() || it in TOKEN_SYMBOLS } -> TokenProblem.UnsupportedCharacters
    token.length < MIN_TOKEN_LENGTH -> TokenProblem.TooShort
    else -> null
}

private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
