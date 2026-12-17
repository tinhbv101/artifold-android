package app.artifold.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

// runBlocking, not runTest: the timeout must run on real time against a real socket.
class PushRegistrarTest {
    private val server = MockWebServer()
    private lateinit var api: ApiClient

    private class FakeTokens(var current: String? = "tok-1") : PushTokens {
        var deletes = 0
        override suspend fun token() = current
        override suspend fun delete() { deletes++; current = null }
    }

    @Before fun setUp() {
        server.start()
        api = ApiClient(server.url("/"), MemoryTokenStore("t1"))
    }

    @After fun tearDown() = server.shutdown()

    private fun ok() = server.enqueue(MockResponse().setResponseCode(204))

    @Test fun skipsWhenServerHasNoFcm() = runBlocking {
        val r = PushRegistrar(FakeTokens())
        r.register(api, listOf("apns"))
        r.register(api, emptyList())
        assertEquals(0, server.requestCount)
    }

    @Test fun skipsWhenFirebaseIsNotConfigured() = runBlocking {
        val r = PushRegistrar(null)
        r.register(api, listOf("fcm"))
        r.unregister(api)
        assertEquals(0, server.requestCount)
    }

    @Test fun registersOncePerToken() = runBlocking {
        val tokens = FakeTokens()
        val r = PushRegistrar(tokens)
        ok(); ok()
        r.register(api, listOf("fcm"))
        r.register(api, listOf("fcm"))
        r.register(api, listOf("fcm"), "tok-1")
        assertEquals(1, server.requestCount)
        assertEquals("""{"platform":"fcm","token":"tok-1"}""", server.takeRequest().body.readUtf8())
        r.register(api, listOf("fcm"), "tok-2")
        assertEquals("""{"platform":"fcm","token":"tok-2"}""", server.takeRequest().body.readUtf8())
        assertEquals(2, server.requestCount)
    }

    @Test fun failedRegisterIsRetriedNextTime() = runBlocking {
        val r = PushRegistrar(FakeTokens())
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"push via fcm is not enabled"}"""))
        ok()
        r.register(api, listOf("fcm"))
        r.register(api, listOf("fcm"))
        assertEquals(2, server.requestCount)
    }

    @Test fun signOutDeletesServerRowThenLocalToken() = runBlocking {
        val tokens = FakeTokens()
        val r = PushRegistrar(tokens)
        ok(); ok(); ok()
        r.register(api, listOf("fcm"))
        server.takeRequest()
        r.unregister(api)
        val del = server.takeRequest()
        assertEquals("DELETE", del.method)
        assertEquals("/api/v1/push/devices", del.path)
        assertEquals("""{"platform":"fcm","token":"tok-1"}""", del.body.readUtf8())
        assertEquals(1, tokens.deletes)
        // A later sign-in registers again, even with the same token.
        tokens.current = "tok-1"
        r.register(api, listOf("fcm"))
        assertEquals("POST", server.takeRequest().method)
    }

    @Test fun serverChangeOnlyDeletesLocalToken() = runBlocking {
        val tokens = FakeTokens()
        val r = PushRegistrar(tokens)
        r.unregister(null)
        assertEquals(0, server.requestCount)
        assertEquals(1, tokens.deletes)
    }

    @Test fun unregisterIsBestEffortWithTimeout() = runBlocking {
        val tokens = FakeTokens()
        val r = PushRegistrar(tokens, timeoutMs = 200)
        ok()
        r.register(api, listOf("fcm"))
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(204).setHeadersDelay(5, TimeUnit.SECONDS))
        val started = System.nanoTime()
        r.unregister(api)
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(3))
        assertEquals(1, tokens.deletes)
        ok()
        server.enqueue(MockResponse().setResponseCode(500))
        tokens.current = "tok-1"
        r.register(api, listOf("fcm"))
        r.unregister(api) // a 500 must not throw
        assertEquals(2, tokens.deletes)
    }

    private class HangingTokens : PushTokens {
        val asked = CompletableDeferred<Unit>()
        override suspend fun token(): String? { asked.complete(Unit); awaitCancellation() }
        override suspend fun delete() = awaitCancellation()
    }

    @Test(timeout = 10_000) fun signOutIsBoundedWhenTokenCallsHang() = runBlocking {
        val tokens = HangingTokens()
        val r = PushRegistrar(tokens, timeoutMs = 300)
        // A launch-time register stuck in token() must not hold the lock sign-out needs.
        val stuck = launch(Dispatchers.Default) { r.register(api, listOf("fcm")) }
        tokens.asked.await()
        val started = System.nanoTime()
        r.unregister(api)
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(2))
        assertEquals(0, server.requestCount)
        stuck.cancel()
    }

    @Test(timeout = 10_000) fun signOutIsBoundedWhenRegisterPostHangs() = runBlocking {
        val tokens = FakeTokens()
        val r = PushRegistrar(tokens, timeoutMs = 300)
        server.enqueue(MockResponse().setResponseCode(204).setHeadersDelay(10, TimeUnit.SECONDS))
        val stuck = launch(Dispatchers.Default) { r.register(api, listOf("fcm")) }
        server.takeRequest()
        val started = System.nanoTime()
        r.unregister(api)
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(2))
        // The lock wait timed out, but the local token must still die so the server prunes the row.
        assertEquals(1, tokens.deletes)
        stuck.cancel()
        stuck.join()
        // After a sign-out, the next sign-in registers the token FCM hands out again.
        tokens.current = "tok-1"
        ok()
        r.register(api, listOf("fcm"))
        assertEquals("POST", server.takeRequest().method)
    }
}
