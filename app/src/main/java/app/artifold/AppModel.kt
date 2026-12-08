package app.artifold

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.artifold.core.ApiClient
import app.artifold.core.MemoryTokenStore
import app.artifold.core.Pkce
import app.artifold.core.UnauthorizedException
import app.artifold.core.User
import app.artifold.ui.ThemeMode
import app.artifold.ui.ThumbnailCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

class AppModel(private val app: Application, val isMock: Boolean) {
    private val store = SecureStore(app)
    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    val scope = MainScope()

    val api: ApiClient = if (isMock) {
        DevHooks.mockApi(MemoryTokenStore()) ?: error("mock API is debug-only")
    } else {
        ApiClient(BuildConfig.BASE_URL.toHttpUrl(), store) { main.post { clearLocalData() } }
    }

    var user by mutableStateOf<User?>(null)
        private set
    var starting by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
    var theme by mutableStateOf(
        ThemeMode.entries.firstOrNull { it.name == settings.getString("theme", null) } ?: ThemeMode.System,
    )
        private set

    fun chooseTheme(mode: ThemeMode) {
        theme = mode
        settings.edit { putString("theme", mode.name) }
    }

    /** True when a token is stored but the server could not be reached to confirm it. */
    val canRetry get() = !starting && user == null && api.tokens.token != null

    fun start() = scope.launch {
        starting = true
        if (api.tokens.token != null) {
            try {
                user = api.me()
            } catch (_: UnauthorizedException) {
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message
            }
        }
        starting = false
    }

    fun beginSignIn(context: Context) {
        error = null
        if (isMock) {
            scope.launch { finishSignIn("mock-code", "mock-verifier") }
            return
        }
        val verifier = Pkce.verifier()
        store.pendingVerifier = verifier
        val url = Pkce.startUrl(api.baseUrl, Pkce.challenge(verifier))
        try {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url.toString()))
        } catch (_: ActivityNotFoundException) {
            error = "No browser is installed to sign in with."
        }
    }

    /** Handles `artifold://auth?code=…`; only a sign-in this app started (a stored verifier) is honoured. */
    fun handleRedirect(uri: String) {
        val code = Pkce.code(uri) ?: return
        val verifier = store.pendingVerifier ?: return
        scope.launch { finishSignIn(code, verifier) }
    }

    private suspend fun finishSignIn(code: String, verifier: String) {
        try {
            val out = api.exchange(code, verifier)
            // Cleared only on success, so a junk redirect cannot break the sign-in in progress.
            store.pendingVerifier = null
            api.tokens.token = out.token
            user = out.user
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        }
    }

    fun signOut() = scope.launch {
        runCatching { api.logout() }
        api.tokens.token = null
        clearLocalData()
    }

    /** Drops what pages left on the device: thumbnails and the web views' cookies, storage and cache. */
    private fun clearLocalData() {
        user = null
        ThumbnailCache.clear(app)
        CookieManager.getInstance().removeAllCookies(null)
        WebStorage.getInstance().deleteAllData()
        WebView(app).apply { clearCache(true); destroy() }
    }
}

class ArtifoldApplication : Application() {
    private var model: AppModel? = null

    fun model(mock: Boolean): AppModel = model ?: AppModel(this, mock).also {
        model = it
        it.start()
    }
}
