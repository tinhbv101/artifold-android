package app.artifold.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

class ShareInTest {
    private val server = MockWebServer()
    private lateinit var api: ApiClient

    @Before fun setUp() {
        server.start()
        api = ApiClient(server.url("/"), MemoryTokenStore("t1"))
    }

    @After fun tearDown() = server.shutdown()

    @Test fun liveUrlsFromFrameUrl() {
        val frame = "https://c.example.test/t/abc.def/index.html"
        assertEquals("https://c.example.test/t/abc.def/_live/stream", LiveBoard.streamUrl(frame).toString())
        assertEquals("https://c.example.test/t/lt.1/_live/ops", LiveBoard.opsUrl(frame, "lt.1").toString())
    }

    @Test fun placementGoesRightOfContent() {
        val snap = ApiClient.json.decodeFromString<List<LiveRecord>>(
            """[{"coll":"elements","id":"a","data":{"type":"shape","x":10,"y":50,"w":100,"h":40}},
                {"coll":"elements","id":"b","data":{"type":"text","x":300,"y":-20}},
                {"coll":"elements","id":"c","data":{"type":"arrow","from":"a","to":"b"}},
                {"coll":"meta","id":"board","data":{"order":["a"]}},
                {"coll":"elements","id":"d","deleted":true}]""",
        )
        assertEquals(500.0 to -20.0, LiveBoard.placement(snap))
        assertEquals(0.0 to 0.0, LiveBoard.placement(emptyList()))
    }

    @Test fun stickyAndImageElements() {
        val s = LiveBoard.sticky("Xin chào", 1.0, 2.0)
        assertEquals("shape", s["type"]!!.jsonPrimitive.content)
        assertEquals("rounded", s["kind"]!!.jsonPrimitive.content)
        assertEquals("yellow", s["color"]!!.jsonPrimitive.content)
        assertEquals("Xin chào", s["text"]!!.jsonPrimitive.content)
        val i = LiveBoard.image("data:image/jpeg;base64,AA", 960, 480, 5.0, 6.0)
        assertEquals("image", i["type"]!!.jsonPrimitive.content)
        assertEquals("480", i["w"]!!.jsonPrimitive.content)
        assertEquals("240", i["h"]!!.jsonPrimitive.content)
        assertTrue(Regex("^[A-Za-z0-9_.~:@+-]{1,40}$").matches(LiveBoard.newId()))
    }

