package app.artifold

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import app.artifold.core.ApiClient
import app.artifold.core.MemoryTokenStore
import app.artifold.core.OfflineStore
import app.artifold.core.PendingOpsStore
import app.artifold.core.PageFilter
import app.artifold.core.PageTab
import app.artifold.core.WidgetState
import app.artifold.core.widgetPins
import app.artifold.widget.PinsWidget
import app.artifold.core.Pkce
import app.artifold.core.PushRegistrar
import app.artifold.core.refFragment
import app.artifold.push.fcmTokens
import app.artifold.core.UnauthorizedException
import app.artifold.core.User
import app.artifold.core.serverUrl
import app.artifold.ui.ThemeMode
import app.artifold.ui.attempt
import app.artifold.ui.ThumbnailCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.io.File

class AppModel(private val app: Application, val isMock: Boolean) {
    private val store = SecureStore(app)
    private val settings = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    val scope = MainScope()
    private val pushTokens = if (isMock) null else fcmTokens(app)
    private val push = PushRegistrar(pushTokens)

    private var client by mutableStateOf(
        if (isMock) DevHooks.mockApi(MemoryTokenStore()) ?: error("mock API is debug-only")
        else serverUrl(settings.getString("server", null) ?: BuildConfig.BASE_URL)?.let(::clientFor),
    )

    /** Only read once a server is set: every screen past sign-in needs one. */
    val api: ApiClient get() = client ?: error("no server set")
    val hasServer get() = client != null

    private fun clientFor(url: okhttp3.HttpUrl) = ApiClient(url, store) {
        main.post {
            clearLocalData()
            // The session is gone, so only the local token can be dropped.
            scope.launch { push.unregister(null) }
        }
    }

    /** Saves the server the user typed; false when it is not a valid https address. */
    fun chooseServer(input: String): Boolean {
        val url = serverUrl(input) ?: return false.also { error = "Enter the https address of your Artifold server." }
        settings.edit { putString("server", url.toString()) }
        offline.clear()
        pending.clear()
        error = null
        client = clientFor(url)
        return true
    }

    /** Forgets the server; only offered while signed out, and drops any token meant for the old one. */
    fun forgetServer() {
        scope.launch { push.unregister(null) }
        client?.tokens?.token = null
        store.pendingVerifier = null
        settings.edit { remove("server") }
        offline.clear()
        pending.clear()
        error = null
        client = null
    }

    val offline = OfflineStore(File(app.cacheDir, "offline"))
    val pending = PendingOpsStore(File(app.noBackupFilesDir, "pending-ops"))

    var user by mutableStateOf<User?>(null)
        private set
    var starting by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
    var unread by mutableIntStateOf(0)
    /** A page to open once signed in, from a notification tap: page id and URL fragment. A blank id is a note about the account. */
    var pendingPage by mutableStateOf<Pair<String, String?>?>(null)
    var theme by mutableStateOf(
        ThemeMode.entries.firstOrNull { it.name == settings.getString("theme", null) } ?: ThemeMode.System,
    )
        private set

    fun chooseTheme(mode: ThemeMode) {
        theme = mode
        settings.edit { putString("theme", mode.name) }
    }

    /** True when a token is stored but the server could not be reached to confirm it. */
    val canRetry get() = !starting && user == null && client?.tokens?.token != null

    fun start() = scope.launch {
        starting = true
        val api = client
        if (api?.tokens?.token != null) {
            try {
                val u = api.me()
                user = u
                syncPins()
                scope.launch { push.register(api, u.push) }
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
            syncPins()
            // The token response has no `push`; `me` does.
            scope.launch {
                val me = try {
                    api.me()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (me != null) { user = me; push.register(api, me.push) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        }
    }

    fun signOut() = scope.launch {
        push.unregister(api)
        runCatching { api.logout() }
        api.tokens.token = null
        clearLocalData()
    }

    /** FCM issued a new token; register it if signed in, else the next sign-in will. */
    fun onPushToken(token: String) = main.post {
        val u = user ?: return@post
        scope.launch { push.register(api, u.push, token) }
    }

    fun syncPins() {
        val api = client ?: return
        if (user == null) return
        scope.launch {
            attempt {
                val pins = widgetPins(api.pageList(PageFilter(PageTab.All)).pages)
                if (user != null && client === api) PinsWidget.publish(app, WidgetState(signedIn = true, pins = pins))
            }
        }
    }

    suspend fun togglePin(id: String, on: Boolean) {
        api.setPinned(id, on)
        syncPins()
    }

    fun refreshUnread() {
        if (user == null) return
        scope.launch { attempt { unread = api.notifications(limit = 1).unread } }
    }

    fun markPageRead(pageId: String) {
        scope.launch { attempt { unread = api.markPageRead(pageId) } }
    }

    fun openFromPush(pageId: String, ref: String?) {
        pendingPage = pageId to refFragment(ref)
    }

    /** True once, on Android 13+, when this server sends FCM pushes and the build has Firebase. */
    fun takeNotificationAsk(): Boolean {
        if (Build.VERSION.SDK_INT < 33 || pushTokens == null || "fcm" !in user?.push.orEmpty()) return false
        if (settings.getBoolean("asked_notifications", false)) return false
        settings.edit { putBoolean("asked_notifications", true) }
        return true
    }

    /** Drops what pages left on the device: thumbnails and the web views' cookies, storage and cache. */
    private fun clearLocalData() {
        user = null
        unread = 0
        pendingPage = null
        ThumbnailCache.clear(app)
        offline.clear()
        pending.clear()
        PinsWidget.publish(app, WidgetState())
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
