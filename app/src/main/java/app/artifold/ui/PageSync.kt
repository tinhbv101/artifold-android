package app.artifold.ui

import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.artifold.AppModel
import app.artifold.core.MAX_PENDING_CHARS
import app.artifold.core.OfflineEdits
import app.artifold.core.Page
import app.artifold.core.SYNC_PROBE
import app.artifold.core.SyncAction
import app.artifold.core.boundedJs
import app.artifold.core.parseSyncStatus
import app.artifold.core.replayScript
import app.artifold.core.sameDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray

const val SYNC_EVERY_MS = 1_000L

class PageSync(private val model: AppModel, private val id: String) {
    private val lock = Mutex()
    private var edits = OfflineEdits(model.pending.load(id))
    private var frame: String? = null
    private var archived = false
    private var sawOffline = false

    var waiting by mutableIntStateOf(edits.pending)
        private set
    var notice by mutableStateOf<String?>(null)
    var live by mutableStateOf(false)
        private set

    fun loaded(url: String) {
        if (url == frame) return
        frame = url
        edits = OfflineEdits(model.pending.load(id))
        archived = false
        waiting = edits.pending
    }

    suspend fun tick(wv: WebView, page: Page) = withTimeoutOrNull(SYNC_EVERY_MS * 3) {
        lock.withLock {
            val url = frame ?: return@withLock
            if (!wv.isAttachedToWindow || !sameDocument(wv.url, url)) return@withLock
            val raw = wv.evaluate(boundedJs(SYNC_PROBE, MAX_PENDING_CHARS)) as? String
            val s = withContext(Dispatchers.Default) { parseSyncStatus(raw) }
            when (val a = edits.step(s)) {
                is SyncAction.Replay -> if (!wv.isAttachedToWindow || wv.evaluate(replayScript(a.ops)) != true) edits.replayFailed()
                is SyncAction.Save -> withContext(Dispatchers.IO) { model.pending.save(id, a.ops) }
                SyncAction.Discard -> {
                    withContext(Dispatchers.IO) { model.pending.save(id, JsonArray(emptyList())) }
                    notice = "Edits made offline were not saved: you can no longer edit this page."
                }
                SyncAction.None -> Unit
            }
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
