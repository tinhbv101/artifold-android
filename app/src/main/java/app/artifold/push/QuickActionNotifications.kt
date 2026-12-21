package app.artifold.push

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import app.artifold.BuildConfig
import app.artifold.MainActivity
import app.artifold.R
import app.artifold.SecureStore
import app.artifold.core.ApiClient
import app.artifold.core.QuickAction
import app.artifold.core.QuickPush
import app.artifold.core.UnauthorizedException
import app.artifold.core.quickResultText
import app.artifold.core.runQuickAction
import app.artifold.core.serverUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

object QuickActionNotifications {
    private const val CHANNEL = "quick_actions"
    private const val EXTRA_ACTION = "quick_action"
    private const val EXTRA_DATA = "quick_data"
    const val NOTE_KEY = "note"
    private const val TIMEOUT_MS = 9_000L

    fun show(context: Context, push: QuickPush) {
        val n = builder(context, push, push.body).apply {
            push.actions.forEachIndexed { i, action -> addAction(action(context, push, action, i)) }
        }.build()
        post(context, push, n)
    }

    fun showResult(context: Context, push: QuickPush, text: String) {
        post(context, push, builder(context, push, text).setOnlyAlertOnce(true).build())
    }

    fun push(intent: Intent): Pair<QuickPush, QuickAction>? {
        val data = intent.getBundleExtra(EXTRA_DATA) ?: return null
        val push = QuickPush.from(data.keySet().associateWith { data.getString(it).orEmpty() }) ?: return null
        val action = QuickAction.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ACTION) } ?: return null
        return push to action
    }

    private fun builder(context: Context, push: QuickPush, text: String) =
        NotificationCompat.Builder(context, channel(context))
            .setSmallIcon(R.drawable.ic_kind_tasks)
            .setContentTitle(push.title.ifBlank { "Artifold" })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPage(context, push))

    private fun openPage(context: Context, push: QuickPush): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra("page_id", push.pageId)
            .putExtra("ref", push.ref)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, requestCode(push, 3), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun action(context: Context, push: QuickPush, action: QuickAction, index: Int): NotificationCompat.Action {
        val bundle = Bundle().apply { push.toMap().forEach { (k, v) -> putString(k, v) } }
        val intent = Intent(context, QuickActionReceiver::class.java)
            .putExtra(EXTRA_ACTION, action.name)
            .putExtra(EXTRA_DATA, bundle)
        val wantsNote = action == QuickAction.RequestChanges
        val mutability = if (wantsNote) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        val pending = PendingIntent.getBroadcast(context, requestCode(push, index), intent, PendingIntent.FLAG_UPDATE_CURRENT or mutability)
        return NotificationCompat.Action.Builder(0, action.label, pending).setAuthenticationRequired(true).apply {
            if (wantsNote) {
                addRemoteInput(RemoteInput.Builder(NOTE_KEY).setLabel("What needs changing?").build())
                setAllowGeneratedReplies(false)
            }
        }.build()
    }

    private fun requestCode(push: QuickPush, index: Int) = (push.pageId + push.ref).hashCode() * 4 + index

    private fun notificationId(push: QuickPush) = (push.ref ?: "").hashCode()

    private fun post(context: Context, push: QuickPush, n: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        NotificationManagerCompat.from(context).notify(push.pageId, notificationId(push), n)
    }

    private fun channel(context: Context): String {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reviews and tasks", NotificationManager.IMPORTANCE_HIGH))
        }
        return CHANNEL
    }

    internal suspend fun perform(context: Context, push: QuickPush, action: QuickAction, note: String?): String {
        val url = serverUrl(context.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("server", null) ?: BuildConfig.BASE_URL)
            ?: return quickResultText(action, UnauthorizedException())
        val result = runCatching {
            withTimeout(TIMEOUT_MS) { ApiClient(url, SecureStore(context)).runQuickAction(push, action, note) }
        }
        return quickResultText(action, result.exceptionOrNull())
    }
}

class QuickActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val (push, action) = QuickActionNotifications.push(intent) ?: return
        val note = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(QuickActionNotifications.NOTE_KEY)?.toString()
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                QuickActionNotifications.showResult(app, push, QuickActionNotifications.perform(app, push, action, note))
            } finally {
                pending.finish()
            }
        }
    }
}
