package app.kardo.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.kardo.QuickCopyActivity
import app.kardo.R

/** The launcher receives only static UI and actions. Vault contents stay in the app. */
class KardoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_kardo)
            views.setOnClickPendingIntent(R.id.widget_search, action(context))
            views.setOnClickPendingIntent(R.id.widget_root, action(context))
            manager.updateAppWidget(id, views)
        }
    }

    private fun action(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 3,
            Intent(context, QuickCopyActivity::class.java).setAction("app.kardo.SEARCH")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, KardoWidget::class.java))
            KardoWidget().onUpdate(context, manager, ids)
        }
    }
}
