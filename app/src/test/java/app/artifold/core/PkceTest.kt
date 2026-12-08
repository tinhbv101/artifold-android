package app.artifold.core

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PkceTest {
    @Test fun challengeMatchesRfc7636Vector() {
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test fun verifierIs43UrlSafeCharsAndRandom() {
        val v = Pkce.verifier()
        assertEquals(43, v.length)
        assertTrue(v.matches(Regex("[A-Za-z0-9_-]+")))
        assertNotEquals(v, Pkce.verifier())
    }

    @Test fun startUrlCarriesChallenge() {
        val url = Pkce.startUrl("https://app.example.com".toHttpUrl(), "abc")
        assertEquals("https://app.example.com/auth/mobile/start?code_challenge=abc", url.toString())
    }

    @Test fun codeIsReadOnlyFromArtifoldAuth() {
        assertEquals("x1-Y_2", Pkce.code("artifold://auth?code=x1-Y_2"))
        assertEquals("a b", Pkce.code("artifold://auth?state=1&code=a%20b"))
        assertNull(Pkce.code("artifold://other?code=x"))
        assertNull(Pkce.code("https://auth?code=x"))
        assertNull(Pkce.code("artifold://auth?code="))
        assertNull(Pkce.code("artifold://auth"))
        assertNull(Pkce.code("not a uri"))
    }
}
