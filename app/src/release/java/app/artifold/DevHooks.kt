package app.artifold

import android.webkit.WebResourceResponse
import app.artifold.core.ApiClient
import app.artifold.core.TokenStore

/** Release builds carry no mock server. */
object DevHooks {
    fun mockApi(tokens: TokenStore): ApiClient? = null
    fun intercept(url: String): WebResourceResponse? = null
}
