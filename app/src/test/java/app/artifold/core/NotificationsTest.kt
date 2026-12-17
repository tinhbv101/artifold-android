package app.artifold.core

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class NotificationsTest {
    private val server = MockWebServer()
    private lateinit var api: ApiClient

    @Before fun setUp() {
        server.start()
        api = ApiClient(server.url("/"), MemoryTokenStore("t1"))
    }

    @After fun tearDown() = server.shutdown()

    private fun enqueue(body: String, code: Int = 200) = server.enqueue(MockResponse().setResponseCode(code).setBody(body))

    private fun note(kind: String, actor: String = "Ann", title: String = "Plan", ref: String = "") =
        Notification(1, kind, "p1", title, actor, ref, Instant.EPOCH, false)

    @Test fun decodesFeedAndSendsPaging() = runTest {
        enqueue("""{"items":[{"id":7,"kind":"mention","page_id":"p1","page_title":"Plan","actor_name":"Ann",
            "ref":"tabc","created_at":"2026-12-11T08:00:00Z","read":false},
            {"id":6,"kind":"share","page_id":"p2","page_title":"Deck","actor_name":"","ref":"",
            "created_at":"2026-12-10T08:00:00.5Z","read":true}],"unread":3}""")
        val feed = api.notifications(before = 9)
        assertEquals("/api/v1/notifications?limit=50&before=9", server.takeRequest().path)
        assertEquals(3, feed.unread)
        assertEquals(2, feed.items.size)
        val a = feed.items[0]
        assertEquals(7L, a.id)
        assertEquals("mention", a.kind)
        assertEquals("p1", a.pageId)
        assertEquals("Plan", a.pageTitle)
        assertEquals("tabc", a.ref)
        assertEquals(Instant.parse("2026-12-11T08:00:00Z"), a.createdAt)
        assertFalse(a.read)
        assertTrue(feed.items[1].read)
    }

    @Test fun firstPageHasNoBefore() = runTest {
        enqueue("""{"items":[],"unread":0}""")
        assertTrue(api.notifications().items.isEmpty())
        assertEquals("/api/v1/notifications?limit=50", server.takeRequest().path)
    }

    @Test fun marksReadByIdsOrAll() = runTest {
        enqueue("""{"unread":2}""")
        enqueue("""{"unread":0}""")
        assertEquals(2, api.markRead(listOf(4L, 5L)))
        val one = server.takeRequest()
        assertEquals("POST", one.method)
        assertEquals("/api/v1/notifications/read", one.path)
        assertEquals("""{"ids":[4,5]}""", one.body.readUtf8())
        assertEquals(0, api.markAllRead())
        assertEquals("""{"all":true}""", server.takeRequest().body.readUtf8())
    }

    @Test fun pageListAndMeCarryUnreadAndPush() = runTest {
        enqueue("""{"pages":[],"unread":4}""")
        assertEquals(4, api.pageList(PageTab.Mine).unread)
        enqueue("""{"id":1,"email":"ann@example.com","name":"Ann","unread":1,"push":["fcm"]}""")
        assertEquals(listOf("fcm"), api.me().push)
        enqueue("""{"id":1,"email":"ann@example.com"}""")
        assertTrue(api.me().push.isEmpty())
    }

    @Test fun pushDeviceRequests() = runTest {
        enqueue("", 204)
        enqueue("", 204)
        api.registerPush("fcm", "tok-1")
        val post = server.takeRequest()
        assertEquals("POST", post.method)
        assertEquals("/api/v1/push/devices", post.path)
        assertEquals("""{"platform":"fcm","token":"tok-1"}""", post.body.readUtf8())
        api.unregisterPush("fcm", "tok-1")
        val del = server.takeRequest()
        assertEquals("DELETE", del.method)
        assertEquals("""{"platform":"fcm","token":"tok-1"}""", del.body.readUtf8())
    }

    @Test fun vietnameseLinePerKind() {
        assertEquals("Ann nhắc bạn trong Plan", note("mention").line)
        assertEquals("Ann trả lời bình luận trong Plan", note("reply").line)
        assertEquals("Ann bình luận trong Plan", note("comment").line)
        assertEquals("Ann chia sẻ Plan với bạn", note("share").line)
        assertEquals("Ai đó nhắc bạn trong Plan", note("mention", actor = "").line)
        assertEquals("Ai đó bình luận trong Plan", note("comment", actor = "  ").line)
    }

    @Test fun refFragments() {
        assertEquals("thread=abc", refFragment("tabc"))
        assertEquals("thread=s2:x_y.z~@+-", refFragment("ts2:x_y.z~@+-"))
        assertEquals("comments", refFragment("c12"))
        assertNull(refFragment(""))
        assertNull(refFragment("t"))
        assertNull(refFragment("ta#b"))
        assertNull(refFragment("t" + "a".repeat(41)))
        assertNull(refFragment("x1"))
    }

    @Test fun appliesFragmentToFrameUrl() {
        assertEquals("https://c.example.com/f/x/index.html#thread=abc", withFragment("https://c.example.com/f/x/index.html", "thread=abc"))
        assertEquals("https://c.example.com/f/x/index.html#thread=abc", withFragment("https://c.example.com/f/x/index.html#old", "thread=abc"))
        assertEquals("https://c.example.com/f/x/index.html", withFragment("https://c.example.com/f/x/index.html", null))
    }
}
