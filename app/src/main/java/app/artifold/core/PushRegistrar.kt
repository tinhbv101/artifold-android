package app.artifold.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.TimeSource

/** The device's push token; FCM in the app, a fake in tests. */
interface PushTokens {
    suspend fun token(): String?
    suspend fun delete()
}

/** Registers this device's FCM token with the signed-in server; [tokens] is null when Firebase is not configured. */
class PushRegistrar(private val tokens: PushTokens?, private val timeoutMs: Long = 5_000) {
    private val lock = Mutex()
    // In memory only, so every launch registers again; a server row left by a timed-out sign-out dies with the deleted local token.
    @Volatile private var registered: String? = null
    // Bumped by unregister so a register still in flight cannot mark the next session as registered.
    private val session = AtomicInteger()

    /** Never throws. */
    suspend fun register(api: ApiClient, push: List<String>, token: String? = null) {
        if (tokens == null || "fcm" !in push) return
        val mine = session.get()
        // Fetched before locking: a stuck token() must not block sign-out.
        val t = token ?: tokenOrNull(tokens) ?: return
        lock.withLock {
            if (t == registered || mine != session.get()) return
            // A failure is retried on the next launch or token refresh.
            quietly { api.registerPush("fcm", t); if (mine == session.get()) registered = t }
        }
    }

    /** Best effort and bounded as a whole: drops the server row when [api] is given, then the local token. Never throws. */
    suspend fun unregister(api: ApiClient?) {
        if (tokens == null) return
        session.incrementAndGet()
        val t = registered
        registered = null
        val started = TimeSource.Monotonic.markNow()
        // Lock wait and DELETE share half the budget; an in-flight register POST may hold the lock.
        withTimeoutOrNull(timeoutMs / 2) {
            lock.withLock { if (api != null && t != null) quietly { api.unregisterPush("fcm", t) } }
        }
        // Always runs: a dead local token makes the server prune any row left behind.
        withTimeoutOrNull(timeoutMs - started.elapsedNow().inWholeMilliseconds) { quietly { tokens.delete() } }
    }

    private suspend fun tokenOrNull(tokens: PushTokens): String? = try {
        tokens.token()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}
