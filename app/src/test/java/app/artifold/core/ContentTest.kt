package app.artifold.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class ContentTest {
    @Test fun fileNameIsSafe() {
        assertEquals("Home screen.html", safeFileName("Home screen.html", "text/html"))
        assertEquals("passwd.html", safeFileName("../../etc/passwd", "text/html"))
        assertEquals("a_b.html", safeFileName("a\\b.html", "text/html"))
        assertEquals("download.html", safeFileName("", "text/html"))
        assertEquals("download.html", safeFileName(null, "text/html;charset=utf-8"))
        assertEquals("download.html", safeFileName("..", "text/html"))
        assertEquals("report.xlsx", safeFileName("report.xlsx", null))
        assertEquals("download", safeFileName(null, null))
    }

    @Test fun compactHeightIsPhoneLandscape() {
        assertTrue(isCompactHeight(411))
        assertFalse(isCompactHeight(480))
        assertFalse(isCompactHeight(914))
    }

    @Test fun longFileNameKeepsExtension() {
        val name = safeFileName("đ".repeat(200) + ".html", "text/html")
        assertTrue(name.endsWith(".html"))
        assertTrue(name.toByteArray().size <= 120)
        assertEquals("đ".repeat(57) + ".html", name)
        assertEquals("a".repeat(120), safeFileName("a".repeat(300), null))
        // A surrogate pair is never split.
        assertEquals("😀".repeat(28) + ".html", safeFileName("😀".repeat(50) + ".html", null))
    }

    @Test fun exportNameKeepsSlashedTitle() {
        assertEquals("Q4-Q1 report.xlsx", exportFileName("Q4/Q1 report"))
        assertEquals("download.xlsx", exportFileName(""))
    }

    @Test fun base64CollectorDecodesChunks() {
        val bytes = ByteArray(3 * DOWNLOAD_CHUNK / 4 * 2 + 5) { it.toByte() }
        val b64 = Base64.getEncoder().encodeToString(bytes)
        val c = Base64Collector()
        b64.chunked(DOWNLOAD_CHUNK).forEach(c::add)
        assertArrayEquals(bytes, c.bytes())
    }

    @Test fun base64CollectorRefusesOversize() {
        try { Base64Collector().add("A".repeat(DOWNLOAD_CHUNK + 4)); fail() } catch (e: IllegalArgumentException) {}
        val c = Base64Collector()
        val chunk = "A".repeat(DOWNLOAD_CHUNK)
        try {
            repeat(MAX_BASE64_CHARS / DOWNLOAD_CHUNK + 2) { c.add(chunk) }
            fail()
        } catch (e: IllegalArgumentException) {
            assertEquals(TOO_LARGE, e.message)
        }
    }

    @Test fun freshDirDropsOlderShares() {
        val root = Files.createTempDirectory("exports").toFile()
        val first = freshDir(root).also { File(it, "a.html").writeText("x") }
        val second = freshDir(root)
        assertFalse(first.exists())
        assertTrue(second.isDirectory)
        assertEquals(listOf(second.name), root.list()!!.toList())
        root.deleteRecursively()
    }

    @Test fun boundedJsChecksPrimitiveLength() {
        val js = boundedJs("window.x.slice(0, 4)", 4)
        assertEquals(
            "(() => { try { const c = (window.x.slice(0, 4)); " +
                "return c === null ? null : typeof c === 'string' && c.length <= 4 ? c : false; } catch (e) { return false; } })()",
            js,
        )
    }

    @Test fun downloadGateAllowsOneAtATimeWithCooldown() {
        var now = 1_000L
        val gate = DownloadGate(cooldownMs = 3_000) { now }
        assertTrue(gate.tryStart())
        assertFalse(gate.tryStart()) // one in flight
        gate.finish()
        now += 2_999
        assertFalse(gate.tryStart()) // cooling down after the share sheet
        now += 1
        assertTrue(gate.tryStart())
    }

    @Test fun exportNamesAndLimits() {
        assertEquals("deck.pdf", safeFileName("deck", "application/pdf"))
        assertEquals("board.png", safeFileName("board", "image/png"))
        assertEquals("Q4-Q1 report.pdf", exportFileName("Q4/Q1 report", "pdf"))
        assertEquals("Báo cáo.pdf", dispositionFileName("attachment; filename=\"Bao cao.pdf\"; filename*=UTF-8''B%C3%A1o%20c%C3%A1o.pdf"))
        assertEquals("a.png", dispositionFileName("attachment; filename=\"a.png\""))
        assertEquals(null, dispositionFileName(null))
        assertEquals(50 * 1024 * 1024, MAX_EXPORT_BYTES)
    }

    @Test fun exportGateRefusesASecondExportWhileOneRuns() {
        val gate = DownloadGate(cooldownMs = 0)
        assertTrue(gate.tryStart())
        assertFalse(gate.tryStart())
        gate.finish()
        assertTrue(gate.tryStart())
    }

    @Test
    fun livePagesKeepTheirFrameOnResume() {
        assertTrue(needsFreshFrame(kind = null, elapsedMs = 601_000, refreshAfterMs = 600_000))
        assertFalse(needsFreshFrame(kind = null, elapsedMs = 599_000, refreshAfterMs = 600_000))
        // A live page keeps its stream on a live token; reloading would drop unsaved input.
        for (k in listOf("board", "sheet", "design")) {
            assertFalse(needsFreshFrame(kind = k, elapsedMs = 3_600_000, refreshAfterMs = 600_000))
        }
    }
}
