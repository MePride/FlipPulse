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
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var deskFaceView: CoverFaceView
    private lateinit var mainScroll: ScrollView
    private lateinit var liveFaceView: CoverFaceView
    private lateinit var etServerUrl: EditText
    private lateinit var etToken: EditText
    private lateinit var swKeepAwake: MaterialSwitch
    private lateinit var swBurnInGuard: MaterialSwitch
    private lateinit var swCoverAutoShow: MaterialSwitch
    private lateinit var swLiveMonitor: MaterialSwitch
    private lateinit var btnRotate: Button
    private lateinit var btnThemeNothing: Button
    private lateinit var btnThemeCrt: Button
    private lateinit var btnThemeEink: Button
    private lateinit var btnThemeGlass: Button

    private var autoRefreshJob: Job? = null
    private var isCoverDeskMode: Boolean = false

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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        setContentView(R.layout.activity_main)

        deskFaceView = findViewById(R.id.desk_face_view)
        mainScroll = findViewById(R.id.main_scroll)
        liveFaceView = findViewById(R.id.live_face_view)
        etServerUrl = findViewById(R.id.et_server_url)
        etToken = findViewById(R.id.et_token)
        swKeepAwake = findViewById(R.id.sw_keep_awake)
        swBurnInGuard = findViewById(R.id.sw_burn_in_guard)
        swCoverAutoShow = findViewById(R.id.sw_cover_auto_show)
        swLiveMonitor = findViewById(R.id.sw_live_monitor)
        btnRotate = findViewById(R.id.btn_rotate)
        btnThemeNothing = findViewById(R.id.btn_theme_nothing)
        btnThemeCrt = findViewById(R.id.btn_theme_crt)
        btnThemeEink = findViewById(R.id.btn_theme_eink)
        btnThemeGlass = findViewById(R.id.btn_theme_glass)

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
        swBurnInGuard.isChecked = PulsePrefs.isBurnInGuardEnabled(this)
        swCoverAutoShow.isChecked = PulsePrefs.isCoverAutoShowEnabled(this)
        swLiveMonitor.isChecked = PulsePrefs.isLiveMonitorEnabled(this)
        updateRotateButtonLabel()

        val initialTheme = PulsePrefs.getTheme(this)
        deskFaceView.setTheme(initialTheme, animate = false)
        liveFaceView.setTheme(initialTheme, animate = false)
        updateThemeButtons(initialTheme)

        val bindFaceCallbacks: (CoverFaceView) -> Unit = { face ->
            face.onRefreshRequested = { refreshNow() }
            face.onThemeToggled = {
                val next = PulsePrefs.toggleTheme(this)
                applyTheme(next, animate = true)
            }
            face.onRotateRequested = { cycleRotation(animate = true) }
        }
        bindFaceCallbacks(deskFaceView)
        bindFaceCallbacks(liveFaceView)

        btnThemeNothing.setOnClickListener {
            PulsePrefs.setTheme(this, CoverTheme.NOTHING_DOT)
            applyTheme(CoverTheme.NOTHING_DOT, animate = true)
        }
        btnThemeCrt.setOnClickListener {
            PulsePrefs.setTheme(this, CoverTheme.CRT_TERMINAL)
            applyTheme(CoverTheme.CRT_TERMINAL, animate = true)
        }
        btnThemeEink.setOnClickListener {
            PulsePrefs.setTheme(this, CoverTheme.E_INK_PIXEL)
            applyTheme(CoverTheme.E_INK_PIXEL, animate = true)
        }
        btnThemeGlass.setOnClickListener {
            PulsePrefs.setTheme(this, CoverTheme.APPLE_GLASS)
            applyTheme(CoverTheme.APPLE_GLASS, animate = true)
        }

        btnRotate.setOnClickListener { cycleRotation(animate = true) }

        swKeepAwake.setOnCheckedChangeListener { _, checked ->
            PulsePrefs.setKeepAwakeEnabled(this, checked)
            applyKeepScreenOn()
        }

        swBurnInGuard.setOnCheckedChangeListener { _, checked ->
            PulsePrefs.setBurnInGuardEnabled(this, checked)
            deskFaceView.setBurnInGuardEnabled(checked)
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
        pushFaceData(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val curTheme = PulsePrefs.getTheme(this)
        deskFaceView.setTheme(curTheme, animate = false)
        liveFaceView.setTheme(curTheme, animate = false)
        updateThemeButtons(curTheme)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyDisplayLayout(newConfig)
        pushFaceData(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
    }

    override fun onResume() {
        super.onResume()
        val curTheme = PulsePrefs.getTheme(this)
        deskFaceView.setTheme(curTheme, animate = false)
        liveFaceView.setTheme(curTheme, animate = false)
        updateThemeButtons(curTheme)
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

    private fun applyTheme(theme: CoverTheme, animate: Boolean) {
        deskFaceView.setTheme(theme, animate = animate)
        liveFaceView.setTheme(theme, animate = animate)
        updateThemeButtons(theme)
        CoverPulseWidgetProvider.renderAll(this)
    }

    private fun updateThemeButtons(active: CoverTheme) {
        btnThemeNothing.alpha = if (active == CoverTheme.NOTHING_DOT) 1.0f else 0.50f
        btnThemeCrt.alpha = if (active == CoverTheme.CRT_TERMINAL) 1.0f else 0.50f
        btnThemeEink.alpha = if (active == CoverTheme.E_INK_PIXEL) 1.0f else 0.50f
        btnThemeGlass.alpha = if (active == CoverTheme.APPLE_GLASS) 1.0f else 0.50f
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
            deskFaceView.visibility = View.VISIBLE
            mainScroll.visibility = View.GONE
            deskFaceView.setBurnInGuardEnabled(PulsePrefs.isBurnInGuardEnabled(this))
            deskFaceView.markUserInteraction()
            deskFaceView.setRotationDegrees(PulsePrefs.getRotationDegrees(this), animate = false)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            deskFaceView.visibility = View.GONE
            mainScroll.visibility = View.VISIBLE
            liveFaceView.setBurnInGuardEnabled(false)
            liveFaceView.setRotationDegrees(0, animate = false)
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
                    pushFaceData(
                        res.getOrNull() ?: PulsePrefs.getCachedSnapshot(this@MainActivity),
                        if (res.isSuccess) "" else PulsePrefs.getLastError(this@MainActivity)
                    )
                }
                delay(15_000L)
            }
        }
    }

    private fun cycleRotation(animate: Boolean = true) {
        val cur = PulsePrefs.getRotationDegrees(this)
        val next = when (cur) {
            0 -> 90
            90 -> 180
            180 -> 270
            else -> 0
        }
        PulsePrefs.setRotationDegrees(this, next)
        updateRotateButtonLabel()
        if (isCoverDeskMode) {
            deskFaceView.setRotationDegrees(next, animate = animate)
        } else {
            Toast.makeText(this, "外屏方向已切换为 ${next}°", Toast.LENGTH_SHORT).show()
        }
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
            pushFaceData(
                res.getOrNull() ?: PulsePrefs.getCachedSnapshot(this@MainActivity),
                if (res.isSuccess) "" else PulsePrefs.getLastError(this@MainActivity)
            )
        }
    }

    private fun pushFaceData(snap: TelemetrySnapshot?, error: String) {
        val syncMs = PulsePrefs.getLastSyncMs(this)
        deskFaceView.setData(snap, error, syncMs)
        liveFaceView.setData(snap, error, syncMs)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
