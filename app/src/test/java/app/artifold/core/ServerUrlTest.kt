package app.artifold.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerUrlTest {
    @Test fun acceptsHttpsHostAndKeepsOnlyTheOrigin() {
        assertEquals("https://pages.example.test/", serverUrl("pages.example.test").toString())
        assertEquals("https://pages.example.test/", serverUrl("  https://pages.example.test/a/b?x=1#f ").toString())
        assertEquals("https://pages.example.test:8443/", serverUrl("pages.example.test:8443").toString())
        assertEquals("https://pages.example.test/", serverUrl("HTTPS://Pages.Example.Test").toString())
    }

    @Test fun refusesAnythingElse() {
        assertNull(serverUrl(""))
        assertNull(serverUrl("   "))
        assertNull(serverUrl("http://pages.example.test"))
        assertNull(serverUrl("ftp://pages.example.test"))
        assertNull(serverUrl("https://user:pw@pages.example.test"))
        assertNull(serverUrl("not a host"))
        assertNull(serverUrl("localhost"))
    }
}
