package com.mepride.flippulse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private lateinit var ivDeskFace: ImageView
    private lateinit var mainScroll: ScrollView
    private lateinit var ivLiveFace: ImageView
    private lateinit var etServerUrl: EditText
    private lateinit var etToken: EditText
    private lateinit var swKeepAwake: MaterialSwitch
    private lateinit var swCoverAutoShow: MaterialSwitch
    private lateinit var swLiveMonitor: MaterialSwitch
    private lateinit var btnRotate: Button

    private var autoRefreshJob: Job? = null
    private var isCoverDeskMode: Boolean = false
    private var burnInTick: Int = 0

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && PulsePrefs.isLiveMonitorEnabled(this)) {
            PulseMonitorService.start(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContentView(R.layout.activity_main)

        ivDeskFace = findViewById(R.id.iv_desk_face)
        mainScroll = findViewById(R.id.main_scroll)
        ivLiveFace = findViewById(R.id.iv_live_face)
        etServerUrl = findViewById(R.id.et_server_url)
        etToken = findViewById(R.id.et_token)
        swKeepAwake = findViewById(R.id.sw_keep_awake)
        swCoverAutoShow = findViewById(R.id.sw_cover_auto_show)
        swLiveMonitor = findViewById(R.id.sw_live_monitor)
        btnRotate = findViewById(R.id.btn_rotate)

        val container = findViewById<View>(R.id.main_container)
        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(
                bars.left + dp(8),
                bars.top + dp(8),
                bars.right + dp(8),
                bars.bottom + dp(16)
            )
            insets
        }

        etServerUrl.setText(PulsePrefs.getServerUrl(this))
        etToken.setText(PulsePrefs.getToken(this))
        swKeepAwake.isChecked = PulsePrefs.isKeepAwakeEnabled(this)
        swCoverAutoShow.isChecked = PulsePrefs.isCoverAutoShowEnabled(this)
        swLiveMonitor.isChecked = PulsePrefs.isLiveMonitorEnabled(this)
        updateRotateButtonLabel()

        ivLiveFace.setOnClickListener { refreshNow() }
        ivDeskFace.setOnClickListener { refreshNow() }
        ivDeskFace.setOnLongClickListener {
            cycleRotation()
            true
        }

        btnRotate.setOnClickListener { cycleRotation() }

        swKeepAwake.setOnCheckedChangeListener { _, checked ->
            PulsePrefs.setKeepAwakeEnabled(this, checked)
            applyKeepScreenOn()
        }

        swCoverAutoShow.setOnCheckedChangeListener { _, checked ->
            PulsePrefs.setCoverAutoShowEnabled(this, checked)
            if (checked) {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "请授予“出现在其他应用顶部”权限以支持亮屏自动回表盘", Toast.LENGTH_LONG).show()
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
                if (!PulsePrefs.isLiveMonitorEnabled(this)) {
                    PulsePrefs.setLiveMonitorEnabled(this, true)
                    swLiveMonitor.isChecked = true
                    applyLiveMonitor(true)
                }
            }
        }

        swLiveMonitor.setOnCheckedChangeListener { _, checked ->
            PulsePrefs.setLiveMonitorEnabled(this, checked)
            applyLiveMonitor(checked)
        }

        findViewById<Button>(R.id.btn_save).setOnClickListener {
            PulsePrefs.setServerUrl(this, etServerUrl.text.toString())
            PulsePrefs.setToken(this, etToken.text.toString())
            val live = swLiveMonitor.isChecked
            PulsePrefs.setLiveMonitorEnabled(this, live)
            PulsePrefs.setKeepAwakeEnabled(this, swKeepAwake.isChecked)
            applyKeepScreenOn()
            applyLiveMonitor(live)
            refreshNow()
            Toast.makeText(this, "已保存并同步", Toast.LENGTH_SHORT).show()
        }

        applyDisplayLayout(resources.configuration)
        renderFace(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyDisplayLayout(newConfig)
        renderFace(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
    }

    override fun onResume() {
        super.onResume()
        applyDisplayLayout(resources.configuration)
        applyKeepScreenOn()
        if (PulsePrefs.isCoverAutoShowEnabled(this) || PulsePrefs.isLiveMonitorEnabled(this)) {
            applyLiveMonitor(true)
        }
        startForegroundAutoRefresh()
    }

    override fun onPause() {
        autoRefreshJob?.cancel()
        autoRefreshJob = null
        super.onPause()
    }

    private fun isFlexWindow(config: Configuration): Boolean {
        val w = config.screenWidthDp
        val h = config.screenHeightDp
        if (w <= 0 || h <= 0) return false
        val maxDim = max(w, h)
        val minDim = min(w, h)
        return h <= 460 || (maxDim <= 520 && (minDim.toFloat() / maxDim.toFloat()) >= 0.72f)
    }

    private fun applyDisplayLayout(config: Configuration) {
        isCoverDeskMode = isFlexWindow(config)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (isCoverDeskMode) {
            ivDeskFace.visibility = View.VISIBLE
            mainScroll.visibility = View.GONE
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            ivDeskFace.visibility = View.GONE
            mainScroll.visibility = View.VISIBLE
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
        applyKeepScreenOn()
    }

    private fun applyKeepScreenOn() {
        val keep = PulsePrefs.isKeepAwakeEnabled(this)
        if (keep) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun startForegroundAutoRefresh() {
        autoRefreshJob?.cancel()
        autoRefreshJob = lifecycleScope.launch {
            while (isActive) {
                if (PulsePrefs.getServerUrl(this@MainActivity).isNotBlank()) {
                    val res = TelemetryClient.fetchAndCache(this@MainActivity)
                    CoverPulseWidgetProvider.renderAll(this@MainActivity)
                    renderFace(
                        res.getOrNull() ?: PulsePrefs.getCachedSnapshot(this@MainActivity),
                        if (res.isSuccess) "" else PulsePrefs.getLastError(this@MainActivity)
                    )
                }
                delay(15_000L)
                burnInTick++
            }
        }
    }

    private fun cycleRotation() {
        val cur = PulsePrefs.getRotationDegrees(this)
        val next = when (cur) {
            0 -> 90
            90 -> 180
            else -> 0
        }
        PulsePrefs.setRotationDegrees(this, next)
        updateRotateButtonLabel()
        renderFace(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
        Toast.makeText(this, "方向已切换为 ${next}°", Toast.LENGTH_SHORT).show()
    }

    private fun updateRotateButtonLabel() {
        btnRotate.text = "旋转: ${PulsePrefs.getRotationDegrees(this)}°"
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
            renderFace(
                res.getOrNull() ?: PulsePrefs.getCachedSnapshot(this@MainActivity),
                if (res.isSuccess) "" else PulsePrefs.getLastError(this@MainActivity)
            )
        }
    }

    private fun renderFace(snap: TelemetrySnapshot?, error: String) {
        val rot = if (isCoverDeskMode) PulsePrefs.getRotationDegrees(this) else 0
        // Gentle ±3 px burn-in orbit every ~60s when running continuously on the AMOLED cover screen
        val phase = (burnInTick / 4) * (Math.PI / 4.0)
        val dx = if (isCoverDeskMode) (cos(phase) * 3.0).toFloat() else 0f
        val dy = if (isCoverDeskMode) (sin(phase) * 3.0).toFloat() else 0f

        val bmp = CoverCanvasRenderer.renderSnapshot(
            snapshot = snap,
            error = error,
            lastSyncMs = PulsePrefs.getLastSyncMs(this),
            rotationDegrees = rot,
            shiftX = dx,
            shiftY = dy,
        )
        if (isCoverDeskMode) {
            ivDeskFace.setImageBitmap(bmp)
        } else {
            ivLiveFace.setImageBitmap(bmp)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
