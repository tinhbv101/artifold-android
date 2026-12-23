package app.artifold.ui

import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Comment
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.artifold.AppModel
import app.artifold.core.ConfirmNeededException
import app.artifold.core.ApiClient
import app.artifold.core.ApiException
import app.artifold.core.OFFLINE_EDIT_KINDS
import app.artifold.core.OfflineEntry
import app.artifold.core.heldLabel
import app.artifold.core.UNSTORED
import app.artifold.core.offlineLabel
import app.artifold.core.showWaiting
import app.artifold.core.waitingLabel
import app.artifold.core.DownloadGate
import app.artifold.core.MAX_EXPORT_BYTES
import app.artifold.core.Frame
import app.artifold.core.Page
import app.artifold.core.PageDetail
import app.artifold.core.safeFileName
import app.artifold.core.isCompactHeight
import app.artifold.core.exportFileName
import app.artifold.core.needsFreshFrame
import app.artifold.core.withFragment
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

private enum class Sheet { Share, Comments, Versions }

private const val NEEDS_NETWORK = "Needs a network connection"

private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

@Composable
fun PageScreen(model: AppModel, nav: Nav, id: String, fragment: String? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<Page?>(null) }
    var frame by remember { mutableStateOf<Frame?>(null) }
    var loadedAt by remember { mutableLongStateOf(0L) }
    var refreshAfterMs by remember { mutableLongStateOf(600_000L) }
    var error by remember { mutableStateOf<String?>(null) }
    var offlineCopy by remember { mutableStateOf<OfflineEntry?>(null) }
    // Saveable so returning from another screen does not reopen the sheet the deep link asked for.
    var sheet by rememberSaveable { mutableStateOf(if (fragment == "comments") Sheet.Comments else null) }
    var menu by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf<ConfirmNeededException?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    val exportGate = remember { DownloadGate(cooldownMs = 0) }
    val sync = remember(id) { PageSync(model, id) }
    var web by remember { mutableStateOf<WebView?>(null) }

    fun show(d: PageDetail) {
        frame = d.frame
        refreshAfterMs = d.refreshAfterMs
        loadedAt = System.currentTimeMillis()
    }

    suspend fun load() {
        error = attempt {
            val d = try {
                model.api.page(id)
            } catch (e: IOException) {
                if (frame != null) throw e
                offlineCopy = model.offline.entries().firstOrNull { it.id == id } ?: throw IOException(NEEDS_NETWORK)
                return@attempt
            } catch (e: ApiException) {
                if (e.status == 403 || e.status == 404) {
                    model.offline.remove(id)
                    model.pending.save(id, emptyList())
                }
                throw e
            }
            offlineCopy = null
            if (page == null) model.markPageRead(id)
            // Each fetch signs a new URL; reload only for a new version so pin and rename keep the reader's place.
            if (d.page.version != frame?.version) show(d)
            page = d.page
        }
    }

    fun act(block: suspend () -> Unit) = scope.launch { error = attempt(block) }

    fun restore(confirm: String? = null) = act {
        try {
            model.api.restore(id, confirm)
            load()
        } catch (e: ConfirmNeededException) {
            asked = e
        }
    }

    // One export at a time: a render holds a server slot for up to 30 s.
    fun export(block: suspend () -> Unit) {
        if (!exportGate.tryStart()) {
            error = "Another export is still running."
            return
        }
        Toast.makeText(ctx, "Preparing export…", Toast.LENGTH_SHORT).show()
        act { try { block() } finally { exportGate.finish() } }
    }

    LaunchedEffect(id) { load() }
    val syncing = web != null && frame?.kind in OFFLINE_EDIT_KINDS
    LaunchedEffect(web, syncing) {
        val wv = web ?: return@LaunchedEffect
        while (syncing) {
            page?.let { sync.tick(wv, it) }
            delay(SYNC_EVERY_MS)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        val wv = web
        val p = page
        if (syncing && wv != null && p != null) scope.launch { sync.tick(wv, p) }
    }
    var leaving by remember { mutableStateOf(false) }
    fun leave() {
        if (leaving) return
        val wv = web
        val p = page
        if (!syncing || wv == null || p == null) return nav.pop()
        leaving = true
        scope.launch {
            sync.tick(wv, p)
            nav.pop()
        }
    }
    BackHandler(syncing) { leave() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (frame != null && needsFreshFrame(frame?.kind, System.currentTimeMillis() - loadedAt, refreshAfterMs)) {
            act {
                val d = model.api.page(id)
                show(d)
                page = d.page
            }
        }
    }

    val p = page
    // Only the bar slots are conditional, so rotating keeps the same web view.
    val bars = !isCompactHeight(LocalConfiguration.current.screenHeightDp)
    Scaffold(
        topBar = {
            if (bars) PaperTopBar(p?.title ?: offlineCopy?.title.orEmpty(), onBack = ::leave, actions = {
                if (p != null && (p.canEdit || p.isOwner || p.exportUrl != null || p.exports.isNotEmpty())) {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        p.exportUrl?.let { url ->
                            DropdownMenuItem({ Text("Export .xlsx") }, {
                                menu = false
                                export { shareFile(ctx, exportFileName(p.title), XLSX, model.api.download(url), MAX_EXPORT_BYTES) }
                            })
                        }
                        p.exports.filter { it in ApiClient.EXPORT_MIME }.forEach { format ->
                            DropdownMenuItem({ Text("Export ${format.uppercase()}") }, {
                                menu = false
                                export {
                                    val f = model.api.export(id, format)
                                    shareFile(ctx, safeFileName(f.name ?: exportFileName(p.title, format), f.mime), f.mime, f.bytes, MAX_EXPORT_BYTES)
                                }
                            })
                        }
                        if (p.canEdit) {
                            DropdownMenuItem({ Text("Rename") }, { menu = false; renaming = p.title })
                            DropdownMenuItem({ Text("New version") }, { menu = false; nav.push(Screen.Upload(p)) })
                        }
                        if (p.isOwner && p.deletedAt == null) {
                            DropdownMenuItem({ Text("Move to Trash") }, {
                                menu = false
                                act { model.api.trash(id); nav.pop() }
                            })
                        } else if (p.isOwner) {
                            DropdownMenuItem({ Text("Restore") }, { menu = false; restore() })
                        }
                    }
                }
            })
        },
        bottomBar = {
            if (p != null && bars) BottomAppBar(containerColor = cardColor) {
                if (p.deletedAt == null) {
                    IconButton({ act { model.togglePin(id, !p.pinned); load() } }, Modifier.weight(1f)) {
                        Icon(if (p.pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, if (p.pinned) "Unpin" else "Pin")
                    }
                    IconButton({ sheet = Sheet.Share }, Modifier.weight(1f)) { Icon(Icons.Outlined.PersonAdd, "Share") }
                    // Design pages carry their own pinned comments.
                    if (p.kind != "design") {
                        IconButton({ sheet = Sheet.Comments }, Modifier.weight(1f)) { Icon(Icons.AutoMirrored.Outlined.Comment, "Comments") }
                    }
                }
                IconButton({ sheet = Sheet.Versions }, Modifier.weight(1f)) { Icon(Icons.Outlined.History, "Versions") }
                IconButton({ act { ContentPolicy.openExternally(ctx, model.api.frameUrl(id).url.toUri()) } }, Modifier.weight(1f)) {
                    Icon(Icons.Outlined.OpenInBrowser, "Open in browser")
                }
            }
        },
    ) { inner ->
        Box(Modifier.padding(inner).fillMaxSize(), Alignment.Center) {
            val shownFrame = frame
            val url = shownFrame?.url
            val copy = offlineCopy
            when {
                // The design runtime reads `#thread=` from its own location.
                shownFrame != null -> ContentWebView(
                    withFragment(shownFrame.url, fragment?.takeIf { it != "comments" }),
                    Modifier.fillMaxSize(),
                    onLoaded = { wv ->
                        page?.takeIf { it.kind == null && it.deletedAt == null }?.let { saveOfflineCopy(wv, model.offline, id, it.title) }
                        sync.loaded(shownFrame)
                        web = wv
                    },
                )
                copy != null -> Column(Modifier.fillMaxSize()) {
                    StatusLine(offlineLabel(copy.kind, sync.waiting))
                    model.offline.find(id)?.let { OfflineWebView(it, Modifier.fillMaxSize()) }
                }
                error == NEEDS_NETWORK -> Text(NEEDS_NETWORK, Modifier.padding(24.dp), style = MaterialTheme.typography.titleMedium)
                error != null -> Text("Can't open this page\n$error", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> CircularProgressIndicator()
            }
            if (url != null && showWaiting(sync.live, sync.waiting)) {
                StatusLine(waitingLabel(sync.waiting), Modifier.align(Alignment.BottomCenter).background(cardColor, CircleShape))
            }
            val shown = error ?: sync.notice
            Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
                if ((url != null || copy != null) && shown != null) ErrorText(shown, Modifier.padding(8.dp))
                if (sync.unstored) ErrorText(UNSTORED, Modifier.padding(8.dp))
                if (sync.held > 0) Row(Modifier.padding(8.dp).background(cardColor, CircleShape), verticalAlignment = Alignment.CenterVertically) {
                    StatusLine(heldLabel(sync.held), Modifier.weight(1f, fill = false))
                    TextButton({ scope.launch { sync.discardHeld() } }) { Text("Discard") }
                }
            }
        }
    }

    if (p != null) when (sheet) {
        Sheet.Share -> ShareSheet(model, p) { sheet = null }
        Sheet.Comments -> CommentsSheet(model, p) { sheet = null }
        Sheet.Versions -> VersionsSheet(model, p, onOpen = { v -> sheet = null; nav.push(Screen.VersionPreview(p, v)) }) { sheet = null }
        null -> {}
    }

    asked?.let { e ->
        ConfirmDialog("Restore this page?", "Restore", e, onDismiss = { asked = null }) { confirm ->
            asked = null
            restore(confirm)
        }
    }

    renaming?.let { title ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename page") },
            text = { OutlinedTextField(title, { renaming = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    renaming = null
                    act { page = model.api.rename(id, title.trim()) }
                }, enabled = title.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton({ renaming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun StatusLine(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
