package app.artifold.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DesignServices
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.artifold.core.Page
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.lang.ref.WeakReference

/** Page snapshots keyed by `id@version`, in memory and in the cache dir. */
object ThumbnailCache {
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private fun file(ctx: Context, key: String) = File(File(ctx.cacheDir, "thumbs"), key.replace('/', '_') + ".jpg")

    fun get(ctx: Context, key: String): Bitmap? = memory.get(key) ?: file(ctx, key).takeIf { it.exists() }
        ?.let { BitmapFactory.decodeFile(it.path) }?.also { memory.put(key, it) }

    fun put(ctx: Context, key: String, bmp: Bitmap) {
        memory.put(key, bmp)
        runCatching {
            file(ctx, key).apply { parentFile?.mkdirs() }.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        }
    }

    fun clear(ctx: Context) {
        memory.evictAll()
        File(ctx.cacheDir, "thumbs").deleteRecursively()
    }
}

/** Renders thumbnails one at a time in a single hidden web view, so a list never holds live web views. */
object ThumbnailRenderer {
    private const val W = 480
    private const val H = 360
    private var activity: WeakReference<ComponentActivity>? = null
    private var webView: WebView? = null
    private var requested: String? = null
    private var failed = false
    private var onFinished: (() -> Unit)? = null
    private val lock = Mutex()

    fun attach(a: ComponentActivity) { activity = WeakReference(a) }

    fun detach(a: ComponentActivity) {
        if (activity?.get() !== a) return
        webView?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        webView = null
        activity = null
    }

    suspend fun image(ctx: Context, page: Page): Bitmap? {
        val key = "${page.id}@${page.version}"
        withContext(Dispatchers.IO) { ThumbnailCache.get(ctx, key) }?.let { return it }
        val url = page.thumbUrl ?: return null
        return lock.withLock {
            withContext(Dispatchers.IO) { ThumbnailCache.get(ctx, key) }
                ?: render(url)?.also { withContext(Dispatchers.IO) { ThumbnailCache.put(ctx, key, it) } }
        }
    }

    private suspend fun render(url: String): Bitmap? {
        val wv = attached() ?: return null
        val done = CompletableDeferred<Unit>()
        onFinished = { done.complete(Unit) }
        requested = url
        failed = false
        try {
            ContentPolicy.origin(wv, url)
            wv.loadUrl(url)
            withTimeoutOrNull(15_000) { done.await() } ?: return null
            delay(700) // let scripts paint
            // Error pages (offline, expired token) must not be cached as the page's thumbnail.
            if (failed || wv.width == 0 || webView !== wv) return null
            val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val scale = W.toFloat() / wv.width
            Canvas(bmp).apply { scale(scale, scale) }.also(wv::draw)
            return bmp
        } finally {
            onFinished = null
            requested = null
            if (webView === wv) wv.loadUrl("about:blank")
        }
    }

    /** Chromium only paints a web view in a window, so the renderer sits under the app's content. */
    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun attached(): WebView? {
        webView?.let { return it }
        val a = activity?.get() ?: return null
        val density = a.resources.displayMetrics.density
        val wv = WebView(a).apply {
            ContentPolicy.configure(this)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            isFocusable = false
            setOnTouchListener { _, _ -> true } // never takes taps meant for the content above
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) =
                    !ContentPolicy.allowsMainFrame(view, request.url.toString(), request.isForMainFrame)
                override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                    ContentPolicy.intercept(view, request)
                override fun onPageFinished(view: WebView, url: String) {
                    // Same-origin rather than equal: the signed URL may redirect within the content origin.
                    if (requested != null && url != "about:blank" && ContentPolicy.allowsMainFrame(view, url, true)) onFinished?.invoke()
                }
                override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (request.isForMainFrame) failed = true
                }
                override fun onReceivedHttpError(view: WebView, request: android.webkit.WebResourceRequest, response: android.webkit.WebResourceResponse) {
                    if (request.isForMainFrame) failed = true
                }
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    if (webView === view) webView = null
                    failed = true
                    onFinished?.invoke()
                    return ContentPolicy.dropDead(view)
                }
            }
        }
        (a.window.decorView as ViewGroup).addView(wv, 0, ViewGroup.LayoutParams((W * density).toInt(), (H * density).toInt()))
        webView = wv
        return wv
    }
}

@Composable
fun Thumbnail(page: Page, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<Bitmap?>(null, page.id, page.version) { value = ThumbnailRenderer.image(ctx, page) }
    Box(
        modifier.fillMaxWidth().aspectRatio(4f / 3f).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(4f / 3f), contentScale = ContentScale.Crop)
        } else if (page.thumbUrl == null) {
            val icon = when {
                page.deletedAt != null -> Icons.Outlined.Delete
                page.kind == "board" -> Icons.Outlined.Draw
                page.kind == "sheet" -> Icons.Outlined.TableChart
                page.kind == "design" -> Icons.Outlined.DesignServices
                else -> Icons.AutoMirrored.Outlined.Article
            }
            Icon(
                icon, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
