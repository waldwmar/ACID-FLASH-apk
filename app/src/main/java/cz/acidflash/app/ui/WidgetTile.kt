package cz.acidflash.app.ui

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import cz.acidflash.app.MainActivity
import cz.acidflash.app.R
import cz.acidflash.app.core.PairingStore

/** Widget na ploše: stav spárovaného PC a rychlé otevření aplikace. */
class AcidWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pcs = PairingStore.list(context)
        val status = if (pcs.isEmpty()) "PC nespárováno – klepni a spáruj"
        else "Spárováno: ${pcs.joinToString { it.name }}"
        for (id in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_acid)
            views.setTextViewText(R.id.widget_status, status)
            val intent = Intent(context, MainActivity::class.java)
            val pending = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_title, pending)
            views.setOnClickPendingIntent(R.id.widget_status, pending)
            appWidgetManager.updateAppWidget(id, views)
        }
    }
}

/** Rychlá dlaždice: otevře aplikaci na záloze. */
class BackupTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}
