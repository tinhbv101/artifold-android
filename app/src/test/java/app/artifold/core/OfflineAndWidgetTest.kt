package app.artifold.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant

class OfflineAndWidgetTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun page(id: String, pinned: Boolean, kind: String? = null, trashed: Boolean = false) = Page(
        id = id, title = "T $id", version = 1, owner = Person("a@x.test"), role = Role.Owner, visibility = Visibility.Team,
        pinned = pinned, deletedAt = if (trashed) Instant.EPOCH else null, updatedAt = Instant.EPOCH, kind = kind,
    )

    @Test fun offlineKeepsNewestTwenty() {
        var clock = 0L
        val store = OfflineStore(tmp.root, max = 3) { clock }
        for (i in 1..4) {
            clock = i.toLong()
            store.archive("p$i").writeText("mht $i")
            store.saved("p$i", "Trang $i")
        }
        assertEquals(listOf("p4", "p3", "p2"), store.entries().map { it.id })
        assertNull(store.find("p1"))
        assertFalse(store.archive("p1").exists())
        clock = 9
        store.saved("p2", "Trang 2 mới")
        assertEquals(listOf("p2", "p4", "p3"), store.entries().map { it.id })
        assertEquals("Trang 2 mới", store.entries().first().title)
        assertEquals("mht 2", store.find("p2")!!.readText())
    }

    @Test fun offlineRemoveAndClear() {
        val store = OfflineStore(tmp.root)
        store.archive("a").writeText("x")
        store.saved("a", "A")
        store.archive("b").writeText("y")
        store.saved("b", "B")
        store.remove("a")
        assertNull(store.find("a"))
        assertEquals(listOf("b"), store.entries().map { it.id })
        store.clear()
        assertTrue(store.entries().isEmpty())
        assertNull(store.find("b"))
    }

    @Test fun offlineSavedWithoutFileIsIgnored() {
        val store = OfflineStore(tmp.root)
        store.saved("ghost", "G")
        assertTrue(store.entries().isEmpty())
    }

    @Test fun offlineArchiveNameIsSafe() {
        val store = OfflineStore(tmp.root)
        val f = store.archive("../../etc/passwd")
        assertEquals(tmp.root.canonicalPath, f.parentFile!!.canonicalPath)
    }

    @Test fun widgetTakesFourPinnedLivePages() {
        val pages = listOf(
            page("a", true, "board"), page("b", false), page("c", true, trashed = true),
            page("d", true), page("e", true, "doc"), page("f", true, "sheet"), page("g", true),
        )
        val pins = widgetPins(pages)
        assertEquals(listOf("a", "d", "e", "f"), pins.map { it.id })
        assertEquals("board", pins[0].kind)
        assertNull(pins[1].kind)
        assertEquals("T a", pins[0].title)
    }

    @Test fun widgetStateRoundTrips() {
        val s = WidgetState(signedIn = true, pins = listOf(WidgetPin("a", "A", "board")))
        assertEquals(s, WidgetState.decode(s.encode()))
        assertEquals(WidgetState(), WidgetState.decode(null))
        assertEquals(WidgetState(), WidgetState.decode("{bad"))
        assertFalse(WidgetState().signedIn)
    }
}
