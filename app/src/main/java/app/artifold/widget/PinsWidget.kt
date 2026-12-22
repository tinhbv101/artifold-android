package app.artifold.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.edit
import app.artifold.MainActivity
import app.artifold.R
import app.artifold.core.WIDGET_PINS
import app.artifold.core.WidgetState

class PinsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, render(context, load(context)))
    }

    companion object {
        private const val PREFS = "widget"
        private const val KEY = "state"
        private val ROWS = listOf(R.id.row0, R.id.row1, R.id.row2, R.id.row3)
        private val ICONS = listOf(R.id.icon0, R.id.icon1, R.id.icon2, R.id.icon3)
        private val TITLES = listOf(R.id.title0, R.id.title1, R.id.title2, R.id.title3)

        fun load(ctx: Context) = WidgetState.decode(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

        fun publish(ctx: Context, state: WidgetState) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY, state.encode()) }
            val manager = AppWidgetManager.getInstance(ctx)
            val ids = manager.getAppWidgetIds(ComponentName(ctx, PinsWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, render(ctx, state))
        }

        fun icon(kind: String?) = when (kind) {
            "board" -> R.drawable.ic_kind_board
            "sheet" -> R.drawable.ic_kind_sheet
            "design" -> R.drawable.ic_kind_design
            "doc" -> R.drawable.ic_kind_doc
            "tasks" -> R.drawable.ic_kind_tasks
            "form" -> R.drawable.ic_kind_form
            "dashboard" -> R.drawable.ic_kind_dashboard
            "db" -> R.drawable.ic_kind_db
            else -> R.drawable.ic_kind_page
        }

        private fun open(ctx: Context, request: Int, pageId: String?): PendingIntent {
            val intent = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pageId != null) intent.setData(Uri.parse("artifold://page/" + Uri.encode(pageId))).putExtra("page_id", pageId)
            return PendingIntent.getActivity(ctx, request, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun render(ctx: Context, state: WidgetState) = RemoteViews(ctx.packageName, R.layout.widget_pins).apply {
            val message = when {
                !state.signedIn -> "Sign in"
                state.pins.isEmpty() -> "No pinned pages yet"
                else -> null
            }
            setViewVisibility(R.id.widget_message, if (message == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.widget_message, message.orEmpty())
            setOnClickPendingIntent(R.id.widget_root, open(ctx, WIDGET_PINS, null))
            for (i in 0 until WIDGET_PINS) {
                val pin = state.pins.getOrNull(i)?.takeIf { state.signedIn }
                setViewVisibility(ROWS[i], if (pin == null) View.GONE else View.VISIBLE)
                if (pin == null) continue
                setImageViewResource(ICONS[i], icon(pin.kind))
                setTextViewText(TITLES[i], pin.title)
                setOnClickPendingIntent(ROWS[i], open(ctx, i, pin.id))
            }
        }
    }
}
