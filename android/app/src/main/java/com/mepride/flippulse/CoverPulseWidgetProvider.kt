package com.mepride.flippulse

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class CoverPulseWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        renderAll(context)
        refreshAsync(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            refreshAsync(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.mepride.flippulse.ACTION_REFRESH"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun refreshAsync(context: Context) {
            val appCtx = context.applicationContext
            scope.launch {
                TelemetryClient.fetchAndCache(appCtx)
                renderAll(appCtx)
            }
        }

        fun renderAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, CoverPulseWidgetProvider::class.java)
            val ids = manager.getAppWidgetIds(component)
            if (ids.isEmpty()) return

            val bitmap = CoverCanvasRenderer.renderSnapshot(
                snapshot = PulsePrefs.getCachedSnapshot(context),
                error = PulsePrefs.getLastError(context),
                lastSyncMs = PulsePrefs.getLastSyncMs(context),
            )

            val refreshIntent = Intent(context, CoverPulseWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                1001,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val views = RemoteViews(context.packageName, R.layout.widget_cover_pulse).apply {
                setImageViewBitmap(R.id.iv_cover_canvas, bitmap)
                setOnClickPendingIntent(R.id.hit_refresh_top, refreshPending)
                setOnClickPendingIntent(R.id.hit_refresh_pill, refreshPending)
            }

            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }
    }
}
