package com.mepride.flippulse

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvDot: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvRam: TextView
    private lateinit var tvPressure: TextView
    private lateinit var pbRam: ProgressBar
    private lateinit var tvCpu: TextView
    private lateinit var tvAgentsHeader: TextView
    private lateinit var tvAgents: TextView
    private lateinit var tvTasksHeader: TextView
    private lateinit var tvTasks: TextView
    private lateinit var etServerUrl: EditText
    private lateinit var etToken: EditText
    private lateinit var swLiveMonitor: MaterialSwitch

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && PulsePrefs.isLiveMonitorEnabled(this)) {
            PulseMonitorService.start(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val container = findViewById<android.view.View>(R.id.main_container)
        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(
                bars.left + dp(14),
                bars.top + dp(14),
                bars.right + dp(14),
                bars.bottom + dp(16)
            )
            insets
        }

        tvDot = findViewById(R.id.tv_main_dot)
        tvTitle = findViewById(R.id.tv_main_title)
        tvRam = findViewById(R.id.tv_main_ram)
        tvPressure = findViewById(R.id.tv_main_pressure)
        pbRam = findViewById(R.id.pb_main_ram)
        tvCpu = findViewById(R.id.tv_main_cpu)
        tvAgentsHeader = findViewById(R.id.tv_main_agents_header)
        tvAgents = findViewById(R.id.tv_main_agents)
        tvTasksHeader = findViewById(R.id.tv_main_tasks_header)
        tvTasks = findViewById(R.id.tv_main_tasks)
        etServerUrl = findViewById(R.id.et_server_url)
        etToken = findViewById(R.id.et_token)
        swLiveMonitor = findViewById(R.id.sw_live_monitor)

        etServerUrl.setText(PulsePrefs.getServerUrl(this))
        etToken.setText(PulsePrefs.getToken(this))
        swLiveMonitor.isChecked = PulsePrefs.isLiveMonitorEnabled(this)

        findViewById<Button>(R.id.btn_main_refresh).setOnClickListener {
            refreshNow()
        }

        findViewById<Button>(R.id.btn_save).setOnClickListener {
            PulsePrefs.setServerUrl(this, etServerUrl.text.toString())
            PulsePrefs.setToken(this, etToken.text.toString())
            val live = swLiveMonitor.isChecked
            PulsePrefs.setLiveMonitorEnabled(this, live)
            applyLiveMonitor(live)
            refreshNow()
            Toast.makeText(this, "已保存并同步", Toast.LENGTH_SHORT).show()
        }

        swLiveMonitor.setOnCheckedChangeListener { _, checked ->
            PulsePrefs.setLiveMonitorEnabled(this, checked)
            applyLiveMonitor(checked)
        }

        renderSnapshot(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
        if (PulsePrefs.getServerUrl(this).isNotBlank()) {
            refreshNow()
        }
    }

    private fun applyLiveMonitor(enabled: Boolean) {
        if (!enabled) {
            PulseMonitorService.stop(this)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            PulseMonitorService.start(this)
        }
    }

    private fun refreshNow() {
        lifecycleScope.launch {
            val res = TelemetryClient.fetchAndCache(this@MainActivity)
            CoverPulseWidgetProvider.renderAll(this@MainActivity)
            renderSnapshot(
                res.getOrNull() ?: PulsePrefs.getCachedSnapshot(this@MainActivity),
                if (res.isSuccess) "" else PulsePrefs.getLastError(this@MainActivity)
            )
        }
    }

    private fun renderSnapshot(snap: TelemetrySnapshot?, error: String) {
        if (snap == null) {
            tvDot.setTextColor(Color.parseColor("#EF4444"))
            tvTitle.text = "FlipPulse"
            tvRam.text = "RAM -- / -- GB"
            tvPressure.text = "OFFLINE"
            pbRam.progress = 0
            tvCpu.text = if (error.isNotBlank()) "错误：$error" else "请填入 Mac 的 Tailscale 地址（如 http://100.x.x.x:9847）"
            tvAgents.text = "未连接"
            tvTasks.text = "暂无任务"
            return
        }

        val online = error.isBlank()
        tvDot.setTextColor(Color.parseColor(if (online) "#22C55E" else "#EF4444"))
        tvTitle.text = if (online) snap.hostName else "${snap.hostName} (离线)"

        val ramPct = snap.memUsedPercent.toInt().coerceIn(0, 100)
        tvRam.text = String.format(Locale.US, "RAM %.1f / %.0f GB", snap.memUsedGb, snap.memTotalGb)
        tvPressure.text = String.format(Locale.US, "%d%% · %s", ramPct, snap.memPressure.uppercase(Locale.ROOT))
        val pressureColor = when (snap.memPressure.lowercase(Locale.ROOT)) {
            "critical" -> "#EF4444"
            "warn" -> "#F59E0B"
            else -> if (ramPct >= 85) "#F59E0B" else "#38BDF8"
        }
        tvPressure.setTextColor(Color.parseColor(pressureColor))
        pbRam.progress = ramPct
        tvCpu.text = String.format(
            Locale.US,
            "CPU %.1f%% (%d cores) · Load %.2f · Wired %.1fG · Comp %.1fG · Swap %dM",
            snap.cpuUsagePercent,
            snap.cpuCores,
            snap.load1m,
            snap.memWiredGb,
            snap.memCompressedGb,
            snap.swapUsedMb
        )

        tvAgentsHeader.text = "AI AGENTS (${snap.agentsActive} ACTIVE / ${snap.agents.size} TOTAL)"
        tvAgents.text = if (snap.agents.isEmpty()) {
            "当前未检测到运行中的 AI Agent"
        } else {
            snap.agents.joinToString("\n") { a ->
                val icon = if (a.status == "active") "●" else "○"
                val detail = if (a.detail.isNotBlank()) " · ${a.detail}" else ""
                String.format(Locale.US, "%s %s  |  CPU %.1f%% · %d MB%s", icon, a.name, a.cpuPct, a.memMb, detail)
            }
        }

        tvTasksHeader.text = "LIVE TASKS (RUN ${snap.tasksRunning} · WAIT ${snap.tasksWaiting} · ERR ${snap.tasksError})"
        tvTasks.text = if (snap.tasks.isEmpty()) {
            "暂无运行中任务（可通过 POST /api/tasks 推送自定义 AI 任务）"
        } else {
            snap.tasks.joinToString("\n") { t ->
                val icon = when (t.status) {
                    "waiting" -> "▲ WAIT"
                    "error" -> "✕ ERR"
                    "done" -> "✓ DONE"
                    else -> "▶ RUN"
                }
                val pct = t.progress?.let { " $it%" }.orEmpty()
                val detail = if (t.detail.isNotBlank()) " — ${t.detail}" else ""
                "$icon [${t.agent}] ${t.title}$pct$detail"
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
