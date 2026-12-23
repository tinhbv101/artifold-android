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

    private val url = "https://c.example.test/t/tok1/index.html"
    private val frame = Frame(url, 3, "doc", shell = true)
    private fun edits(stored: JsonArray) = OfflineEdits(frame, listOf(PendingEdits(stored, 3, "doc", shell = true)))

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
        val e = edits(ops(op1, op2))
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
        val e = edits(ops(op2))
        assertEquals(SyncAction.Replay(ops(op2)), e.step(status(live = true, edit = true)))
        e.replayFailed()
        assertEquals(1, e.pending)
        assertEquals(SyncAction.Replay(ops(op2)), e.step(status(live = true, edit = true)))
    }

    @Test fun editsMadeOfflineAreMirroredAndKeptWhenRightsVanish() {
        val e = edits(JsonArray(emptyList()))
        assertEquals(SyncAction.None, e.step(status(live = true, edit = true)))
        assertEquals(SyncAction.Save(ops(op2)), e.step(status(live = false, edit = true, op2)))
        assertEquals(1, e.pending)
        assertEquals(SyncAction.None, e.step(status(live = false, edit = false)))
        assertEquals(1, e.pending)
    }

    @Test fun viewOnlyHelloDiscardsStoredOps() {
        assertEquals(SyncAction.Discard, edits(ops(op2)).step(status(live = true, edit = false)))
        assertEquals(SyncAction.None, edits(JsonArray(emptyList())).step(status(live = true, edit = false)))
    }

    @Test fun editsFromAShellVersionReplayInALaterVersionOfTheSameKind() {
        val e = OfflineEdits(frame.copy(version = 4), listOf(PendingEdits(ops(op2), 3, "doc", shell = true)))
        assertEquals(0, e.held)
        assertEquals(SyncAction.Replay(ops(op2)), e.step(status(live = true, edit = true)))
    }

    @Test fun otherEditsAreHeldAndNeverReplayed() {
        val made = listOf(
            PendingEdits(ops(op2), 3, "doc", shell = false),
            PendingEdits(ops(op1, op2), 2, "sheet", shell = true),
            PendingEdits(ops(op2)),
        )
        val e = OfflineEdits(frame, made)
        assertEquals(2, e.held)
        e.checked(null)
        assertEquals(4, e.held)
        assertEquals(0, e.pending)
        assertEquals(SyncAction.None, e.step(status(live = true, edit = true)))
        assertEquals(SyncAction.Save(ops(op1)), e.step(status(live = false, edit = true, op1)))
        assertEquals(made + PendingEdits(ops(op1), 3, "doc", shell = true), e.toStore())
        e.discardHeld()
        assertEquals(0, e.held)
        assertEquals(listOf(PendingEdits(ops(op1), 3, "doc", shell = true)), e.toStore())
    }

    @Test fun editsMadeInAScriptedVersionKeepThatMark() {
        val scripted = Frame(url, 3, "doc", shell = false)
        val e = OfflineEdits(scripted, emptyList())
        e.step(status(live = true, edit = true))
        e.step(status(live = false, edit = true, op2))
        assertEquals(listOf(PendingEdits(ops(op2), 3, "doc", shell = false)), e.toStore())
        assertTrue(OfflineEdits(frame.copy(version = 4), e.toStore()).undecided)
        assertEquals(1, OfflineEdits(scripted, e.toStore()).held)
    }

    @Test fun onlyRestorableEditsCountAsWaiting() {
        assertEquals(1, waitingEdits(listOf(PendingEdits(ops(op1, op2)), PendingEdits(ops(op2), 3, "doc", shell = true))))
        assertEquals("1 edit from an earlier visit may not have been saved.", heldLabel(1))
        assertEquals("3 edits from an earlier visit may not have been saved.", heldLabel(3))
    }

    @Test fun scriptsRefuseAnyDocumentButTheLoadedOne() {
        val guard = """if (location.pathname !== "/t/tok1/index.html") return """
        assertTrue(syncProbe("$url#card=x").contains(guard + "null;"))
        assertTrue(replayScript(ops(op2), "$url#card=x").contains(guard + "false;"))
    }

    @Test fun replayScriptDropsIfSeqAndEmbedsOnlyJson() {
        val js = replayScript(ops(op1), url)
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
        val store = PendingOpsStore(tmp.root, maxChars = 300)
        val doc = listOf(PendingEdits(ops(op1, op2), 3, "doc", shell = true))
        store.save("p1", doc)
        assertEquals(doc, store.load("p1"))
        assertTrue(store.load("p2").isEmpty())
        store.save("p1", listOf(PendingEdits(ops(*Array(10) { op2 }), 3, "doc", shell = true)))
        assertEquals(doc, store.load("p1"))
        store.save("p1", emptyList())
        assertTrue(store.load("p1").isEmpty())
        store.save("p2", doc)
        store.clear()
        assertTrue(store.load("p2").isEmpty())
    }

    private fun oldFile(id: String) = java.io.File(
        tmp.root, java.security.MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) } + ".json",
    )

    @Test fun anOldFileShapedLikeANewOneIsNeverTrusted() {
        val forged = """{"ops":[$op2],"version":1,"kind":"doc","shell":true}"""
        oldFile("p1").writeText("[$forged]")
        val stored = PendingOpsStore(tmp.root).load("p1")
        assertEquals(listOf(PendingEdits(ops(forged))), stored)
        assertEquals(0, waitingEdits(stored))
    }

    @Test fun editsStoredByOlderAppsLoadWithoutAnOrigin() {
        val store = PendingOpsStore(tmp.root)
        oldFile("p1").writeText("[$op1,$op2]")
        val old = PendingEdits(ops(op1, op2))
        assertEquals(listOf(old), store.load("p1"))
        assertTrue(OfflineEdits(frame, store.load("p1")).undecided)
        val mine = PendingEdits(ops(op2), 3, "doc", shell = true)
        assertTrue(store.save("p1", listOf(old, mine)))
        assertFalse(oldFile("p1").exists())
        assertEquals(listOf(old, mine), store.load("p1"))
        oldFile("p1").writeText("[$op1]")
        assertTrue(store.save("p1", emptyList()))
        assertTrue(store.load("p1").isEmpty())
    }

    @Test fun untrustedEditsHaveTheirOwnLimitAndNeverDisplaceShellEdits() {
        val store = PendingOpsStore(tmp.root, maxChars = 300, maxHeldChars = 200)
        val early = PendingEdits(ops(op2), 1, "doc")
        val junk = PendingEdits(ops(*Array(50) { op2 }), 2, "doc")
        val mine = PendingEdits(ops(op1, op2), 3, "doc", shell = true)
        assertFalse(store.save("p1", listOf(early, junk, mine)))
        assertEquals(listOf(early, mine), store.load("p1"))
        assertTrue(store.save("p1", listOf(early, mine)))
        assertFalse(store.save("p1", listOf(early, PendingEdits(ops(*Array(10) { op2 }), 3, "doc", shell = true))))
        assertEquals(listOf(early, mine), store.load("p1"))
    }

    @Test fun aFailedWriteIsReported() {
        val blocked = java.io.File(tmp.root, "file").apply { writeText("x") }
        assertFalse(PendingOpsStore(java.io.File(blocked, "dir")).save("p1", listOf(PendingEdits(ops(op2), 3, "doc", shell = true))))
    }

    private fun heldAfter(record: String, vararg o: String, coll: String = "blocks"): Int {
        val e = OfflineEdits(frame, listOf(PendingEdits(ops(*o))))
        assertEquals(listOf(RecordKey(coll, "r")), e.toCheck())
        assertEquals(0, e.held)
        e.checked("[$record]")
        assertFalse(e.undecided)
        assertEquals(e.held, e.toStore().sumOf { it.ops.size })
        return e.held
    }

    @Test fun editsThePageAlreadyHasAreForgottenSilently() {
        val set = """{"op":"set","coll":"blocks","id":"r","data":{"a":1,"b":[1,{"c":"x"}]}}"""
        val patch = """{"op":"patch","coll":"blocks","id":"r","fields":{"a":2,"z":null}}"""
        val delete = """{"op":"delete","coll":"blocks","id":"r"}"""
        assertEquals(0, heldAfter("""{"b":[1,{"c":"x"}],"a":1}""", set))
        assertEquals(1, heldAfter("""{"a":1}""", set))
        assertEquals(1, heldAfter("null", set))
        assertEquals(0, heldAfter("""{"a":2,"other":true}""", patch))
        assertEquals(1, heldAfter("""{"a":1}""", patch))
        assertEquals(1, heldAfter("""{"a":2,"z":3}""", patch))
        assertEquals(1, heldAfter("null", patch))
        assertEquals(0, heldAfter("null", delete))
        assertEquals(1, heldAfter("""{"a":1}""", delete))
        assertEquals(0, heldAfter("""{"a":2,"b":[1,{"c":"x"}]}""", set, patch))
        assertEquals(0, heldAfter("null", set, patch, delete))
    }

    @Test fun editsWithAnOpIdAreNeverJudgedByContent() {
        val set = """{"op":"set","coll":"blocks","id":"r","data":{"a":1},"op_id":"t.1.x"}"""
        val patch = """{"op":"patch","coll":"blocks","id":"r","fields":{"a":1}}"""
        assertEquals(1, heldAfter("""{"a":1}""", set))
        assertEquals(2, heldAfter("""{"a":1}""", set, patch))
    }

    @Test fun splitAndJoinAreStoredAndResentInOrderUnchanged() {
        val made = ops(
            """{"op":"patch","coll":"blocks","id":"a","fields":{"text":"one two"},"base":{"text":null},"op_id":"t.1.x","seen":7}""",
            """{"op":"split","coll":"blocks","id":"a","to":"b","offset":3,"data":{"at":1.5},"base":{"text":"one two"},"op_id":"t.2.x","seen":7}""",
            """{"op":"join","coll":"blocks","id":"b","to":"a","base":{"text":" two"},"op_id":"t.3.x","seen":7}""",
        )
        val e = edits(ops())
        e.step(status(live = true, edit = true))
        assertEquals(SyncAction.Save(made), e.step(status(live = false, edit = true, *made.map { it.toString() }.toTypedArray())))
        val store = PendingOpsStore(tmp.root)
        assertTrue(store.save("p1", e.toStore()))
        assertEquals(SyncAction.Replay(made), OfflineEdits(frame, store.load("p1")).step(status(live = true, edit = true)))
        assertTrue(replayScript(made, url).contains("c.send($made)"))
    }

    @Test fun authorAndTimeTheServerSetsOnCommentsDoNotCount() {
        val set = """{"op":"set","coll":"comments","id":"r","data":{"text":"hi","by":"","uid":0,"at":5}}"""
        assertEquals(0, heldAfter("""{"text":"hi","by":"Ann","uid":7,"at":9}""", set, coll = "comments"))
        assertEquals(1, heldAfter("""{"text":"no","by":"Ann","uid":7,"at":9}""", set, coll = "comments"))
        assertEquals(1, heldAfter("""{"a":1,"at":9}""", """{"op":"set","coll":"blocks","id":"r","data":{"a":1}}"""))
    }

    @Test fun laterEditsOfARecordDecideAndOnlyMissingOnesStay() {
        val one = PendingEdits(ops("""{"op":"patch","coll":"blocks","id":"r","fields":{"a":1}}""", op2), 1, "doc")
        val two = PendingEdits(ops("""{"op":"patch","coll":"blocks","id":"r","fields":{"a":2}}"""), 2, "doc")
        val e = OfflineEdits(frame, listOf(one, two))
        assertEquals(listOf(RecordKey("blocks", "r"), RecordKey("cells", "c1")), e.toCheck())
        e.checked("""[{"a":2},null]""")
        assertEquals(listOf(PendingEdits(ops(op2), 1, "doc")), e.toStore())
        assertEquals(1, e.held)
    }

    @Test fun editsThatCannotBeComparedAreReportedAtOnce() {
        val other = OfflineEdits(frame, listOf(PendingEdits(ops(op2), 1, "sheet", shell = true)))
        assertEquals(1, other.held)
        assertFalse(other.undecided)
        val board = OfflineEdits(Frame(url, 4, "board", shell = true), listOf(PendingEdits(ops(op2))))
        assertEquals(1, board.held)
        assertFalse(board.undecided)
        val junk = OfflineEdits(frame, listOf(PendingEdits(ops("""{"ops":[],"shell":true}"""))))
        junk.checked("[null]")
        assertEquals(1, junk.held)
    }

    private val honest = PendingEdits(ops(op1, op2), 3, "doc", shell = true)
    private val scriptedLater = Frame(url, 4, "doc", shell = false)

    @Test fun aScriptedVersionCannotSwallowEditsByReportingAnEmptyOutbox() {
        val e = OfflineEdits(scriptedLater, listOf(honest))
        assertEquals(2, e.held)
        assertEquals(0, e.pending)
        assertEquals(SyncAction.None, e.step(status(live = true, edit = true)))
        assertEquals(SyncAction.None, e.step(status(live = true, edit = true)))
        assertEquals(SyncAction.Save(ops(op2)), e.step(status(live = true, edit = true, op2)))
        assertEquals(SyncAction.Save(ops()), e.step(status(live = true, edit = true)))
        assertEquals(listOf(honest), e.toStore())
        assertEquals(SyncAction.None, OfflineEdits(scriptedLater, listOf(honest)).step(status(live = true, edit = false)))
        val next = OfflineEdits(Frame(url, 5, "doc", shell = true), e.toStore())
        assertEquals(SyncAction.Replay(ops(op1, op2)), next.step(status(live = true, edit = true)))
    }

    @Test fun aScriptedVersionCannotSwallowEditsByReportingFalseRecords() {
        val old = PendingEdits(ops(op2))
        val e = OfflineEdits(scriptedLater, listOf(old, honest))
        assertFalse(e.undecided)
        assertTrue(e.toCheck().isEmpty())
        e.checked("""[{"v":"2"},{"text":"hi"}]""")
        assertEquals(3, e.held)
        assertEquals(listOf(old, honest), e.toStore())
    }

    @Test fun recordProbeNamesOnlyTheRecords() {
        val js = recordProbe(url, listOf(RecordKey("blocks", "b\"1")))
        assertTrue(js.contains("""[["blocks","b\"1"]]"""))
        assertTrue(js.contains("""if (location.pathname !== "/t/tok1/index.html") return null;"""))
    }
}
