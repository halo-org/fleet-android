package org.halo.fleet.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdminTokenTest {

    @Test
    fun `accepts tokens Fleet accepts`() {
        assertNull(tokenProblem("0123456789abcdef0123456789abcdef"))
        assertNull(tokenProblem("A-Za-z0-9._~+/=A-Za-z0-9._~+/=xy"))
    }

    @Test
    fun `explains tokens Fleet would refuse`() {
        assertEquals(TokenProblem.Missing, tokenProblem(""))
        assertEquals(TokenProblem.TooShort, tokenProblem("0123456789abcdef"))
        assertEquals(TokenProblem.UnsupportedCharacters, tokenProblem("0123456789abcdef0123456789abcdef;"))
        assertEquals(TokenProblem.UnsupportedCharacters, tokenProblem("0123456789abcdef 0123456789abcdef"))
        assertEquals(TokenProblem.UnsupportedCharacters, tokenProblem("0123456789abcdef0123456789abcdéf"))
    }
}
