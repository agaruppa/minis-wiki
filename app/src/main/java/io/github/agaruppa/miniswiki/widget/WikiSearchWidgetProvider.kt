package io.github.agaruppa.miniswiki.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import io.github.agaruppa.miniswiki.R
import io.github.agaruppa.miniswiki.ui.MainActivity

/**
 * Однострочный виджет поиска Minis Wiki для вставки в карусель Minis Launcher после погоды.
 * Тап по строке мгновенно открывает поиск с фокусом и клавиатурой.
 */
class WikiSearchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (id in appWidgetIds) {
            updateOne(context, appWidgetManager, id, null)
        }
    }

    companion object {
        const val ACTION_QUICK_SEARCH = "io.github.agaruppa.miniswiki.ACTION_QUICK_SEARCH"

        fun updateAll(context: Context, booksCount: Int? = null) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, WikiSearchWidgetProvider::class.java))
            for (id in ids) {
                updateOne(context, mgr, id, booksCount)
            }
        }

        private fun updateOne(
            context: Context,
            mgr: AppWidgetManager,
            widgetId: Int,
            booksCount: Int?,
        ) {
            val rv = RemoteViews(context.packageName, R.layout.widget_search)
            val hint = if (booksCount != null && booksCount > 0) {
                "Поиск в Minis Wiki ($booksCount ZIM)…"
            } else {
                context.getString(R.string.widget_hint)
            }
            rv.setTextViewText(R.id.widget_search_hint, hint)

            val launchIntent = Intent(context, MainActivity::class.java).apply {
                action = ACTION_QUICK_SEARCH
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context,
                widgetId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            rv.setOnClickPendingIntent(R.id.widget_search_root, pi)
            mgr.updateAppWidget(widgetId, rv)
        }
    }
}
