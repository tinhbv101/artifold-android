package app.artifold.core

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.Instant

class ApiClientTest {
    private val server = MockWebServer()
    private val tokens = MemoryTokenStore("t1")
    private var unauthorizedCalls = 0
    private lateinit var api: ApiClient

    private val pageJson = """{"id":"p1","title":"Hello","version":3,"owner":{"email":"a@x.com","name":"Ann"},
        "role":"owner","visibility":"team","pinned":true,"deleted_at":null,
        "updated_at":"2026-12-07T10:00:00Z","thumb_url":"https://c.example.com/t/x/index.html","extra":1}"""

    @Before fun setUp() {
        server.start()
        api = ApiClient(server.url("/"), tokens) { unauthorizedCalls++ }
    }

    @After fun tearDown() = server.shutdown()

    private fun enqueue(body: String, code: Int = 200) =
        server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    @Test fun decodesPageListAndSendsBearer() = runTest {
        enqueue("""{"pages":[$pageJson,{"id":"p2","title":"T","version":1,"owner":{"email":"b@x.com","name":""},
            "role":"viewer","visibility":"private","pinned":false,"deleted_at":"2026-12-07T10:00:00.123456Z",
            "updated_at":"2026-12-07T09:00:00.5Z","thumb_url":null}]}""")
        val pages = api.pages(PageTab.Trash, "a b")
        val req = server.takeRequest()
        assertEquals("/api/v1/pages?tab=trash&q=a%20b", req.path)
        assertEquals("Bearer t1", req.getHeader("Authorization"))
        assertNull(req.getHeader("Cookie"))
        assertEquals(2, pages.size)
        assertEquals(Role.Owner, pages[0].role)
        assertEquals(Visibility.Team, pages[0].visibility)
        assertEquals(Instant.parse("2026-12-07T10:00:00Z"), pages[0].updatedAt)
        assertEquals("Ann", pages[0].owner.display)
        assertEquals("b@x.com", pages[1].owner.display)
        assertNull(pages[1].thumbUrl)
        assertEquals(Instant.parse("2026-12-07T10:00:00.123456Z"), pages[1].deletedAt)
        assertFalse(pages[1].canEdit)
        assertTrue(pages[0].canEdit)
    }

    @Test fun decodesThumbRevAndKeysCacheByIt() = runTest {
        enqueue("""{"pages":[${pageJson.dropLast(1)},"kind":"board","thumb_rev":1765360000},$pageJson]}""")
        val pages = api.pages(PageTab.Mine, "")
        assertEquals(1765360000L, pages[0].thumbRev)
        assertEquals("p1@3@1765360000", pages[0].thumbKey)
        assertEquals(0L, pages[1].thumbRev)
        assertEquals("p1@3@0", pages[1].thumbKey)
    }

    @Test fun decodesFlatPageDetail() = runTest {
        enqueue(pageJson.dropLast(1) + ""","frame_url":"https://c.example.com/t/abc/index.html","refresh_after_ms":600000}""")
        val d = api.page("p1")
        assertEquals("/api/v1/pages/p1", server.takeRequest().path)
        assertEquals("Hello", d.page.title)
        assertEquals("https://c.example.com/t/abc/index.html", d.frameUrl)
        assertEquals(600000L, d.refreshAfterMs)
    }

    @Test fun unauthorizedClearsTokenAndNotifies() = runTest {
        enqueue("""{"error":"unauthorized"}""", 401)
        try {
            api.me(); fail()
        } catch (e: UnauthorizedException) {
        }
        assertNull(tokens.token)
        assertEquals(1, unauthorizedCalls)
    }

