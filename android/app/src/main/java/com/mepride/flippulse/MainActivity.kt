package com.mepride.flippulse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
    private lateinit var llHostsList: LinearLayout
    private lateinit var etHostName: EditText
    private lateinit var etServerUrl: EditText
    private lateinit var etToken: EditText
    private lateinit var btnAddHost: Button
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
        llHostsList = findViewById(R.id.ll_hosts_list)
        etHostName = findViewById(R.id.et_host_name)
        etServerUrl = findViewById(R.id.et_server_url)
        etToken = findViewById(R.id.et_token)
        btnAddHost = findViewById(R.id.btn_add_host)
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
            face.onHostSelected = { hostId ->
                PulsePrefs.setActiveHostId(this, hostId)
                pushFleetData(PulsePrefs.getHostStates(this))
                CoverPulseWidgetProvider.renderAll(this)
            }
            face.onHostSwiped = { delta ->
                PulsePrefs.stepActiveHost(this, delta)
                pushFleetData(PulsePrefs.getHostStates(this))
                CoverPulseWidgetProvider.renderAll(this)
            }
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

        btnAddHost.setOnClickListener {
            val url = etServerUrl.text.toString().trim()
            if (url.isBlank()) {
                Toast.makeText(this, "请输入电脑的 Tailscale 地址", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val added = PulsePrefs.addHost(
                this,
                name = etHostName.text.toString(),
                url = url,
                token = etToken.text.toString(),
            )
            PulsePrefs.setActiveHostId(this, added.id)
            etHostName.setText("")
            etServerUrl.setText("")
            etToken.setText("")
            pushFleetData(PulsePrefs.getHostStates(this))
            refreshNow()
            Toast.makeText(this, "已添加节点：${added.name}", Toast.LENGTH_SHORT).show()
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
            val pendingUrl = etServerUrl.text.toString().trim()
            if (pendingUrl.isNotBlank()) {
                val added = PulsePrefs.addHost(
                    this,
                    name = etHostName.text.toString(),
                    url = pendingUrl,
                    token = etToken.text.toString(),
                )
                PulsePrefs.setActiveHostId(this, added.id)
                etHostName.setText("")
                etServerUrl.setText("")
                etToken.setText("")
            }
            val live = swLiveMonitor.isChecked
            PulsePrefs.setLiveMonitorEnabled(this, live)
            PulsePrefs.setKeepAwakeEnabled(this, swKeepAwake.isChecked)
            applyKeepScreenOn()
            applyLiveMonitor(live)
            pushFleetData(PulsePrefs.getHostStates(this))
            refreshNow()
            Toast.makeText(this, "已保存并同步所有电脑", Toast.LENGTH_SHORT).show()
        }

        applyDisplayLayout(resources.configuration)
        pushFleetData(PulsePrefs.getHostStates(this))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val curTheme = PulsePrefs.getTheme(this)
        deskFaceView.setTheme(curTheme, animate = false)
        liveFaceView.setTheme(curTheme, animate = false)
        updateThemeButtons(curTheme)
        pushFleetData(PulsePrefs.getHostStates(this))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyDisplayLayout(newConfig)
        pushFleetData(PulsePrefs.getHostStates(this))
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
        pushFleetData(PulsePrefs.getHostStates(this))
        startForegroundAutoRefresh()
    }

    override fun onPause() {
        autoRefreshJob?.cancel()
        autoRefreshJob = null
        super.onPause()
    }

    private fun renderHostListUi(states: List<HostState>, activeId: String) {
        llHostsList.removeAllViews()
        if (states.isEmpty()) {
            val empty = TextView(this).apply {
                text = "尚未添加电脑节点，请在下方输入 Tailscale IP 添加"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            llHostsList.addView(empty)
            return
        }

        for (st in states) {
            val isSelected = st.config.id == activeId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(8), dp(8))
                setBackgroundColor(if (isSelected) Color.parseColor("#1D2533") else Color.parseColor("#131720"))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.bottomMargin = dp(6)
                layoutParams = lp
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val dotPrefix = if (st.isOnline) "● " else "○ "
            val statusSummary = if (st.isOnline) {
                "R${st.ramPct}% C${st.cpuPct}% · ${st.activeAiCount} AI"
            } else {
                st.error.ifBlank { "离线" }
            }
            val titleTv = TextView(this).apply {
                text = "$dotPrefix${st.shortName}" + (if (isSelected) "  [当前]" else "")
                setTextColor(if (st.isOnline) Color.parseColor("#F4F4F5") else Color.parseColor("#94A3B8"))
                textSize = 13.5f
                paint.isFakeBoldText = true
            }
            val subTv = TextView(this).apply {
                text = "${st.config.url} · $statusSummary"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11.5f
            }
            infoCol.addView(titleTv)
            infoCol.addView(subTv)
            infoCol.setOnClickListener {
                PulsePrefs.setActiveHostId(this, st.config.id)
                pushFleetData(PulsePrefs.getHostStates(this))
                CoverPulseWidgetProvider.renderAll(this)
            }
            row.addView(infoCol)

            if (!isSelected) {
                val btnUse = Button(this).apply {
                    text = "主控"
                    textSize = 11f
                    minWidth = 0
                    minimumWidth = 0
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    setOnClickListener {
                        PulsePrefs.setActiveHostId(this@MainActivity, st.config.id)
                        pushFleetData(PulsePrefs.getHostStates(this@MainActivity))
                        CoverPulseWidgetProvider.renderAll(this@MainActivity)
                    }
                }
                row.addView(btnUse)
            }

            val btnDel = Button(this).apply {
                text = "删"
                textSize = 11f
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(10), dp(4), dp(10), dp(4))
                setOnClickListener {
                    PulsePrefs.removeHost(this@MainActivity, st.config.id)
                    pushFleetData(PulsePrefs.getHostStates(this@MainActivity))
                    CoverPulseWidgetProvider.renderAll(this@MainActivity)
                }
            }
            row.addView(btnDel)
            llHostsList.addView(row)
        }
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
                if (PulsePrefs.getHosts(this@MainActivity).isNotEmpty()) {
                    val states = TelemetryClient.fetchAllAndCache(this@MainActivity)
                    CoverPulseWidgetProvider.renderAll(this@MainActivity)
                    pushFleetData(states)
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
            val states = TelemetryClient.fetchAllAndCache(this@MainActivity)
            CoverPulseWidgetProvider.renderAll(this@MainActivity)
            pushFleetData(states)
        }
    }

    private fun pushFleetData(states: List<HostState>) {
        val activeId = PulsePrefs.getActiveHostId(this)
        deskFaceView.setFleetData(states, activeId)
        liveFaceView.setFleetData(states, activeId)
        renderHostListUi(states, activeId)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
