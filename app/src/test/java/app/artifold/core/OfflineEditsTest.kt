package app.artifold.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineEditsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val op1 = """{"op":"patch","coll":"blocks","id":"b1","fields":{"text":"hi"},"if_seq":4}"""
    private val op2 = """{"op":"set","coll":"cells","id":"c1","data":{"v":"2"}}"""
    private fun ops(vararg o: String) = ApiClient.json.parseToJsonElement("[${o.joinToString(",")}]").jsonArray
    private fun status(live: Boolean, edit: Boolean, vararg o: String) =
        parseSyncStatus("""{"known":true,"live":$live,"edit":$edit,"ops":[${o.joinToString(",")}]}""")

    @Test fun parsesStatusAndRejectsJunk() {
        val s = status(live = true, edit = true, op2)!!
        assertTrue(s.live && s.edit && s.known)
        assertEquals(1, s.ops.size)
        assertNull(parseSyncStatus(null))
        assertNull(parseSyncStatus("not json"))
        assertNull(parseSyncStatus("""{"known":true,"live":true,"edit":true,"ops":[1]}"""))
        assertNull(parseSyncStatus("""{"known":true,"live":true,"edit":true,"ops":{}}"""))
    }

    @Test fun waitsForHelloThenReplaysStoredOpsOnce() {
        val e = OfflineEdits(ops(op1, op2))
        assertEquals(SyncAction.None, e.step(null))
        assertEquals(SyncAction.None, e.step(status(live = false, edit = false)))
        assertEquals(2, e.pending)
        assertEquals(SyncAction.Replay(ops(op1, op2)), e.step(status(live = true, edit = true)))
        assertEquals(SyncAction.None, e.step(status(live = true, edit = true, op1, op2)))
        assertEquals(SyncAction.Save(ops(op2)), e.step(status(live = false, edit = true, op2)))
        assertEquals(SyncAction.Save(JsonArray(emptyList())), e.step(status(live = true, edit = true)))
        assertEquals(0, e.pending)
    }

    @Test fun failedReplayIsRetriedAndStoreKept() {
        val e = OfflineEdits(ops(op2))
        assertEquals(SyncAction.Replay(ops(op2)), e.step(status(live = true, edit = true)))
        e.replayFailed()
        assertEquals(1, e.pending)
        assertEquals(SyncAction.Replay(ops(op2)), e.step(status(live = true, edit = true)))
    }

    @Test fun editsMadeOfflineAreMirroredAndKeptWhenRightsVanish() {
        val e = OfflineEdits(JsonArray(emptyList()))
        assertEquals(SyncAction.None, e.step(status(live = true, edit = true)))
        assertEquals(SyncAction.Save(ops(op2)), e.step(status(live = false, edit = true, op2)))
        assertEquals(1, e.pending)
        assertEquals(SyncAction.None, e.step(status(live = false, edit = false)))
        assertEquals(1, e.pending)
    }

    @Test fun viewOnlyHelloDiscardsStoredOps() {
        assertEquals(SyncAction.Discard, OfflineEdits(ops(op2)).step(status(live = true, edit = false)))
        assertEquals(SyncAction.None, OfflineEdits(JsonArray(emptyList())).step(status(live = true, edit = false)))
    }

    @Test fun replayScriptDropsIfSeqAndEmbedsOnlyJson() {
        val js = replayScript(ops(op1))
        assertTrue(js.contains(""""fields":{"text":"hi"}"""))
        assertFalse(js.contains("if_seq"))
    }

    @Test fun sameDocumentComparesOriginAndPath() {
        val f = "https://c.example.test/t/tok1/index.html"
        assertTrue(sameDocument("$f#card=x", f))
        assertFalse(sameDocument("https://c.example.test/t/tok2/index.html", f))
        assertFalse(sameDocument("https://other.example.test/t/tok1/index.html", f))
        assertFalse(sameDocument(null, f))
    }

    @Test fun chromeLabels() {
        assertEquals("Waiting to sync (3)", waitingLabel(3))
        assertTrue(showWaiting(live = false, waiting = 1))
        assertFalse(showWaiting(live = true, waiting = 1))
        assertFalse(showWaiting(live = false, waiting = 0))
        assertEquals("Offline copy", offlineLabel(null, 0))
        assertEquals("Offline \u2014 editing paused", offlineLabel("doc", 0))
        assertEquals("Offline \u2014 editing paused \u00b7 Waiting to sync (2)", offlineLabel("sheet", 2))
    }

    @Test fun storeKeepsOpsPerPageAndCapsSize() {
        val store = PendingOpsStore(tmp.root, maxChars = 200)
        store.save("p1", ops(op1, op2))
        assertEquals(ops(op1, op2), store.load("p1"))
        assertEquals(0, store.load("p2").size)
        store.save("p1", ops(*Array(10) { op2 }))
        assertEquals(ops(op1, op2), store.load("p1"))
        store.save("p1", JsonArray(emptyList()))
        assertEquals(0, store.load("p1").size)
        store.save("p2", ops(op2))
        store.clear()
        assertEquals(0, store.load("p2").size)
    }
}