    @Test fun staleUnauthorizedKeepsNewerToken() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                tokens.token = "t2" // signed in again while the old request was in flight
                return MockResponse().setResponseCode(401)
            }
        }
        try {
            api.me(); fail()
        } catch (e: UnauthorizedException) {
        }
        assertEquals("t2", tokens.token)
        assertEquals(0, unauthorizedCalls)
    }

    @Test fun serverErrorCarriesMessage() = runTest {
        enqueue("""{"error":"only the owner can do that"}""", 403)
        try {
            api.trash("p1"); fail()
        } catch (e: ApiException) {
            assertEquals(403, e.status)
            assertEquals("only the owner can do that", e.message)
        }
        val req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals(0, unauthorizedCalls)
        assertEquals("t1", tokens.token)
    }

    @Test fun emailIsOneEncodedPathSegment() = runTest {
        enqueue("", 204)
        api.unshare("p1", "a/b?c#d@x.com")
        assertEquals("/api/v1/pages/p1/shares/a%2Fb%3Fc%23d@x.com", server.takeRequest().path)
    }

    @Test fun exchangePostsCodeAndVerifier() = runTest {
        tokens.token = null
        enqueue("""{"token":"new","user":{"id":7,"email":"a@x.com","name":"Ann","avatar_url":"","is_admin":true}}""")
        val out = api.exchange("c1", "v1")
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/auth/token", req.path)
        assertNull(req.getHeader("Authorization"))
        assertEquals("""{"code":"c1","code_verifier":"v1"}""", req.body.readUtf8())
        assertEquals("new", out.token)
        assertTrue(out.user.isAdmin)
    }

    @Test fun multipartKeepsRelativePaths() = runTest {
        enqueue(pageJson, 201)
        api.newVersion("p1", 3, "New", listOf(UploadFile("index.html", "<h1>".toByteArray()), UploadFile("css/app.css", "a{}".toByteArray())))
        val req = server.takeRequest()
        assertEquals("/api/v1/pages/p1/versions", req.path)
        val body = req.body.readUtf8()
        assertTrue(body.contains("name=\"base_version\"\r\nContent-Length: 1\r\n\r\n3") || body.contains("name=\"base_version\"\r\n\r\n3"))
        assertTrue(body.contains("name=\"title\""))
        assertTrue(body.contains("name=\"files\"; filename=\"css/app.css\""))
        assertTrue(body.contains("name=\"files\"; filename=\"index.html\""))
    }

    @Test fun decodesKeysAndWhitelist() = runTest {
        enqueue("""{"keys":[{"id":1,"name":"Laptop","prefix":"tp_ab","created_at":"2026-12-07T10:00:00Z","last_used_at":null,"revoked_at":"2026-12-07T11:00:00Z"}]}""")
        val keys = api.keys()
        assertEquals("tp_ab", keys[0].prefix)
        assertNull(keys[0].lastUsedAt)
        assertEquals(Instant.parse("2026-12-07T11:00:00Z"), keys[0].revokedAt)

        enqueue("""{"key":"tp_secret","item":{"id":2,"name":"CI","prefix":"tp_cd","created_at":"2026-12-07T10:00:00Z","last_used_at":null,"revoked_at":null}}""", 201)
        assertEquals("tp_secret", api.createKey("CI").key)

        enqueue("""{"allowed":[{"email":"a@x.com","added_at":"2026-12-07T10:00:00Z"}],"admin_email":"a@x.com"}""")
        val m = api.members()
        assertEquals("a@x.com", m.adminEmail)
        assertEquals(1, m.allowed.size)
    }

    @Test fun decodesSharingAndComments() = runTest {
        enqueue("""{"shares":[{"email":"b@x.com","role":"editor"}],"team_role":"none","public_url":null}""")
        val s = api.sharing("p1")
        assertEquals("none", s.teamRole)
        assertNull(s.publicUrl)

        enqueue("""{"comments":[{"id":5,"body":"Hi","created_at":"2026-12-07T10:00:00Z","author":{"email":"b@x.com","name":"Bo"},"can_delete":true}]}""")
        assertTrue(api.comments("p1")[0].canDelete)
    }

    @Test fun decodesKindAndExportUrl() = runTest {
        enqueue("""{"pages":[$pageJson,""" + pageJson.dropLast(1) +
            ""","id":"s1","kind":"sheet","export_url":"${server.url("/api/v1/pages/s1/export.xlsx")}"}]}""")
        val pages = api.pages(PageTab.Mine)
        assertNull(pages[0].kind)
        assertNull(pages[0].exportUrl)
        assertNull(pages[0].kindLabel)
        assertEquals("sheet", pages[1].kind)
        assertEquals("Sheet", pages[1].kindLabel)
        assertEquals(server.url("/api/v1/pages/s1/export.xlsx").toString(), pages[1].exportUrl)
    }

    @Test fun kindLabels() {
        fun label(kind: String?) = ApiClient.json.decodeFromString<Page>(
            pageJson.dropLast(1) + (if (kind == null) "}" else ""","kind":"$kind"}"""),
        ).kindLabel
        assertEquals("Whiteboard", label("board"))
        assertEquals("Sheet", label("sheet"))
        assertEquals("Design", label("design"))
        assertNull(label("other"))
        assertNull(label(null))
    }

    @Test fun exportReturnsBytesWithBearer() = runTest {
        val bytes = byteArrayOf(0x50, 0x4b, 0x03, 0x04, 0xff.toByte(), 0x00, 0x80.toByte())
        server.enqueue(MockResponse().setBody(okio.Buffer().write(bytes)))
        val out = api.download(server.url("/api/v1/pages/s1/export.xlsx").toString())
        val req = server.takeRequest()
        assertEquals("/api/v1/pages/s1/export.xlsx", req.path)
        assertEquals("Bearer t1", req.getHeader("Authorization"))
        assertTrue(bytes.contentEquals(out))
    }

    @Test fun exportShowsBusyAndHeavyMessages() = runTest {
        val url = server.url("/api/v1/pages/s1/export.xlsx").toString()
        enqueue("""{"error":"export busy, try again"}""", 503)
        try { api.download(url); fail() } catch (e: ApiException) { assertEquals("export busy, try again", e.message) }
        enqueue("""{"error":"sheet too heavy to export"}""", 422)
        try { api.download(url); fail() } catch (e: ApiException) { assertEquals("sheet too heavy to export", e.message) }
    }

    @Test fun downloadRefusesOtherOrigins() = runTest {
        try { api.download("https://evil.example.com/api/v1/pages/s1/export.xlsx"); fail() } catch (_: IllegalArgumentException) {}
        val sameHostOtherPort = server.url("/").newBuilder().port(server.port + 1).build().toString()
        try { api.download(sameHostOtherPort); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(0, server.requestCount)
    }

    @Test fun thumbnailSendsNoBearerOrCookie() = runTest {
        server.enqueue(MockResponse().setBody(okio.Buffer().write(byteArrayOf(1, 2, 3))))
        assertTrue(byteArrayOf(1, 2, 3).contentEquals(api.thumbnail(server.url("/t/p1/_thumb.jpg?sig=x").toString())))
        val req = server.takeRequest()
        assertNull(req.getHeader("Authorization"))
        assertNull(req.getHeader("Cookie"))
        assertEquals("/t/p1/_thumb.jpg?sig=x", req.path)
    }

    @Test fun thumbnailFailuresAreNull() = runTest {
        enqueue("missing", 404)
        assertNull(api.thumbnail(server.url("/t/a.jpg").toString()))
        enqueue("gone", 401)
        assertNull(api.thumbnail(server.url("/t/b.jpg").toString()))
        assertEquals("t1", tokens.token) // a content-origin 401 is not a session end
        assertEquals(0, unauthorizedCalls)
        assertNull(api.thumbnail("not a url"))
        assertNull(api.thumbnail("file:///etc/hosts"))
        assertEquals(2, server.requestCount)
    }

    @Test fun thumbnailOverSizeCapIsNull() = runTest {
        server.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(ApiClient.THUMB_MAX_BYTES + 1))))
        assertNull(api.thumbnail(server.url("/t/big.jpg").toString()))
        server.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(ApiClient.THUMB_MAX_BYTES))))
        assertEquals(ApiClient.THUMB_MAX_BYTES, api.thumbnail(server.url("/t/max.jpg").toString())?.size)
    }
}
