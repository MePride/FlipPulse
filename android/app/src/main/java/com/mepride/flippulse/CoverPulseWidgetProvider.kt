package com.mepride.flippulse

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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

            val views = buildRemoteViews(context)
            for (id in ids) {
                manager.updateAppWidget(id, views)
            }
        }

        private fun buildRemoteViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_cover_pulse)

            // Unlock-free broadcast refresh on header and refresh button
            val refreshIntent = Intent(context, CoverPulseWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
            }
            val refreshPending = PendingIntent.getBroadcast(
                context,
                1001,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btn_refresh, refreshPending)
            views.setOnClickPendingIntent(R.id.widget_header, refreshPending)

            val snap = PulsePrefs.getCachedSnapshot(context)
            val error = PulsePrefs.getLastError(context)
            val lastSyncMs = PulsePrefs.getLastSyncMs(context)

            if (snap == null) {
                views.setTextViewText(R.id.tv_host, "FlipPulse")
                views.setTextColor(R.id.tv_status_dot, Color.parseColor("#EF4444"))
                views.setTextViewText(R.id.tv_updated, "--:--")
                views.setTextViewText(R.id.tv_ram_title, "RAM -- / -- GB")
                views.setTextViewText(R.id.tv_ram_badge, "OFFLINE")
                views.setProgressBar(R.id.pb_ram, 100, 0, false)
                views.setTextViewText(
                    R.id.tv_sys_sub,
                    if (error.isNotBlank()) error else "打开 FlipPulse 配置 Tailscale IP"
                )
                views.setTextViewText(R.id.tv_agents_count, "0 running")
                views.setTextViewText(R.id.tv_agents_list, "点击右上角 ↻ 刷新")
                views.setTextViewText(R.id.tv_task_1, "—")
                views.setTextViewText(R.id.tv_task_2, "")
                views.setTextViewText(R.id.tv_task_3, "")
                return views
            }

            val online = error.isBlank()
            val dotColor = when {
                !online -> "#EF4444"
                snap.tasksError > 0 -> "#EF4444"
                snap.tasksWaiting > 0 -> "#F59E0B"
                else -> "#22C55E"
            }
            views.setTextColor(R.id.tv_status_dot, Color.parseColor(dotColor))
            views.setTextViewText(R.id.tv_host, snap.hostName)

            val timeStr = if (lastSyncMs > 0L) {
                SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastSyncMs))
            } else {
                "--:--"
            }
            views.setTextViewText(R.id.tv_updated, if (online) timeStr else "ERR")

            // Memory & CPU
            val ramPctInt = snap.memUsedPercent.toInt().coerceIn(0, 100)
            val pressureColor = when (snap.memPressure.lowercase(Locale.ROOT)) {
                "critical" -> "#EF4444"
                "warn" -> "#F59E0B"
                else -> if (ramPctInt >= 85) "#F59E0B" else "#38BDF8"
            }
            views.setTextViewText(
                R.id.tv_ram_title,
                String.format(Locale.US, "RAM %.1f / %.0f GB", snap.memUsedGb, snap.memTotalGb)
            )
            views.setTextViewText(
                R.id.tv_ram_badge,
                String.format(Locale.US, "%d%% · %s", ramPctInt, snap.memPressure.uppercase(Locale.ROOT))
            )
            views.setTextColor(R.id.tv_ram_badge, Color.parseColor(pressureColor))
            views.setProgressBar(R.id.pb_ram, 100, ramPctInt, false)
            views.setTextViewText(
                R.id.tv_sys_sub,
                String.format(
                    Locale.US,
                    "CPU %.0f%% · Load %.1f · Comp %.1fG · Swap %dM",
                    snap.cpuUsagePercent,
                    snap.load1m,
                    snap.memCompressedGb,
                    snap.swapUsedMb
                )
            )

            // AI Agents
            views.setTextViewText(
                R.id.tv_agents_count,
                "${snap.agentsActive} active / ${snap.agents.size}"
            )
            val agentsLine = if (snap.agents.isEmpty()) {
                "No AI agents detected"
            } else {
                snap.agents.take(5).joinToString("  ") { a ->
                    val glyph = if (a.status == "active") "●" else "○"
                    val extra = when {
                        a.detail.isNotBlank() -> "(${a.detail})"
                        a.cpuPct >= 2.0 -> " ${a.cpuPct.toInt()}%"
                        else -> ""
                    }
                    "$glyph ${a.name}$extra"
                }
            }
            views.setTextViewText(R.id.tv_agents_list, agentsLine)

            // Tasks
            val taskHeader = buildString {
                append("TASKS")
                if (snap.tasksWaiting > 0) append(" · ${snap.tasksWaiting} WAIT")
                if (snap.tasksError > 0) append(" · ${snap.tasksError} ERR")
                else if (snap.tasksRunning > 0) append(" · ${snap.tasksRunning} RUN")
            }
            views.setTextViewText(R.id.tv_tasks_header, taskHeader)

            val taskIds = intArrayOf(R.id.tv_task_1, R.id.tv_task_2, R.id.tv_task_3)
            for (i in taskIds.indices) {
                val task = snap.tasks.getOrNull(i)
                if (task == null) {
                    views.setTextViewText(taskIds[i], if (i == 0) "No active tasks" else "")
                } else {
                    val icon = when (task.status) {
                        "waiting" -> "▲"
                        "error" -> "✕"
                        "done" -> "✓"
                        else -> "▶"
                    }
                    val pct = task.progress?.let { " $it%" }.orEmpty()
                    views.setTextViewText(taskIds[i], "$icon [${task.agent}] ${task.title}$pct")
                    val taskColor = when (task.status) {
                        "waiting" -> "#F59E0B"
                        "error" -> "#EF4444"
                        "done" -> "#22C55E"
                        else -> "#F8FAFC"
                    }
                    views.setTextColor(taskIds[i], Color.parseColor(taskColor))
                }
            }

            return views
        }
    }
}
