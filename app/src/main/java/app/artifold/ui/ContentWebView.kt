package app.artifold.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.artifold.DevHooks
import app.artifold.R
import app.artifold.core.Base64Collector
import app.artifold.core.DOWNLOAD_CHUNK
import app.artifold.core.DownloadGate
import app.artifold.core.MAX_BASE64_CHARS
import app.artifold.core.MAX_DOWNLOAD_BYTES
import app.artifold.core.OfflineStore
import app.artifold.core.TOO_LARGE
import app.artifold.core.boundedJs
import app.artifold.core.safeFileName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume

/** Rules shared by every web view that shows page content. */
object ContentPolicy {
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(wv: WebView) = wv.settings.run {
        // JavaScript on, no bridge into the app (no addJavascriptInterface or message listener anywhere), no local files.
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        setSupportMultipleWindows(false)
        setGeolocationEnabled(false)
    }

    fun origin(wv: WebView, url: String) = wv.setTag(R.id.content_origin, originOf(url))

    private fun originOf(url: String): String? =
        url.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }

    /** Subframes may go anywhere; the top-level page stays on the content origin. */
    fun allowsMainFrame(wv: WebView, url: String, mainFrame: Boolean): Boolean =
        !mainFrame || url == "about:blank" || originOf(url) == wv.getTag(R.id.content_origin)

    /** POST navigations skip shouldOverrideUrlLoading, so off-origin top-level loads are also refused here. */
    fun intercept(wv: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (!allowsMainFrame(wv, request.url.toString(), request.isForMainFrame)) {
            return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        return DevHooks.intercept(request.url.toString())
    }

    /** A crashed renderer must not take the app down; the dead web view is dropped. */
    fun dropDead(view: WebView): Boolean {
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
        return true
    }

    fun openExternally(context: Context, uri: Uri) {
        if (uri.scheme?.lowercase() !in setOf("http", "https", "mailto", "tel")) return
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
        }
    }
}

/** Full-screen page content. Only a tapped link leaves the content origin, and it opens in the browser. */
@Composable
fun ContentWebView(url: String, modifier: Modifier = Modifier, onLoaded: ((WebView) -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    val loaded by rememberUpdatedState(onLoaded)
    var fullscreen by remember { mutableStateOf<Fullscreen?>(null) }
    BackHandler(fullscreen != null) { fullscreen?.exit() }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                ContentPolicy.configure(this)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (ContentPolicy.allowsMainFrame(view, request.url.toString(), request.isForMainFrame)) return false
                        if (request.hasGesture()) ContentPolicy.openExternally(view.context, request.url)
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                        ContentPolicy.intercept(view, request)

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) =
                        ContentPolicy.dropDead(view)

                    override fun onPageFinished(view: WebView, url: String) {
                        Downloads.watchNames(view)
                        if (url == view.getTag(R.id.loaded_url)) loaded?.invoke(view)
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                        fullscreen?.close()
                        fullscreen = Fullscreen(ctx.activity(), view, callback) { fullscreen = null }
                    }

                    override fun onHideCustomView() { fullscreen?.close() }
                }
                setDownloadListener { u, _, cd, mime, _ -> Downloads.start(this, u, cd, mime, scope) }
            }
        },
        update = { wv ->
            if (wv.getTag(R.id.loaded_url) != url) {
                wv.setTag(R.id.loaded_url, url)
                ContentPolicy.origin(wv, url)
                wv.loadUrl(url)
            }
        },
        onRelease = {
            fullscreen?.close()
            it.destroy()
        },
    )
}

@Composable
fun OfflineWebView(file: File, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = true
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.hasGesture()) ContentPolicy.openExternally(view.context, request.url)
                        return true
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) = ContentPolicy.dropDead(view)
                }
                loadUrl(Uri.fromFile(file).toString())
            }
        },
        onRelease = { it.destroy() },
    )
}

fun saveOfflineCopy(wv: WebView, store: OfflineStore, id: String, title: String, kind: String? = null) {
    val target = store.archive(id)
    val tmp = File(target.path + ".tmp")
    wv.saveWebArchive(tmp.path, false) { path ->
        if (path != null && tmp.renameTo(target)) store.saved(id, title, kind) else tmp.delete()
    }
}

suspend fun WebView.evaluate(script: String): Any? = suspendCancellableCoroutine { c ->
    evaluateJavascript(script) { c.resume(JSONArray("[$it]").opt(0)) }
}

private fun Context.activity(): Activity =
    generateSequence(this) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().first()

