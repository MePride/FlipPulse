package com.mepride.flippulse

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Display
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

class PulseMonitorService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var screenReceiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON) {
                if (!PulsePrefs.isCoverAutoShowEnabled(context)) return
                scope.launch(Dispatchers.Main) {
                    // Wait briefly for One UI SubHomeActivity wake transition, then place FlipPulse on top
                    delay(180L)
                    maybeLaunchOnCoverDisplay()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!screenReceiverRegistered) {
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
            registerReceiver(screenReceiver, filter)
            screenReceiverRegistered = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val initialNotif = buildLiveNotification(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, initialNotif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, initialNotif)
        }

        if (PulsePrefs.isEmbeddedTsEnabled(this)) {
            scope.launch {
                EmbeddedTailscale.ensureStarted(applicationContext)
            }
        }

        startPolling()
        return START_STICKY
    }

    private fun maybeLaunchOnCoverDisplay() {
        if (!Settings.canDrawOverlays(this)) return
        val dm = getSystemService(DisplayManager::class.java) ?: return
        val displays = dm.displays
        val mainDisplay = displays.firstOrNull { it.displayId == Display.DEFAULT_DISPLAY }
        val coverDisplay = displays.firstOrNull {
            it.displayId != Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON
        } ?: return

        // Only auto-show on cover screen when inner screen is OFF (folded / Tent Mode)
        if (mainDisplay != null && mainDisplay.state == Display.STATE_ON) return

        runCatching {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                )
            }
            val options = ActivityOptions.makeBasic()
                .setLaunchDisplayId(coverDisplay.displayId)
                .toBundle()
            startActivity(launchIntent, options)
        }
    }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                val res = TelemetryClient.fetchAndCache(applicationContext)
                val snap = res.getOrNull() ?: PulsePrefs.getCachedSnapshot(applicationContext)
                val err = if (res.isSuccess) "" else PulsePrefs.getLastError(applicationContext)
                CoverPulseWidgetProvider.renderAll(applicationContext)
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIF_ID, buildLiveNotification(snap, err))
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    override fun onDestroy() {
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        pollJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "FlipPulse Live Status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Live Mac memory & AI quota status for Cover Screen & Now Bar"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildLiveNotification(snap: TelemetrySnapshot?, error: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this,
            2001,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title: String
        val text: String
        val shortChip: String
        val progress: Int

        if (snap == null) {
            title = "FlipPulse · Offline"
            text = if (error.isNotBlank()) error else "Waiting for Mac daemon over Tailscale"
            shortChip = "OFFLINE"
            progress = 0
        } else {
            val ramPct = snap.memUsedPercent.roundToInt().coerceIn(0, 100)
            val codexRem = snap.quotaById("codex")?.remainingPercent?.roundToInt()
            val topSession = snap.sessions.firstOrNull()
            title = buildString {
                append(snap.hostName)
                append(" · RAM ")
                append(ramPct)
                append("%")
                if (codexRem != null) {
                    append(" · Codex ")
                    append(codexRem)
                    append("%")
                }
            }
            text = if (topSession != null) {
                "[${topSession.agent}] ${topSession.title}" +
                    (if (topSession.metric.isNotBlank()) " · ${topSession.metric}" else "")
            } else {
                String.format(Locale.US, "%.1f/%.0fGB · CPU %.0f%%", snap.memUsedGb, snap.memTotalGb, snap.cpuUsagePercent)
            }
            shortChip = when {
                snap.tasksWaiting > 0 -> "WAIT ${snap.tasksWaiting}"
                codexRem != null -> "RAM $ramPct% · C$codexRem%"
                else -> "RAM $ramPct%"
            }
            progress = topSession?.progress ?: ramPct
        }

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pulse_small)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .setColor(Color.parseColor("#38BDF8"))

        if (Build.VERSION.SDK_INT >= 36) {
            builder.setShortCriticalText(shortChip)
            builder.extras.putBoolean("android.requestPromotedOngoing", true)
            val style = Notification.ProgressStyle()
                .setProgress(progress.coerceIn(0, 100))
                .setStyledByProgress(true)
            builder.setStyle(style)
        } else {
            builder.setProgress(100, progress.coerceIn(0, 100), false)
        }

        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "flippulse_live_status"
        private const val NOTIF_ID = 9847
        private const val POLL_INTERVAL_MS = 15_000L
        const val ACTION_STOP = "com.mepride.flippulse.ACTION_STOP"

        fun start(context: Context) {
            val intent = Intent(context, PulseMonitorService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, PulseMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
