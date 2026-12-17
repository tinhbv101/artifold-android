package app.artifold.push

import android.content.Context
import androidx.core.content.ContextCompat
import app.artifold.ArtifoldApplication
import app.artifold.core.PushTokens
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Background pushes are drawn by the system; a tap opens MainActivity with `page_id` and `ref` extras. */
class ArtifoldMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        // FCM calls this off the main thread; creating the model there could race MainActivity.
        ContextCompat.getMainExecutor(this).execute { (application as ArtifoldApplication).model(false).onPushToken(token) }
    }

    // Foreground pushes are not drawn; the bell's count is refreshed instead.
    override fun onMessageReceived(message: RemoteMessage) {
        ContextCompat.getMainExecutor(this).execute { (application as ArtifoldApplication).model(false).refreshUnread() }
    }
}

/** FCM tokens, or null when the build has no google-services.json and Firebase never started. */
fun fcmTokens(context: Context): PushTokens? {
    if (FirebaseApp.getApps(context).isEmpty()) return null
    return object : PushTokens {
        override suspend fun token(): String? = FirebaseMessaging.getInstance().token.await()
        override suspend fun delete() { FirebaseMessaging.getInstance().deleteToken().await() }
    }
}

internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener(Runnable::run) { t ->
        if (t.isSuccessful) cont.resume(t.result)
        // A cancelled task is a plain failure here, so best-effort callers swallow it instead of being cancelled.
        else cont.resumeWithException(t.exception ?: IllegalStateException("Task cancelled."))
    }
}
