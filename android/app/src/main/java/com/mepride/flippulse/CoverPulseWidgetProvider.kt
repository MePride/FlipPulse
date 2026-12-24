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
        when (intent.action) {
            ACTION_REFRESH -> refreshAsync(context)
            ACTION_TOGGLE_THEME -> {
                PulsePrefs.toggleTheme(context)
                renderAll(context)
            }
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.mepride.flippulse.ACTION_REFRESH"
        const val ACTION_TOGGLE_THEME = "com.mepride.flippulse.ACTION_TOGGLE_THEME"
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

            val hostStates = PulsePrefs.getHostStates(context)
            val activeId = PulsePrefs.getActiveHostId(context)
            val active = hostStates.firstOrNull { it.config.id == activeId } ?: hostStates.firstOrNull()
            val bitmap = CoverCanvasRenderer.renderSnapshot(
                snapshot = active?.snapshot ?: PulsePrefs.getCachedSnapshot(context),
                error = active?.error ?: PulsePrefs.getLastError(context),
                lastSyncMs = active?.lastSyncMs ?: PulsePrefs.getLastSyncMs(context),
                theme = PulsePrefs.getTheme(context),
                hosts = hostStates,
                activeHostId = active?.config?.id.orEmpty(),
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

            val themeIntent = Intent(context, CoverPulseWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_THEME
            }
            val themePending = PendingIntent.getBroadcast(
                context,
                1002,
                themeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val views = RemoteViews(context.packageName, R.layout.widget_cover_pulse).apply {
                setImageViewBitmap(R.id.iv_cover_canvas, bitmap)
                setOnClickPendingIntent(R.id.hit_refresh_pill, refreshPending)
                setOnClickPendingIntent(R.id.hit_theme_pill, themePending)
            }

            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }
    }
}
