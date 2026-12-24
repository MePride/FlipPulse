package com.mepride.flippulse

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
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
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.lifecycleScope
import androidx.transition.AutoTransition
import androidx.transition.TransitionManager
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var liquidBackdrop: LiquidBackdropView
    private lateinit var deskFaceView: CoverFaceView
    private lateinit var mainScroll: ScrollView
    private lateinit var mainContainer: LinearLayout
    private lateinit var liveFaceView: CoverFaceView
    private lateinit var tvSyncPill: TextView

    // Embedded Tailscale Hero Card
    private lateinit var cardTsHero: LiquidGlassCardView
    private lateinit var tvTsOrb: TextView
    private lateinit var tvTsTitle: TextView
    private lateinit var tvTsSubtitle: TextView
    private lateinit var swEmbeddedTs: MaterialSwitch
    private lateinit var llTsActions: LinearLayout
    private lateinit var btnTsOauth: TextView
    private lateinit var tvTsIpChip: TextView
    private lateinit var btnTsToggleAuthkey: TextView
    private lateinit var btnTsLogout: TextView
    private lateinit var llTsAuthkeyBox: LinearLayout
    private lateinit var etTsAuthkey: EditText
    private lateinit var btnTsConnectKey: TextView

    // Network Sniffer Card
    private lateinit var cardSniffer: LiquidGlassCardView
    private lateinit var radarScanView: RadarScanView
    private lateinit var tvScanStatus: TextView
    private lateinit var btnScanNetwork: TextView
    private lateinit var llDiscoveredList: LinearLayout

    // My Computers Card
    private lateinit var cardHosts: LiquidGlassCardView
    private lateinit var tvFleetSubtitle: TextView
    private lateinit var btnToggleManual: TextView
    private lateinit var llHostsList: LinearLayout
    private lateinit var llManualAddBox: LinearLayout
    private lateinit var etHostName: EditText
    private lateinit var etServerUrl: EditText
    private lateinit var etToken: EditText
    private lateinit var btnAddHost: TextView

    // Theme & Rotation Card
    private lateinit var cardTheme: LiquidGlassCardView
    private lateinit var tileThemeNothing: LinearLayout
    private lateinit var tileThemeCrt: LinearLayout
    private lateinit var tileThemeEink: LinearLayout
    private lateinit var tileThemeGlass: LinearLayout
    private lateinit var btnRot0: TextView
    private lateinit var btnRot90: TextView
    private lateinit var btnRot180: TextView
    private lateinit var btnRot270: TextView

    // Preferences Card
    private lateinit var cardPreferences: LiquidGlassCardView
    private lateinit var swKeepAwake: MaterialSwitch
    private lateinit var swBurnInGuard: MaterialSwitch
    private lateinit var swCoverAutoShow: MaterialSwitch
    private lateinit var swLiveMonitor: MaterialSwitch

    private var autoRefreshJob: Job? = null
    private var tsStatusPollJob: Job? = null
    private var scanJob: Job? = null
    private var isCoverDeskMode: Boolean = false
    private var lastTsStatus: EmbeddedTsStatus? = null
    private var lastDiscoveredNodes: List<DiscoveredNode> = emptyList()
    private var hasPlayedEntrance = false
    private var suppressTsSwitchCallback = false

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

        bindViews()
        setupRoundedPreviewClip()
        setupInsets()
        setupControls()
        applyDisplayLayout(resources.configuration)
        pushFleetData(PulsePrefs.getHostStates(this))

        if (PulsePrefs.isEmbeddedTsEnabled(this)) {
            startEmbeddedTailscale(authKey = "")
        } else {
            refreshEmbeddedTsUi(animate = false)
        }
    }

    private fun bindViews() {
        liquidBackdrop = findViewById(R.id.liquid_backdrop)
        deskFaceView = findViewById(R.id.desk_face_view)
        mainScroll = findViewById(R.id.main_scroll)
        mainContainer = findViewById(R.id.main_container)
        liveFaceView = findViewById(R.id.live_face_view)
        tvSyncPill = findViewById(R.id.tv_sync_pill)

        cardTsHero = findViewById(R.id.card_ts_hero)
        tvTsOrb = findViewById(R.id.tv_ts_orb)
        tvTsTitle = findViewById(R.id.tv_ts_title)
        tvTsSubtitle = findViewById(R.id.tv_ts_subtitle)
        swEmbeddedTs = findViewById(R.id.sw_embedded_ts)
        llTsActions = findViewById(R.id.ll_ts_actions)
        btnTsOauth = findViewById(R.id.btn_ts_oauth)
        tvTsIpChip = findViewById(R.id.tv_ts_ip_chip)
        btnTsToggleAuthkey = findViewById(R.id.btn_ts_toggle_authkey)
        btnTsLogout = findViewById(R.id.btn_ts_logout)
        llTsAuthkeyBox = findViewById(R.id.ll_ts_authkey_box)
        etTsAuthkey = findViewById(R.id.et_ts_authkey)
        btnTsConnectKey = findViewById(R.id.btn_ts_connect_key)

        cardSniffer = findViewById(R.id.card_sniffer)
        radarScanView = findViewById(R.id.radar_scan_view)
        tvScanStatus = findViewById(R.id.tv_scan_status)
        btnScanNetwork = findViewById(R.id.btn_scan_network)
        llDiscoveredList = findViewById(R.id.ll_discovered_list)

        cardHosts = findViewById(R.id.card_hosts)
        tvFleetSubtitle = findViewById(R.id.tv_fleet_subtitle)
        btnToggleManual = findViewById(R.id.btn_toggle_manual)
        llHostsList = findViewById(R.id.ll_hosts_list)
        llManualAddBox = findViewById(R.id.ll_manual_add_box)
        etHostName = findViewById(R.id.et_host_name)
        etServerUrl = findViewById(R.id.et_server_url)
        etToken = findViewById(R.id.et_token)
        btnAddHost = findViewById(R.id.btn_add_host)

        cardTheme = findViewById(R.id.card_theme)
        tileThemeNothing = findViewById(R.id.tile_theme_nothing)
        tileThemeCrt = findViewById(R.id.tile_theme_crt)
        tileThemeEink = findViewById(R.id.tile_theme_eink)
        tileThemeGlass = findViewById(R.id.tile_theme_glass)
        btnRot0 = findViewById(R.id.btn_rot_0)
        btnRot90 = findViewById(R.id.btn_rot_90)
        btnRot180 = findViewById(R.id.btn_rot_180)
        btnRot270 = findViewById(R.id.btn_rot_270)

        cardPreferences = findViewById(R.id.card_preferences)
        swKeepAwake = findViewById(R.id.sw_keep_awake)
        swBurnInGuard = findViewById(R.id.sw_burn_in_guard)
        swCoverAutoShow = findViewById(R.id.sw_cover_auto_show)
        swLiveMonitor = findViewById(R.id.sw_live_monitor)
    }

    private fun setupRoundedPreviewClip() {
        liveFaceView.clipToOutline = true
        liveFaceView.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(20).toFloat())
            }
        }
    }

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(mainContainer) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(
                bars.left + dp(16),
                bars.top + dp(8),
                bars.right + dp(16),
                bars.bottom + dp(28),
            )
            insets
        }
    }

    private fun setupControls() {
        suppressTsSwitchCallback = true
        swEmbeddedTs.isChecked = PulsePrefs.isEmbeddedTsEnabled(this)
        suppressTsSwitchCallback = false

        swKeepAwake.isChecked = PulsePrefs.isKeepAwakeEnabled(this)
        swBurnInGuard.isChecked = PulsePrefs.isBurnInGuardEnabled(this)
        swCoverAutoShow.isChecked = PulsePrefs.isCoverAutoShowEnabled(this)
        swLiveMonitor.isChecked = PulsePrefs.isLiveMonitorEnabled(this)

        val initialTheme = PulsePrefs.getTheme(this)
        deskFaceView.setTheme(initialTheme, animate = false)
        liveFaceView.setTheme(initialTheme, animate = false)
        updateThemeTiles(initialTheme)
        updateRotationPills(PulsePrefs.getRotationDegrees(this))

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

        // Sync Pill
        tvSyncPill.setOnClickListener {
            springPop(it)
            refreshNow(showFeedback = true)
        }

        // Embedded Tailscale Controls
        swEmbeddedTs.setOnCheckedChangeListener { _, checked ->
            if (suppressTsSwitchCallback) return@setOnCheckedChangeListener
            PulsePrefs.setEmbeddedTsEnabled(this, checked)
            if (checked) {
                startEmbeddedTailscale(authKey = "")
            } else {
                tsStatusPollJob?.cancel()
                lifecycleScope.launch(Dispatchers.IO) { EmbeddedTailscale.stop() }
                lastTsStatus = null
                refreshEmbeddedTsUi(animate = true)
            }
        }

        btnTsOauth.setOnClickListener {
            springPop(it)
            val url = lastTsStatus?.loginUrl.orEmpty()
            if (url.isNotBlank()) {
                openBrowserUrl(url)
            } else {
                lifecycleScope.launch {
                    tvTsSubtitle.text = "正在向 Tailscale 申请授权链接..."
                    EmbeddedTailscale.requestInteractiveLogin()
                    delay(700L)
                    val st = EmbeddedTailscale.getStatus()
                    lastTsStatus = st
                    applyTsStatusToUi(st, animate = true)
                    if (st.loginUrl.isNotBlank()) {
                        openBrowserUrl(st.loginUrl)
                    } else {
                        Toast.makeText(this@MainActivity, "请稍等 1 秒后重试授权链接", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        btnTsToggleAuthkey.setOnClickListener {
            springPop(it)
            animateGlassLayoutChange()
            llTsAuthkeyBox.visibility = if (llTsAuthkeyBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }

        btnTsConnectKey.setOnClickListener {
            springPop(it)
            val key = etTsAuthkey.text.toString().trim()
            if (key.isBlank()) {
                Toast.makeText(this, "请粘贴 tskey-auth-... 密钥", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            PulsePrefs.setEmbeddedTsEnabled(this, true)
            suppressTsSwitchCallback = true
            swEmbeddedTs.isChecked = true
            suppressTsSwitchCallback = false
            etTsAuthkey.setText("")
            animateGlassLayoutChange()
            llTsAuthkeyBox.visibility = View.GONE
            startEmbeddedTailscale(authKey = key)
            Toast.makeText(this, "正在使用 Auth Key 加入 Tailnet...", Toast.LENGTH_SHORT).show()
        }

        btnTsLogout.setOnClickListener {
            springPop(it)
            lifecycleScope.launch {
                tvTsSubtitle.text = "正在退出当前 Tailnet 账号..."
                EmbeddedTailscale.logout()
                delay(500L)
                val st = EmbeddedTailscale.getStatus()
                lastTsStatus = st
                applyTsStatusToUi(st, animate = true)
                Toast.makeText(this@MainActivity, "已退出内置 Tailscale 账号", Toast.LENGTH_SHORT).show()
            }
        }

        // Network Sniffer Button
        btnScanNetwork.setOnClickListener {
            springPop(it)
            startNetworkScan()
        }

        // Manual Add Host Drawer Toggle
        btnToggleManual.setOnClickListener {
            springPop(it)
            animateGlassLayoutChange()
            val show = llManualAddBox.visibility != View.VISIBLE
            llManualAddBox.visibility = if (show) View.VISIBLE else View.GONE
            btnToggleManual.text = if (show) "收起" else "+ 手动添加"
        }

        btnAddHost.setOnClickListener {
            springPop(it)
            val url = etServerUrl.text.toString().trim()
            if (url.isBlank()) {
                Toast.makeText(this, "请输入电脑的 Tailscale 或局域网地址", Toast.LENGTH_SHORT).show()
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
            animateGlassLayoutChange()
            llManualAddBox.visibility = View.GONE
            btnToggleManual.text = "+ 手动添加"
            pushFleetData(PulsePrefs.getHostStates(this))
            refreshNow()
            Toast.makeText(this, "已添加节点：${added.name}", Toast.LENGTH_SHORT).show()
        }

        // Theme Tiles
        tileThemeNothing.setOnClickListener {
            springPop(it)
            PulsePrefs.setTheme(this, CoverTheme.NOTHING_DOT)
            applyTheme(CoverTheme.NOTHING_DOT, animate = true)
        }
        tileThemeCrt.setOnClickListener {
            springPop(it)
            PulsePrefs.setTheme(this, CoverTheme.CRT_TERMINAL)
            applyTheme(CoverTheme.CRT_TERMINAL, animate = true)
        }
        tileThemeEink.setOnClickListener {
            springPop(it)
            PulsePrefs.setTheme(this, CoverTheme.E_INK_PIXEL)
            applyTheme(CoverTheme.E_INK_PIXEL, animate = true)
        }
        tileThemeGlass.setOnClickListener {
            springPop(it)
            PulsePrefs.setTheme(this, CoverTheme.APPLE_GLASS)
            applyTheme(CoverTheme.APPLE_GLASS, animate = true)
        }

        // 4-Way Rotation Pills
        val bindRot: (TextView, Int) -> Unit = { pill, deg ->
            pill.setOnClickListener {
                springPop(it)
                PulsePrefs.setRotationDegrees(this, deg)
                updateRotationPills(deg)
                if (isCoverDeskMode) {
                    deskFaceView.setRotationDegrees(deg, animate = true)
                } else {
                    Toast.makeText(this, "外屏方向已设为 ${deg}°", Toast.LENGTH_SHORT).show()
                }
            }
        }
        bindRot(btnRot0, 0)
        bindRot(btnRot90, 90)
        bindRot(btnRot180, 180)
        bindRot(btnRot270, 270)

        // Switches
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
    }

    private fun startEmbeddedTailscale(authKey: String) {
        if (!EmbeddedTailscale.isNativeAvailable) {
            Toast.makeText(this, "当前安装包未包含 libtsbridge.so", Toast.LENGTH_LONG).show()
            refreshEmbeddedTsUi(animate = true)
            return
        }
        cardTsHero.setTone(LiquidGlassCardView.Tone.CYAN, animate = true)
        tvTsTitle.text = "内置 Tailscale · 正在启动..."
        tvTsSubtitle.text = "正在初始化用户态 WireGuard 引擎（不占 VPN 槽位）"
        animateGlassLayoutChange()
        llTsActions.visibility = View.VISIBLE

        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                EmbeddedTailscale.ensureStarted(applicationContext, authKey)
            }
            if (!ok) {
                tvTsTitle.text = "内置 Tailscale · 启动失败"
                tvTsSubtitle.text = "请检查网络后重试开启"
                cardTsHero.setTone(LiquidGlassCardView.Tone.AMBER, animate = true)
                return@launch
            }
            startTsStatusPolling()
        }
    }

    private fun startTsStatusPolling() {
        tsStatusPollJob?.cancel()
        tsStatusPollJob = lifecycleScope.launch {
            var wasRunning = lastTsStatus?.isRunning == true
            while (isActive && PulsePrefs.isEmbeddedTsEnabled(this@MainActivity)) {
                val st = EmbeddedTailscale.getStatus()
                lastTsStatus = st
                applyTsStatusToUi(st, animate = true)
                if (st.isRunning && !wasRunning) {
                    wasRunning = true
                    refreshNow()
                }
                val interval = if (st.isRunning) 8_000L else 2_200L
                delay(interval)
            }
        }
    }

    private fun refreshEmbeddedTsUi(animate: Boolean) {
        val enabled = PulsePrefs.isEmbeddedTsEnabled(this)
        if (!enabled) {
            animateGlassLayoutChange(animate)
            cardTsHero.setTone(LiquidGlassCardView.Tone.NEUTRAL, animate = animate)
            tvTsOrb.setBackgroundResource(R.drawable.bg_icon_orb_cyan)
            tvTsOrb.setTextColor(Color.parseColor("#E0F2FE"))
            tvTsTitle.text = "内置 Tailscale · 未开启"
            tvTsSubtitle.text = "无需独立 App · 不占 VPN 槽位，与 FlClash 共存"
            llTsActions.visibility = View.GONE
            llTsAuthkeyBox.visibility = View.GONE
            return
        }
        val st = lastTsStatus
        if (st != null) {
            applyTsStatusToUi(st, animate = animate)
        } else {
            startTsStatusPolling()
        }
    }

    private fun applyTsStatusToUi(st: EmbeddedTsStatus, animate: Boolean) {
        animateGlassLayoutChange(animate)
        llTsActions.visibility = View.VISIBLE
        when {
            !st.available -> {
                cardTsHero.setTone(LiquidGlassCardView.Tone.AMBER, animate = animate)
                tvTsOrb.setBackgroundResource(R.drawable.bg_icon_orb_amber)
                tvTsOrb.setTextColor(Color.parseColor("#FEF3C7"))
                tvTsTitle.text = "内置 Tailscale · 引擎不可用"
                tvTsSubtitle.text = st.error.ifBlank { "未加载原生 tsnet 模块" }
                btnTsOauth.visibility = View.GONE
                btnTsLogout.visibility = View.GONE
                tvTsIpChip.text = ""
            }
            st.isRunning -> {
                cardTsHero.setTone(LiquidGlassCardView.Tone.EMERALD, animate = animate)
                tvTsOrb.setBackgroundResource(R.drawable.bg_icon_orb_emerald)
                tvTsOrb.setTextColor(Color.parseColor("#D1FAE5"))
                tvTsTitle.text = "内置 Tailscale · 已组网"
                val netLabel = st.tailnet.ifBlank { st.hostname }
                tvTsSubtitle.text = "$netLabel · ${st.onlinePeers}/${st.peerCount} 台在线 · 与 FlClash 共存"
                btnTsOauth.visibility = View.GONE
                btnTsLogout.visibility = View.VISIBLE
                tvTsIpChip.text = if (st.selfIp.isNotBlank()) "本机 ${st.selfIp}" else "Tailnet 已就绪"
            }
            st.needsLogin -> {
                cardTsHero.setTone(LiquidGlassCardView.Tone.AMBER, animate = animate)
                tvTsOrb.setBackgroundResource(R.drawable.bg_icon_orb_amber)
                tvTsOrb.setTextColor(Color.parseColor("#FEF3C7"))
                tvTsTitle.text = "内置 Tailscale · 等待授权"
                tvTsSubtitle.text = "点下方按钮在浏览器完成 Tailscale 账号授权即可自动上线"
                btnTsOauth.visibility = View.VISIBLE
                btnTsOauth.text = if (st.loginUrl.isNotBlank()) "浏览器一键授权登录 Tailscale" else "获取浏览器授权链接"
                btnTsLogout.visibility = View.GONE
                tvTsIpChip.text = "节点名：${st.hostname}"
            }
            else -> {
                cardTsHero.setTone(LiquidGlassCardView.Tone.CYAN, animate = animate)
                tvTsOrb.setBackgroundResource(R.drawable.bg_icon_orb_cyan)
                tvTsOrb.setTextColor(Color.parseColor("#E0F2FE"))
                tvTsTitle.text = "内置 Tailscale · ${st.state}"
                tvTsSubtitle.text = st.error.ifBlank { "正在连接协调服务器，请稍候..." }
                btnTsOauth.visibility = View.GONE
                btnTsLogout.visibility = View.GONE
                tvTsIpChip.text = "节点名：${st.hostname}"
            }
        }
    }

    private fun startNetworkScan() {
        if (scanJob?.isActive == true) return
        radarScanView.isScanning = true
        cardSniffer.setTone(LiquidGlassCardView.Tone.CYAN, animate = true)
        btnScanNetwork.text = "正在嗅探局域网与 Tailnet..."
        btnScanNetwork.alpha = 0.85f
        tvScanStatus.text = "并发发送 UDP 9848 广播 · 扫描 /24 局域网段 · 探测 Tailnet"

        scanJob = lifecycleScope.launch {
            val found = NetworkDiscoveryEngine.discoverAll()
            lastDiscoveredNodes = found
            radarScanView.isScanning = false
            btnScanNetwork.text = "重新嗅探局域网 & Tailscale 电脑"
            btnScanNetwork.alpha = 1f
            cardSniffer.setTone(
                if (found.isNotEmpty()) LiquidGlassCardView.Tone.EMERALD else LiquidGlassCardView.Tone.NEUTRAL,
                animate = true,
            )
            tvScanStatus.text = if (found.isNotEmpty()) {
                val lanCount = found.count { it.foundOnLan }
                val tsCount = found.count { it.foundOnTailscale }
                "共发现 ${found.size} 台设备（局域网 $lanCount · Tailscale $tsCount）"
            } else {
                "暂未发现设备，请确认电脑已启动 FlipPulse Agent 或处于同一局域网 / Tailnet"
            }
            renderDiscoveredNodesUi(found)
        }
    }

    private fun renderDiscoveredNodesUi(nodes: List<DiscoveredNode>) {
        animateGlassLayoutChange()
        llDiscoveredList.removeAllViews()
        if (nodes.isEmpty()) {
            llDiscoveredList.visibility = View.GONE
            return
        }
        llDiscoveredList.visibility = View.VISIBLE
        val existingUrls = PulsePrefs.getHosts(this).map { it.url.lowercase() }.toSet()

        for (node in nodes) {
            val alreadyAdded = existingUrls.contains(node.primaryUrl.lowercase()) ||
                (node.lanUrl.isNotBlank() && existingUrls.contains(node.lanUrl.lowercase()))

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (node.hasFlipPulse) R.drawable.bg_glass_subcard_active else R.drawable.bg_glass_subcard)
                setPadding(dp(12), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) }
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val nameTv = TextView(this).apply {
                text = node.displayName
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 13.5f
                paint.isFakeBoldText = true
            }
            titleRow.addView(nameTv)

            val badgeColor = when {
                node.foundOnLan && node.foundOnTailscale -> Color.parseColor("#34D399")
                node.foundOnTailscale -> Color.parseColor("#38BDF8")
                else -> Color.parseColor("#A78BFA")
            }
            val badgeTv = makeTagPill(node.sourceBadge, badgeColor)
            titleRow.addView(badgeTv)
            infoCol.addView(titleRow)

            val ipSummary = buildString {
                if (node.tailscaleIp.isNotBlank()) append("TS ${node.tailscaleIp}")
                if (node.lanIp.isNotBlank()) {
                    if (isNotEmpty()) append(" · ")
                    append("LAN ${node.lanIp}")
                }
            }
            val metricSummary = if (node.hasFlipPulse) {
                "RAM ${node.ramPct}% · CPU ${node.cpuPct}% · ${node.activeAi} AI"
            } else {
                "Tailnet 在线（待部署 Agent :9847）"
            }
            val subTv = TextView(this).apply {
                text = "$metricSummary\n$ipSummary"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, dp(3), dp(6), 0)
            }
            infoCol.addView(subTv)
            row.addView(infoCol)

            val actionBtn = TextView(this).apply {
                text = if (alreadyAdded) "✓ 已添加" else "+ 添加"
                setTextColor(if (alreadyAdded) Color.parseColor("#A7F3D0") else Color.parseColor("#041726"))
                textSize = 12f
                paint.isFakeBoldText = true
                gravity = Gravity.CENTER
                setBackgroundResource(if (alreadyAdded) R.drawable.bg_glass_pill else R.drawable.bg_glass_btn_emerald)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    springPop(it)
                    val added = PulsePrefs.addOrUpdateDiscoveredNode(this@MainActivity, node)
                    PulsePrefs.setActiveHostId(this@MainActivity, added.id)
                    pushFleetData(PulsePrefs.getHostStates(this@MainActivity))
                    renderDiscoveredNodesUi(lastDiscoveredNodes)
                    refreshNow()
                    Toast.makeText(this@MainActivity, "已添加并同步：${added.name}", Toast.LENGTH_SHORT).show()
                }
            }
            row.addView(actionBtn)
            llDiscoveredList.addView(row)
        }
    }

    private fun renderHostListUi(states: List<HostState>, activeId: String) {
        llHostsList.removeAllViews()
        val onlineCount = states.count { it.isOnline }
        tvFleetSubtitle.text = if (states.isEmpty()) {
            "点击上方一键嗅探，或点右侧手动添加电脑"
        } else {
            "$onlineCount/${states.size} 台在线 · 点击任意节点设为主控"
        }

        if (states.isEmpty()) {
            val empty = TextView(this).apply {
                text = "暂无电脑节点，建议使用上方「一键嗅探」自动发现"
                setTextColor(Color.parseColor("#74839A"))
                textSize = 12f
                setPadding(dp(4), dp(8), dp(4), dp(4))
            }
            llHostsList.addView(empty)
            return
        }

        for (st in states) {
            val isSelected = st.config.id == activeId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(if (isSelected) R.drawable.bg_glass_subcard_active else R.drawable.bg_glass_subcard)
                setPadding(dp(12), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    springPop(it)
                    PulsePrefs.setActiveHostId(this@MainActivity, st.config.id)
                    pushFleetData(PulsePrefs.getHostStates(this@MainActivity))
                    CoverPulseWidgetProvider.renderAll(this@MainActivity)
                }
            }

            // Luminous status dot
            val statusDot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(10) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (st.isOnline) Color.parseColor("#34D399") else Color.parseColor("#64748B"))
                }
            }
            row.addView(statusDot)

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleTv = TextView(this).apply {
                text = st.shortName
                setTextColor(if (st.isOnline) Color.parseColor("#F8FAFC") else Color.parseColor("#94A3B8"))
                textSize = 14f
                paint.isFakeBoldText = true
            }
            topRow.addView(titleTv)

            if (isSelected) {
                topRow.addView(makeTagPill("主控", Color.parseColor("#38BDF8")))
            }
            val lanBackup = PulsePrefs.getHostLanUrl(this, st.config.id)
            if (lanBackup.isNotBlank() && lanBackup != st.config.url) {
                topRow.addView(makeTagPill("双链路", Color.parseColor("#34D399")))
            }
            infoCol.addView(topRow)

            val summary = if (st.isOnline) {
                "RAM ${st.ramPct}% · CPU ${st.cpuPct}% · ${st.activeAiCount} AI"
            } else {
                st.error.ifBlank { "等待连接..." }
            }
            val subTv = TextView(this).apply {
                text = "${st.config.url.removePrefix("http://")} · $summary"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, dp(3), dp(6), 0)
            }
            infoCol.addView(subTv)
            row.addView(infoCol)

            val delBtn = TextView(this).apply {
                text = "✕"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 13f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                setBackgroundResource(R.drawable.bg_glass_pill)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    springPop(it)
                    animateGlassLayoutChange()
                    PulsePrefs.removeHost(this@MainActivity, st.config.id)
                    pushFleetData(PulsePrefs.getHostStates(this@MainActivity))
                    if (lastDiscoveredNodes.isNotEmpty()) renderDiscoveredNodesUi(lastDiscoveredNodes)
                    CoverPulseWidgetProvider.renderAll(this@MainActivity)
                }
            }
            row.addView(delBtn)
            llHostsList.addView(row)
        }
    }

    private fun makeTagPill(label: String, color: Int): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(color)
            textSize = 9.5f
            paint.isFakeBoldText = true
            setPadding(dp(7), dp(2), dp(7), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(6) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(99).toFloat()
                setColor(Color.argb(42, Color.red(color), Color.green(color), Color.blue(color)))
                setStroke(dp(1), Color.argb(120, Color.red(color), Color.green(color), Color.blue(color)))
            }
        }
    }

    private fun playStaggeredEntranceIfNeeded() {
        if (hasPlayedEntrance || isCoverDeskMode) return
        hasPlayedEntrance = true
        val views = listOf(
            findViewById<View>(R.id.header_bar),
            findViewById<View>(R.id.preview_bezel),
            cardTsHero,
            cardSniffer,
            cardHosts,
            cardTheme,
            cardPreferences,
        )
        views.forEachIndexed { index, v ->
            v.alpha = 0f
            v.translationY = dp(22).toFloat()
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 45L)
                .setDuration(420L)
                .setInterpolator(FastOutSlowInInterpolator())
                .start()
        }
    }

    private fun springPop(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        view.scaleX = 0.94f
        view.scaleY = 0.94f
        SpringAnimation(view, DynamicAnimation.SCALE_X, 1f).apply {
            spring = SpringForce(1f).apply {
                dampingRatio = 0.48f
                stiffness = 460f
            }
            start()
        }
        SpringAnimation(view, DynamicAnimation.SCALE_Y, 1f).apply {
            spring = SpringForce(1f).apply {
                dampingRatio = 0.48f
                stiffness = 460f
            }
            start()
        }
    }

    private fun animateGlassLayoutChange(enabled: Boolean = true) {
        if (!enabled || isCoverDeskMode) return
        val transition = AutoTransition().apply {
            duration = 260L
            interpolator = FastOutSlowInInterpolator()
        }
        TransitionManager.beginDelayedTransition(mainContainer as ViewGroup, transition)
    }

    private fun openBrowserUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Toast.makeText(this, "无法打开浏览器：$url", Toast.LENGTH_LONG).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val curTheme = PulsePrefs.getTheme(this)
        deskFaceView.setTheme(curTheme, animate = false)
        liveFaceView.setTheme(curTheme, animate = false)
        updateThemeTiles(curTheme)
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
        updateThemeTiles(curTheme)
        updateRotationPills(PulsePrefs.getRotationDegrees(this))
        applyDisplayLayout(resources.configuration)
        applyKeepScreenOn()
        if (PulsePrefs.isCoverAutoShowEnabled(this) || PulsePrefs.isLiveMonitorEnabled(this)) {
            applyLiveMonitor(true)
        }
        if (PulsePrefs.isEmbeddedTsEnabled(this)) {
            startTsStatusPolling()
        }
        pushFleetData(PulsePrefs.getHostStates(this))
        startForegroundAutoRefresh()
        playStaggeredEntranceIfNeeded()
    }

    override fun onPause() {
        autoRefreshJob?.cancel()
        autoRefreshJob = null
        tsStatusPollJob?.cancel()
        tsStatusPollJob = null
        super.onPause()
    }

    private fun applyTheme(theme: CoverTheme, animate: Boolean) {
        deskFaceView.setTheme(theme, animate = animate)
        liveFaceView.setTheme(theme, animate = animate)
        updateThemeTiles(theme)
        CoverPulseWidgetProvider.renderAll(this)
    }

    private fun updateThemeTiles(active: CoverTheme) {
        tileThemeNothing.setBackgroundResource(
            if (active == CoverTheme.NOTHING_DOT) R.drawable.bg_glass_subcard_active else R.drawable.bg_glass_subcard
        )
        tileThemeCrt.setBackgroundResource(
            if (active == CoverTheme.CRT_TERMINAL) R.drawable.bg_glass_subcard_active else R.drawable.bg_glass_subcard
        )
        tileThemeEink.setBackgroundResource(
            if (active == CoverTheme.E_INK_PIXEL) R.drawable.bg_glass_subcard_active else R.drawable.bg_glass_subcard
        )
        tileThemeGlass.setBackgroundResource(
            if (active == CoverTheme.APPLE_GLASS) R.drawable.bg_glass_subcard_active else R.drawable.bg_glass_subcard
        )
    }

    private fun updateRotationPills(deg: Int) {
        val pairs = listOf(btnRot0 to 0, btnRot90 to 90, btnRot180 to 180, btnRot270 to 270)
        for ((pill, d) in pairs) {
            val active = (deg == d)
            pill.setBackgroundResource(if (active) R.drawable.bg_glass_pill_active else R.drawable.bg_glass_pill)
            pill.setTextColor(if (active) Color.parseColor("#E0F2FE") else Color.parseColor("#94A3B8"))
        }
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
            liquidBackdrop.visibility = View.GONE
            deskFaceView.visibility = View.VISIBLE
            mainScroll.visibility = View.GONE
            deskFaceView.setBurnInGuardEnabled(PulsePrefs.isBurnInGuardEnabled(this))
            deskFaceView.markUserInteraction()
            deskFaceView.setRotationDegrees(PulsePrefs.getRotationDegrees(this), animate = false)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            liquidBackdrop.visibility = View.VISIBLE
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
        updateRotationPills(next)
        if (isCoverDeskMode) {
            deskFaceView.setRotationDegrees(next, animate = animate)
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

    private fun refreshNow(showFeedback: Boolean = false) {
        tvSyncPill.text = "◌ 同步中"
        lifecycleScope.launch {
            val states = TelemetryClient.fetchAllAndCache(this@MainActivity)
            CoverPulseWidgetProvider.renderAll(this@MainActivity)
            pushFleetData(states)
            val online = states.count { it.isOnline }
            tvSyncPill.text = if (online > 0) "● 已同步" else "○ 刷新"
            if (showFeedback) {
                Toast.makeText(
                    this@MainActivity,
                    if (online > 0) "已同步 $online/${states.size} 台电脑" else "暂无在线节点",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun pushFleetData(states: List<HostState>) {
        val activeId = PulsePrefs.getActiveHostId(this)
        deskFaceView.setFleetData(states, activeId)
        liveFaceView.setFleetData(states, activeId)
        renderHostListUi(states, activeId)
        val online = states.count { it.isOnline }
        tvSyncPill.text = if (online > 0) "● $online 在线" else "○ 刷新"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