    @Test fun addToBoardUsesLiveTokenWithoutBearer() = runTest {
        val frame = server.url("/t/ctok/index.html").toString()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/v1/pages/b1/frame-url" -> MockResponse().setBody("""{"url":"$frame","refresh_after_ms":1000}""")
                "/t/ctok/_live/stream" -> MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody("event: hello\ndata: {\"seq\":4,\"liveToken\":\"ltok\",\"snapshot\":[{\"coll\":\"elements\",\"id\":\"a\",\"data\":{\"x\":0,\"y\":10,\"w\":100}}]}\n\n")
                "/t/ltok/_live/ops" -> MockResponse().setBody("""{"seq":5,"skipped":[]}""")
                else -> MockResponse().setResponseCode(404)
            }
        }
        api.addToBoard("b1") { x, y -> LiveBoard.sticky("hi", x, y) }
        assertEquals("Bearer t1", server.takeRequest().getHeader("Authorization"))
        val stream = server.takeRequest()
        assertEquals("/t/ctok/_live/stream", stream.path)
        assertNull(stream.getHeader("Authorization"))
        val ops = server.takeRequest()
        assertEquals("POST", ops.method)
        assertNull(ops.getHeader("Authorization"))
        val body = ApiClient.json.decodeFromString<JsonObject>(ops.body.readUtf8())
        val op = body["ops"]!!.jsonArray.single().jsonObject
        assertEquals("set", op["op"]!!.jsonPrimitive.content)
        assertEquals("elements", op["coll"]!!.jsonPrimitive.content)
        assertEquals("140", op["data"]!!.jsonObject["x"]!!.jsonPrimitive.content.substringBefore('.'))
        assertEquals("10", op["data"]!!.jsonObject["y"]!!.jsonPrimitive.content.substringBefore('.'))
        assertTrue(body["client_batch_id"]!!.jsonPrimitive.content.isNotEmpty())
    }

    @Test fun addToBoardReportsServerRefusal() = runTest {
        val frame = server.url("/t/ctok/index.html").toString()
        server.enqueue(MockResponse().setBody("""{"url":"$frame","refresh_after_ms":1000}"""))
        server.enqueue(MockResponse().setBody("event: hello\ndata: {\"seq\":1,\"liveToken\":\"ltok\"}\n\n"))
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"bạn chỉ có quyền xem"}"""))
        try {
            api.addToBoard("b1") { x, y -> LiveBoard.sticky("hi", x, y) }
            fail()
        } catch (e: ApiException) {
            assertEquals(403, e.status)
            assertEquals("bạn chỉ có quyền xem", e.message)
        }
    }

    @Test fun helloWithoutLiveTokenFails() = runTest {
        val frame = server.url("/t/ctok/index.html").toString()
        server.enqueue(MockResponse().setBody("""{"url":"$frame","refresh_after_ms":1000}"""))
        server.enqueue(MockResponse().setBody("event: hello\ndata: {\"seq\":1}\n\n"))
        try {
            api.addToBoard("b1") { x, y -> LiveBoard.sticky("hi", x, y) }
            fail()
        } catch (e: ApiException) {
            assertEquals(403, e.status)
        }
    }

    @Test fun fitJpegStaysUnderDataUrlLimit() {
        val tried = mutableListOf<Triple<Int, Int, Int>>()
        val fit = fitJpeg(4000, 3000) { w, h, q ->
            tried += Triple(w, h, q)
            ByteArray(w * h * q / 100 / 4)
        }!!
        assertTrue(dataUrl(fit.bytes).length <= MAX_IMAGE_DATA_URL)
        assertEquals(1600, tried.first().first)
        assertEquals(1200, tried.first().second)
        assertTrue(fit.width <= 1600 && fit.width * 3 == fit.height * 4)
        assertTrue(dataUrl(fit.bytes).startsWith("data:image/jpeg;base64,"))
    }

    @Test fun fitJpegGivesUpWhenNothingFits() {
        assertNull(fitJpeg(100, 100) { _, _, _ -> ByteArray(MAX_IMAGE_DATA_URL) })
    }

    @Test fun smallImageKeepsSizeAndFirstQuality() {
        val fit = fitJpeg(300, 200) { _, _, _ -> ByteArray(1000) }!!
        assertEquals(300, fit.width)
        assertEquals(200, fit.height)
    }

    @Test fun textPageEscapesAndTitlesFromFirstLine() {
        val (title, file) = textPage("\n  Kế hoạch <Q4> & \"mục tiêu\"\nDòng 2")
        assertEquals("Kế hoạch <Q4> & \"mục tiêu\"", title)
        assertEquals("index.html", file.path)
        val html = file.bytes.decodeToString()
        assertTrue(html.contains("Kế hoạch &lt;Q4&gt; &amp; &quot;mục tiêu&quot;"))
        assertTrue(html.contains("Dòng 2"))
        assertFalse(html.contains("<Q4>"))
        assertEquals("Shared note", textPage("   ").first)
        assertEquals(80, textPage("x".repeat(200)).first.length)
    }

    @Test fun onlyForeignContentUrisAreShared() {
        assertTrue(acceptsSharedStream("content", "com.other.files", "app.artifold"))
        assertFalse(acceptsSharedStream("file", "", "app.artifold"))
        assertFalse(acceptsSharedStream("content", "app.artifold.files", "app.artifold"))
        assertFalse(acceptsSharedStream("CONTENT", "app.artifold.files", "app.artifold"))
        assertFalse(acceptsSharedStream(null, null, "app.artifold"))
    }
}
