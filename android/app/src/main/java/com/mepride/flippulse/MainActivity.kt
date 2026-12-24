package com.mepride.flippulse

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var ivLiveFace: ImageView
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
                bars.left + dp(8),
                bars.top + dp(8),
                bars.right + dp(8),
                bars.bottom + dp(16)
            )
            insets
        }

        ivLiveFace = findViewById(R.id.iv_live_face)
        etServerUrl = findViewById(R.id.et_server_url)
        etToken = findViewById(R.id.et_token)
        swLiveMonitor = findViewById(R.id.sw_live_monitor)

        etServerUrl.setText(PulsePrefs.getServerUrl(this))
        etToken.setText(PulsePrefs.getToken(this))
        swLiveMonitor.isChecked = PulsePrefs.isLiveMonitorEnabled(this)

        ivLiveFace.setOnClickListener {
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

        renderFace(PulsePrefs.getCachedSnapshot(this), PulsePrefs.getLastError(this))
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
            renderFace(
                res.getOrNull() ?: PulsePrefs.getCachedSnapshot(this@MainActivity),
                if (res.isSuccess) "" else PulsePrefs.getLastError(this@MainActivity)
            )
        }
    }

    private fun renderFace(snap: TelemetrySnapshot?, error: String) {
        val bmp = CoverCanvasRenderer.renderSnapshot(
            snapshot = snap,
            error = error,
            lastSyncMs = PulsePrefs.getLastSyncMs(this),
        )
        ivLiveFace.setImageBitmap(bmp)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
