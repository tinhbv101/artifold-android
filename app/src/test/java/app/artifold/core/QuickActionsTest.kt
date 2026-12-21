package app.artifold.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.IOException

class QuickActionsTest {
    private val server = MockWebServer()
    private lateinit var api: ApiClient

    @Before fun setUp() {
        server.start()
        api = ApiClient(server.url("/"), MemoryTokenStore("t1"))
    }

    @After fun tearDown() = server.shutdown()

    @Test fun reviewRequestsOfferApproveAndRequestChanges() {
        val push = QuickPush.from(mapOf("page_id" to "p1", "kind" to "review_request", "round" to "3", "title" to "Plan", "body" to "Ann asks"))!!
        assertEquals(listOf(QuickAction.Approve, QuickAction.RequestChanges), push.actions)
        assertEquals(3, push.round)
        assertEquals("Plan", push.title)
    }

    @Test fun taskPushesOfferMarkDone() {
        for (kind in listOf("assign", "due")) {
            val push = QuickPush.from(mapOf("page_id" to "p1", "kind" to kind, "card" to "a1:2", "ref" to "ka1:2"))!!
            assertEquals(listOf(QuickAction.MarkDone), push.actions)
            assertEquals("a1:2", push.card)
            assertEquals("ka1:2", push.ref)
        }
    }

    @Test fun otherPushesHaveNoActions() {
        assertNull(QuickPush.from(mapOf("page_id" to "p1", "kind" to "mention", "ref" to "c1")))
        assertNull(QuickPush.from(mapOf("kind" to "review_request", "round" to "1")))
        assertNull(QuickPush.from(mapOf("page_id" to "p1", "kind" to "review_request", "round" to "0")))
    }

    @Test fun approveSendsDecisionForTheRound() = runTest {
        server.enqueue(MockResponse().setBody("{}"))
        val push = QuickPush.from(mapOf("page_id" to "p 1", "kind" to "review_request", "round" to "2"))!!
        api.runQuickAction(push, QuickAction.Approve, null)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/pages/p%201/review/rounds/2/decide", req.path)
        assertEquals("Bearer t1", req.getHeader("Authorization"))
        assertEquals("""{"decision":"approved","note":""}""", req.body.readUtf8())
    }

    @Test fun requestChangesSendsTheNote() = runTest {
        server.enqueue(MockResponse().setBody("{}"))
        val push = QuickPush.from(mapOf("page_id" to "p1", "kind" to "review_request", "round" to "2"))!!
        api.runQuickAction(push, QuickAction.RequestChanges, "  Fix the \"title\"  ")
        assertEquals("""{"decision":"changes","note":"Fix the \"title\""}""", server.takeRequest().body.readUtf8())
    }

    @Test fun markDoneMovesTheCard() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        val push = QuickPush.from(mapOf("page_id" to "p1", "kind" to "assign", "card" to "a1:2"))!!
        api.runQuickAction(push, QuickAction.MarkDone, null)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/pages/p1/tasks/cards/a1:2/done", req.path)
    }

    @Test fun resultTextsAreEnglish() {
        assertEquals("Approved.", quickResultText(QuickAction.Approve, null))
        assertEquals("Changes requested.", quickResultText(QuickAction.RequestChanges, null))
        assertEquals("Marked as done.", quickResultText(QuickAction.MarkDone, null))
        assertEquals("Add a note saying what needs changing.", quickResultText(QuickAction.RequestChanges, ApiException(400, "invalid input: say what needs changing")))
        assertEquals("This review request is no longer current.", quickResultText(QuickAction.Approve, ApiException(409, "x")))
        assertEquals("This board has no done column.", quickResultText(QuickAction.MarkDone, ApiException(409, "x")))
        assertEquals("You can't do this on this page.", quickResultText(QuickAction.MarkDone, ApiException(403, "x")))
        assertEquals("This item no longer exists.", quickResultText(QuickAction.MarkDone, ApiException(404, "x")))
        assertEquals("Your session has ended. Open Artifold to sign in again.", quickResultText(QuickAction.Approve, UnauthorizedException()))
        assertEquals("Couldn't reach the server. Try again from the app.", quickResultText(QuickAction.Approve, IOException("down")))
        val timeout = runCatching { runBlocking { withTimeout(1) { delay(100) } } }.exceptionOrNull()
        assertEquals("Couldn't reach the server. Try again from the app.", quickResultText(QuickAction.MarkDone, timeout))
        assertEquals("Something went wrong (500). Try again from the app.", quickResultText(QuickAction.Approve, ApiException(500, "x")))
    }
}
