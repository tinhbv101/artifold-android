package app.artifold.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.artifold.DevHooks
import app.artifold.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayInputStream

/** Rules shared by every web view that shows page content. */
object ContentPolicy {
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(wv: WebView) = wv.settings.run {
        // JavaScript on, no bridge into the app (no addJavascriptInterface anywhere), no local files.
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
fun ContentWebView(url: String, modifier: Modifier = Modifier) {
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
                }
            }
        },
        update = { wv ->
            if (wv.getTag(R.id.loaded_url) != url) {
                wv.setTag(R.id.loaded_url, url)
                ContentPolicy.origin(wv, url)
                wv.loadUrl(url)
            }
        },
        onRelease = { it.destroy() },
    )
}