/** A page's fullscreen element (presenting, prototype), shown over the whole app with the system bars hidden. */
private class Fullscreen(
    activity: Activity,
    private val view: View,
    private val callback: WebChromeClient.CustomViewCallback,
    private val onClosed: () -> Unit,
) {
    private val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
    private var open = true

    init {
        activity.findViewById<ViewGroup>(android.R.id.content)
            .addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** Idempotent: WebView may or may not call onHideCustomView after [exit]. */
    fun close() {
        if (!open) return
        open = false
        (view.parent as? ViewGroup)?.removeView(view)
        bars.show(WindowInsetsCompat.Type.systemBars())
        onClosed()
    }

    fun exit() {
        close()
        callback.onCustomViewHidden()
    }
}

/**
 * Page downloads, pulled by the app with evaluateJavascript (main frame only), so no frame gets an object to call.
 * Content is served with CSP `sandbox`, so the main frame and Design's artboard frames all have opaque origins
 * and an origin-limited message listener could not tell them apart.
 */
private object Downloads {
    private const val STATE = "window.__artifoldDl"
    private const val MAX_META = 64 * 1024
    private val gate = DownloadGate()

    /** A `blob:` download carries no name (empty Content-Disposition), so remember the clicked `a[download]`. */
    fun watchNames(wv: WebView) = wv.evaluateJavascript(
        """
        if (!$STATE?.hooked) {
          $STATE = Object.assign($STATE || {}, { hooked: true });
          addEventListener('click', e => {
            const a = e.composedPath()[0]?.closest?.('a[download]');
            if (a && /^(blob|data):/i.test(a.href)) $STATE.name = { v: a.download, t: Date.now() };
          }, true);
        }
        """.trimIndent(),
        null,
    )

    fun start(wv: WebView, url: String, cd: String?, mime: String?, scope: CoroutineScope) {
        // Ignored, not queued: a page may fire downloads in a loop.
        if (!gate.tryStart()) return
        val ctx = wv.context
        val scheme = url.substringBefore(':').lowercase()
        // No http(s): a frame's attachment response would otherwise open the browser without a tap.
        if (scheme != "blob" && scheme != "data") return toast(ctx, "This download is not supported.").also { gate.finish() }
        if (url.length > MAX_BASE64_CHARS + 1024) return toast(ctx, TOO_LARGE).also { gate.finish() }
        val key = JSONObject.quote(UUID.randomUUID().toString())
        // Started at once: Design revokes the blob URL about 1 s after the click.
        wv.evaluateJavascript(fetchScript(key, url), null)
        scope.launch {
            val error = attempt {
                try {
                    withTimeoutOrNull(60_000) { pull(wv, key, url, cd, mime) } ?: error("timed out")
                } finally {
                    // Cancelled scope or detached view: the web view is destroyed (screen left, or renderer dropped).
                    if (scope.isActive && wv.isAttachedToWindow) wv.evaluateJavascript("delete $STATE[$key]", null)
                }
            }
            // Page-provided text never reaches the toast.
            if (error != null) toast(ctx, if (error == TOO_LARGE) TOO_LARGE else "Download failed.")
        }.invokeOnCompletion { gate.finish() }
    }

    private suspend fun pull(wv: WebView, key: String, url: String, cd: String?, mime: String?) {
        var meta: JSONObject? = null
        while (meta == null) {
            meta = wv.evalBounded("$STATE[$key].done ? JSON.stringify($STATE[$key].meta) : null", MAX_META)?.let(::JSONObject)
            if (meta == null) delay(100)
        }
        if (meta.optBoolean("tooLarge")) error(TOO_LARGE)
        if (meta.has("error")) error("page error")
        val length = meta.getInt("length")
        require(length <= MAX_BASE64_CHARS) { TOO_LARGE }
        val data = Base64Collector()
        for (i in 0 until length step DOWNLOAD_CHUNK) {
            val chunk = wv.evalBounded("$STATE[$key].data.slice($i, ${i + DOWNLOAD_CHUNK})", DOWNLOAD_CHUNK) ?: error("missing chunk")
            withContext(Dispatchers.Default) { data.add(chunk) }
        }
        val name = meta.optString("name").ifEmpty { null } ?: URLUtil.guessFileName(url, cd, mime)
        shareFile(wv.context, safeFileName(name, mime), mime, data.bytes())
    }

    private fun fetchScript(key: String, url: String) = """
        (() => {
          const n = ($STATE ||= {}).name;
          delete $STATE.name;
          const s = $STATE[$key] = { meta: { name: n && Date.now() - n.t < 2000 ? String(n.v) : '' } };
          fetch(${JSONObject.quote(url)}).then(r => r.blob()).then(b => {
            if (b.size > $MAX_DOWNLOAD_BYTES) { s.meta.tooLarge = true; return; }
            return new Promise((ok, no) => {
              const r = new FileReader();
              r.onload = () => ok(r.result);
              r.onerror = () => no(r.error);
              r.readAsDataURL(b);
            }).then(u => {
              s.data = u.slice(u.indexOf(',') + 1);
              s.meta.length = s.data.length;
            });
          }).catch(e => { s.meta.error = true; }).finally(() => { s.done = true; });
        })()
    """.trimIndent()

    /** [expr]'s value through [boundedJs]: a string, or null while not ready; anything else fails the download. */
    private suspend fun WebView.evalBounded(expr: String, max: Int): String? {
        val v = suspendCancellableCoroutine { c ->
            // evaluateJavascript hands back JSON.
            evaluateJavascript(boundedJs(expr, max)) { c.resume(JSONArray("[$it]").opt(0)) }
        }
        require(v == JSONObject.NULL || v is String) { "unexpected page value" }
        return v as? String
    }

    private fun toast(ctx: Context, text: String) = Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
}
