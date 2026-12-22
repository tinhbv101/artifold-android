package app.artifold.ui

import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.artifold.AppModel
import app.artifold.core.Frame
import app.artifold.core.MAX_PENDING_CHARS
import app.artifold.core.OfflineEdits
import app.artifold.core.Page
import app.artifold.core.SyncAction
import app.artifold.core.boundedJs
import app.artifold.core.parseSyncStatus
import app.artifold.core.recordProbe
import app.artifold.core.replayScript
import app.artifold.core.sameDocument
import app.artifold.core.syncProbe
import app.artifold.core.waitingEdits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

const val SYNC_EVERY_MS = 1_000L

class PageSync(private val model: AppModel, private val id: String) {
    private val lock = Mutex()
    private var edits: OfflineEdits? = null
    private var frame: Frame? = null
    private var archived = false
    private var sawOffline = false

    var waiting by mutableIntStateOf(waitingEdits(model.pending.load(id)))
        private set
    var held by mutableIntStateOf(0)
        private set
    var unstored by mutableStateOf(false)
        private set
    private var saveFailed = false
    var notice by mutableStateOf<String?>(null)
    var live by mutableStateOf(false)
        private set

    fun loaded(shown: Frame) {
        if (shown == frame) return
        val opened = OfflineEdits(shown, model.pending.load(id))
        frame = shown
        edits = opened
        archived = false
        waiting = opened.pending
        held = opened.held
    }

    suspend fun discardHeld() = lock.withLock {
        val e = edits ?: return@withLock
        e.discardHeld()
        held = 0
        store(e)
    }

    private suspend fun store(e: OfflineEdits) {
        saveFailed = !withContext(Dispatchers.IO) { model.pending.save(id, e.toStore()) }
        unstored = saveFailed
    }

    suspend fun tick(wv: WebView, page: Page) = withTimeoutOrNull(SYNC_EVERY_MS * 3) {
        lock.withLock {
            val shown = frame ?: return@withLock
            val edits = edits ?: return@withLock
            val url = shown.url
            if (!wv.isAttachedToWindow || !sameDocument(wv.url, url)) return@withLock
            val raw = wv.evaluate(boundedJs(syncProbe(url), MAX_PENDING_CHARS))
            val s = withContext(Dispatchers.Default) { parseSyncStatus(raw as? String) }
            if (frame !== shown) return@withLock
            unstored = saveFailed || raw == false
            if (edits.undecided && s?.known == true && s.live) {
                val records = wv.evaluate(boundedJs(recordProbe(url, edits.toCheck()), MAX_PENDING_CHARS))
                if (frame !== shown || records == JSONObject.NULL) return@withLock
                edits.checked(records as? String)
                store(edits)
                if (frame !== shown) return@withLock
                held = edits.held
            }
            when (val a = edits.step(s)) {
                is SyncAction.Replay -> if (!wv.isAttachedToWindow || wv.evaluate(replayScript(a.ops, url)) != true) edits.replayFailed()
                is SyncAction.Save -> store(edits)
                SyncAction.Discard -> {
                    store(edits)
                    notice = "Some edits may not have been saved: you can no longer edit this page."
                }
                SyncAction.None -> Unit
            }
            if (frame !== shown) return@withLock
            waiting = edits.pending
            live = s?.live == true
            if (s?.known == true && !s.live) sawOffline = true
            if (live && page.deletedAt == null && (!archived || (sawOffline && waiting == 0))) {
                archived = true
                sawOffline = false
                saveOfflineCopy(wv, model.offline, id, page.title, page.kind)
            }
        }
    }
}
