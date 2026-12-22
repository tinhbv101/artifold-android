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

    @Test fun marksOnePageRead() = runTest {
        enqueue("""{"unread":1}""")
        assertEquals(1, api.markPageRead("p 1"))
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/notifications/read", req.path)
        assertEquals("""{"page_id":"p 1"}""", req.body.readUtf8())
    }

    private fun noteId(id: Long) = Notification(id, "comment", "p1", "Plan", "Ann", "", Instant.EPOCH, false)

    @Test fun feedPagesUntilShortPage() {
        val first = ActivityPage().plus((50L downTo 1L).map(::noteId), limit = 50)
        assertTrue(first.hasMore)
        assertEquals(1L, first.before)
        val second = first.plus(listOf(noteId(1), noteId(0)), limit = 50)
        assertEquals(51, second.items.size)
        assertFalse(second.hasMore)
        assertNull(ActivityPage().before)
        assertFalse(ActivityPage().plus(emptyList(), limit = 50).hasMore)
    }

    @Test fun reloadFetchesAsManyPagesAsWereShown() = runTest {
        val all = (120L downTo 1L).map(::noteId)
        val asked = mutableListOf<Long?>()
        val fetch: suspend (Long?) -> Notifications = { before ->
            asked += before
            Notifications(all.filter { before == null || it.id < before }.take(50), unread = 7)
        }
        val (two, unread) = reloadFeed(want = 100, limit = 50, fetch = fetch)
        assertEquals(100, two.items.size)
        assertEquals(7, unread)
        assertEquals(listOf(null, 71L), asked)
        asked.clear()
        assertEquals(50, reloadFeed(want = 10, limit = 50, fetch = fetch).first.items.size)
        assertEquals(listOf<Long?>(null), asked)
        val (every, _) = reloadFeed(want = 500, limit = 50, fetch = fetch)
        assertEquals(120, every.items.size)
        assertFalse(every.hasMore)
    }

    @Test fun taskAndReviewLinesAreEnglish() {
        assertEquals("Ann assigned you a task in Plan", note("assign").line)
        assertEquals("A task of yours is due soon in Plan", note("due", actor = "").line)
        assertEquals("Ann asked you to review Plan", note("review_request").line)
        assertEquals("Ann answered your review request on Plan", note("review_decision").line)
        assertEquals("Someone assigned you a task in Plan", note("assign", actor = " ").line)
    }

    @Test fun newerKindsHaveEnglishLines() {
        assertEquals("Ann suggested an edit in Plan", note("suggest").line)
        assertEquals("Ann published a new version of Plan", note("version", ref = "v3").line)
        assertEquals("Ann widened access on the parent page, so more people can open Plan", note("audience").line)
        assertEquals("Plan moves to the trash on 2027-01-05 because it has not been edited for a long time", note("retention", ref = "2027-01-05").line)
        assertEquals("Automation: Card is late \u2014 Plan", note("automation", ref = "aCard is late").line)
        assertEquals("Automation: Rule paused", note("automation", title = "", ref = "pRule paused").line)
    }

    @Test fun snoozeAndWatchRequests() = runTest {
        enqueue("""{"unread":2,"snoozed_until":"2026-12-23T08:00:00Z"}""")
        api.snooze(7, Snooze.Tomorrow)
        val snooze = server.takeRequest()
        assertEquals("POST", snooze.method)
        assertEquals("/api/v1/notifications/snooze", snooze.path)
        assertEquals("""{"id":7,"preset":"tomorrow"}""", snooze.body.readUtf8())
        enqueue("""{"mode":"mute"}""")
        api.setWatch("p1", Watch.Mute)
        val watch = server.takeRequest()
        assertEquals("PUT", watch.method)
        assertEquals("/api/v1/pages/p1/watch", watch.path)
        assertEquals("""{"mode":"mute"}""", watch.body.readUtf8())
        assertEquals(listOf("1h", "tomorrow", "next_week"), Snooze.entries.map { it.wire })
        assertEquals(listOf("watch", "mute", "default"), Watch.entries.map { it.wire })
    }

    @Test fun taskAndReviewRefsOpenCardAndReview() {
        assertEquals("card=card:1", refFragment("kcard:1"))
        assertEquals("review", refFragment("r3"))
        assertNull(refFragment("k"))
        assertNull(refFragment("ka#b"))
        assertNull(refFragment("rx"))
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

    @Test fun commentAndShareLines() {
        assertEquals("Ann mentioned you in Plan", note("mention").line)
        assertEquals("Ann replied to a comment in Plan", note("reply").line)
        assertEquals("Ann commented in Plan", note("comment").line)
        assertEquals("Ann shared Plan with you", note("share").line)
        assertEquals("Someone mentioned you in Plan", note("mention", actor = "").line)
        assertEquals("Someone commented in Plan", note("comment", actor = "  ").line)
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
