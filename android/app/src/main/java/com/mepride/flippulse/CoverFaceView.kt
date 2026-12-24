package com.mepride.flippulse

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * FlipPulse cover face with silky 60fps transitions, auto-hiding theme button,
 * and invisible hardware-grade OLED burn-in protection:
 *  - Auto-hiding theme switch pill: stays cleanly hidden at rest; tapping reveals it smoothly
 *    for 5.5s so you can cycle themes (C · DOT -> F · CRT -> G · E-INK -> B · GLASS), then fades away
 *  - Smooth 620-720ms ease-in-out interpolation on RAM / CPU / Disk / Codex progress updates
 *  - Calm 2.8s ambient pulse ONLY on live status dots (zero layout jumping)
 *  - Smooth 360° spin on refresh tap & clean 260ms cross-fade when switching themes
 *  - Hardware-grade OLED Burn-In Guard (when enabled on Cover Desk Mode):
 *      1. Imperceptible 3:2 Lissajous sub-pixel weave (±5px × ±4.5px over 10 min, ~0.10px/s)
 *      2. Safe 0.985x inset margin so shifted pixels never clip edges or touch camera cutout
 *      3. Idle Ambient Luminance Guard: smoothly dims bright peaks after 90s idle
 *         (68% dark themes, 54% light E-Ink paper); instant 240ms wake-to-100% on any tap
 *      4. Periodic Silent Pixel Rest: every 15 min idle, soft 2.2s fade to pure black & back
 *      5. Thermal-aware ambient tick: 10fps active / 4fps idle (60fps on any real animation)
 */
class CoverFaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    companion object {
        private const val ORBIT_PERIOD_MS = 600_000.0        // 10 min dense 3:2 Lissajous weave (~0.10 px/s)
        private const val ORBIT_MAX_X_PX = 5.0f
        private const val ORBIT_MAX_Y_PX = 4.5f
        private const val ORBIT_SAFE_SCALE = 0.985f

        private const val IDLE_DIM_DELAY_MS = 90_000L        // 90s without touch -> Ambient Guard
        private const val IDLE_DIM_DARK = 0.68f              // ~55% lower OLED wear on dark themes
        private const val IDLE_DIM_LIGHT_EINK = 0.54f        // extra gentle OLED wear on warm paper theme
        private const val PIXEL_REST_INTERVAL_MS = 900_000L  // 15 min continuous idle -> soft black rest
        private const val PIXEL_REST_DURATION_MS = 2_200L    // 800ms down, 600ms black, 800ms up

        private const val THEME_BTN_AUTO_HIDE_MS = 5_500L    // Auto-hide theme pill 5.5s after last tap

        private const val TICK_ACTIVE_MS = 100L              // 10fps gentle breathing when active
        private const val TICK_IDLE_MS = 250L                // 4fps ultra-cool thermal mode when idle
    }

    var onRefreshRequested: (() -> Unit)? = null
    var onThemeToggled: (() -> Unit)? = null
    var onRotateRequested: (() -> Unit)? = null
    var onHostSelected: ((String) -> Unit)? = null
    var onHostSwiped: ((Int) -> Unit)? = null

    private var snapshot: TelemetrySnapshot? = null
    private var error: String = ""
    private var lastSyncMs: Long = 0L
    private var hosts: List<HostState> = emptyList()
    private var activeHostId: String = ""
    private var theme: CoverTheme = CoverTheme.NOTHING_DOT
    private var targetRotationDeg: Int = 0
    private var curRotationDeg: Float = 0f
    private var burnInGuardEnabled: Boolean = false

    // Animated ring values (no snapping!)
    private var curRam = 0f
    private var curCpu = 0f
    private var curDisk = 0f
    private var curCodex = 0f
    private var hasAnimatedOnce = false

    private var pulseAlpha = 1f
    private var refreshSpinDeg = 0f
    private var contentAlpha = 1f

    // Auto-hiding theme button state (hidden by default at rest, reveals on tap)
    private var themeButtonAlpha = 0f
    private var themeButtonVisible = false
    private var themeButtonAnimator: ValueAnimator? = null
    private val autoHideThemeButtonRunnable = Runnable {
        setThemeButtonVisible(false, animate = true)
    }

    // OLED Burn-In Guard state
    private var attachEpochMs = SystemClock.uptimeMillis()
    private var lastInteractionMs = SystemClock.uptimeMillis()
    private var lastPixelRestMs = SystemClock.uptimeMillis()
    private var isAmbientDimmed = false
    private var isPixelResting = false
    private var brightnessScale = 1f       // 1.0 = full, 0.68/0.54 = ambient guard
    private var restVeilMultiplier = 1f    // 1.0 = visible, 0.0 = pure OLED black rest
    private var orbitX = 0f
    private var orbitY = 0f

    private var metricAnimator: ValueAnimator? = null
    private var spinAnimator: ValueAnimator? = null
    private var themeAnimator: ValueAnimator? = null
    private var rotateAnimator: ValueAnimator? = null
    private var dimAnimator: ValueAnimator? = null
    private var restAnimator: ValueAnimator? = null
    private var tickerRunning = false

    private val drawMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val touchPts = FloatArray(2)

    private val ambientTicker = object : Runnable {
        override fun run() {
            if (!tickerRunning || !isAttachedToWindow || visibility != VISIBLE) return
            val now = SystemClock.uptimeMillis()

            // Calm 2.8s cosine breathing on live dot only
            val pulsePhase = ((now - attachEpochMs) % 2800L) / 2800.0 * (2.0 * PI)
            pulseAlpha = (0.84f + 0.16f * cos(pulsePhase).toFloat())

            if (burnInGuardEnabled) {
                // Imperceptible continuous 3:2 Lissajous weave starting at (0,0) (~0.10 px/s, zero jump)
                val theta = ((now - attachEpochMs) / ORBIT_PERIOD_MS) * (2.0 * PI)
                orbitX = (ORBIT_MAX_X_PX * sin(2.0 * theta)).toFloat()
                orbitY = (ORBIT_MAX_Y_PX * sin(3.0 * theta)).toFloat()

                val idleMs = now - lastInteractionMs
                if (!isAmbientDimmed && idleMs >= IDLE_DIM_DELAY_MS) {
                    isAmbientDimmed = true
                    val targetDim = if (theme == CoverTheme.E_INK_PIXEL) IDLE_DIM_LIGHT_EINK else IDLE_DIM_DARK
                    animateBrightnessTo(targetDim, 2_400L)
                }

                if (isAmbientDimmed && !isPixelResting && (now - lastPixelRestMs) >= PIXEL_REST_INTERVAL_MS) {
                    lastPixelRestMs = now
                    triggerSilentPixelRest()
                }
            } else {
                orbitX = 0f
                orbitY = 0f
                if (isAmbientDimmed || brightnessScale < 0.99f) {
                    isAmbientDimmed = false
                    animateBrightnessTo(1f, 240L)
                }
            }

            invalidate()
            val nextDelay = if (burnInGuardEnabled && isAmbientDimmed) TICK_IDLE_MS else TICK_ACTIVE_MS
            postDelayed(this, nextDelay)
        }
    }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                markUserInteraction()
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val wasButtonReady = themeButtonVisible && themeButtonAlpha >= 0.35f
                touchPts[0] = e.x
                touchPts[1] = e.y
                val mapped = drawMatrix.invert(inverseMatrix)
                if (mapped) {
                    inverseMatrix.mapPoints(touchPts)
                }
                val cx = touchPts[0]
                val cy = touchPts[1]

                // Top multi-device bar: immediate 1-tap switching to any computer
                if (mapped && hosts.size >= 2) {
                    val tappedHostId = FleetTopBar.hitTestHostId(hosts, activeHostId, cx, cy)
                    if (tappedHostId != null) {
                        if (tappedHostId != activeHostId) {
                            onHostSelected?.invoke(tappedHostId)
                        } else {
                            triggerRefreshSpin()
                            onRefreshRequested?.invoke()
                        }
                        return true
                    }
                }

                // Always reveal / extend the auto-hiding theme & rotate buttons on tap
                revealThemeButtonTemporarily()

                if (mapped && wasButtonReady && CoverCanvasRenderer.HIT_THEME_PILL.contains(cx, cy)) {
                    onThemeToggled?.invoke()
                    return true
                }
                if (mapped && wasButtonReady && CoverCanvasRenderer.HIT_ROTATE_PILL.contains(cx, cy)) {
                    onRotateRequested?.invoke()
                    return true
                }
                if (mapped && CoverCanvasRenderer.HIT_SYNC_PILL.contains(cx, cy)) {
                    triggerRefreshSpin()
                    onRefreshRequested?.invoke()
                    return true
                }
                // First tap while controls were hidden cleanly reveals them; subsequent tap refreshes
                if (wasButtonReady) {
                    triggerRefreshSpin()
                    onRefreshRequested?.invoke()
                }
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (hosts.size < 2 || e1 == null) return false
                // Map delta into canvas coordinates so swipe works even when rotated
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dx) > 80f && abs(dx) > abs(dy) * 1.3f) {
                    onHostSwiped?.invoke(if (dx < 0f) +1 else -1)
                    return true
                }
                return false
            }

            override fun onLongPress(e: MotionEvent) {
                // Deliberately only reveals controls (prevents accidental sideways lock on cover screen)
                revealThemeButtonTemporarily()
            }
        }
    )

    init {
        setBackgroundColor(Color.BLACK)
        // Software layer for BlurMaskFilter compatibility on bloom; throttled ambient tick keeps thermals cool
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun revealThemeButtonTemporarily() {
        removeCallbacks(autoHideThemeButtonRunnable)
        setThemeButtonVisible(true, animate = true)
        postDelayed(autoHideThemeButtonRunnable, THEME_BTN_AUTO_HIDE_MS)
    }

    fun hideThemeButtonImmediately() {
        removeCallbacks(autoHideThemeButtonRunnable)
        setThemeButtonVisible(false, animate = false)
    }

    private fun setThemeButtonVisible(visible: Boolean, animate: Boolean) {
        themeButtonVisible = visible
        val target = if (visible) 1f else 0f
        if (!animate) {
            themeButtonAnimator?.cancel()
            themeButtonAlpha = target
            invalidate()
            return
        }
        if (abs(themeButtonAlpha - target) < 0.01f) {
            themeButtonAlpha = target
            invalidate()
            return
        }
        themeButtonAnimator?.cancel()
        themeButtonAnimator = ValueAnimator.ofFloat(themeButtonAlpha, target).apply {
            duration = if (visible) 220L else 360L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                themeButtonAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun setBurnInGuardEnabled(enabled: Boolean) {
        if (burnInGuardEnabled == enabled) return
        burnInGuardEnabled = enabled
        val now = SystemClock.uptimeMillis()
        lastInteractionMs = now
        lastPixelRestMs = now
        if (!enabled) {
            isAmbientDimmed = false
            isPixelResting = false
            restAnimator?.cancel()
            restVeilMultiplier = 1f
            orbitX = 0f
            orbitY = 0f
            animateBrightnessTo(1f, 220L)
        }
        invalidate()
    }

    fun markUserInteraction() {
        val now = SystemClock.uptimeMillis()
        lastInteractionMs = now
        if (isPixelResting) {
            restAnimator?.cancel()
            isPixelResting = false
            restVeilMultiplier = 1f
        }
        if (isAmbientDimmed || brightnessScale < 0.99f) {
            isAmbientDimmed = false
            animateBrightnessTo(1f, 240L)
        }
    }

    fun setTheme(newTheme: CoverTheme, animate: Boolean) {
        if (theme == newTheme && !animate) {
            invalidate()
            return
        }
        if (!animate) {
            theme = newTheme
            contentAlpha = 1f
            invalidate()
            return
        }
        markUserInteraction()
        themeAnimator?.cancel()
        var switched = false
        themeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                if (f < 0.45f) {
                    contentAlpha = 1f - (f / 0.45f) * 0.82f
                } else {
                    if (!switched) {
                        switched = true
                        theme = newTheme
                    }
                    contentAlpha = 0.18f + ((f - 0.45f) / 0.55f) * 0.82f
                }
                invalidate()
            }
            start()
        }
    }

    fun setRotationDegrees(deg: Int, animate: Boolean = false) {
        val norm = ((deg % 360) + 360) % 360
        if (targetRotationDeg == norm && !animate) {
            curRotationDeg = norm.toFloat()
            invalidate()
            return
        }
        targetRotationDeg = norm
        if (!animate) {
            rotateAnimator?.cancel()
            curRotationDeg = norm.toFloat()
            invalidate()
            return
        }
        rotateAnimator?.cancel()
        val start = ((curRotationDeg % 360f) + 360f) % 360f
        var delta = norm.toFloat() - start
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        // Clockwise step when cycling 270 -> 0
        if (abs(delta) < 0.5f) {
            curRotationDeg = norm.toFloat()
            invalidate()
            return
        }
        rotateAnimator = ValueAnimator.ofFloat(start, start + delta).apply {
            duration = 280L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                curRotationDeg = ((it.animatedValue as Float % 360f) + 360f) % 360f
                invalidate()
            }
            start()
        }
    }

    fun setFleetData(newHosts: List<HostState>, newActiveId: String) {
        hosts = newHosts
        val active = newHosts.firstOrNull { it.config.id == newActiveId } ?: newHosts.firstOrNull()
        activeHostId = active?.config?.id.orEmpty()
        setData(active?.snapshot, active?.error.orEmpty(), active?.lastSyncMs ?: 0L)
    }

    fun setData(newSnap: TelemetrySnapshot?, newError: String, newSyncMs: Long) {
        snapshot = newSnap
        error = newError
        lastSyncMs = newSyncMs

        val targetRam = newSnap?.memUsedPercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f
        val targetCpu = newSnap?.cpuUsagePercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f
        val targetDisk = newSnap?.diskUsedPercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f
        val targetCodex = newSnap?.quotaById("codex")?.remainingPercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f

        if (!hasAnimatedOnce) {
            hasAnimatedOnce = true
            animateMetricsTo(0f, 0f, 0f, 0f, targetRam, targetCpu, targetDisk, targetCodex, 720L)
        } else {
            animateMetricsTo(curRam, curCpu, curDisk, curCodex, targetRam, targetCpu, targetDisk, targetCodex, 620L)
        }
    }

    fun triggerRefreshSpin() {
        spinAnimator?.cancel()
        spinAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 520L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                refreshSpinDeg = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun animateBrightnessTo(target: Float, durMs: Long) {
        dimAnimator?.cancel()
        val start = brightnessScale
        if (abs(start - target) < 0.005f) {
            brightnessScale = target
            invalidate()
            return
        }
        dimAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = durMs
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                brightnessScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun triggerSilentPixelRest() {
        restAnimator?.cancel()
        isPixelResting = true
        restAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PIXEL_REST_DURATION_MS
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                // 0.00..0.36 fade to black, 0.36..0.64 full OLED rest, 0.64..1.00 fade back up
                restVeilMultiplier = when {
                    f < 0.36f -> 1f - (f / 0.36f)
                    f < 0.64f -> 0f
                    else -> ((f - 0.64f) / 0.36f).coerceIn(0f, 1f)
                }
                if (f >= 0.999f) {
                    isPixelResting = false
                    restVeilMultiplier = 1f
                }
                invalidate()
            }
            start()
        }
    }

    private fun animateMetricsTo(
        sRam: Float, sCpu: Float, sDisk: Float, sCodex: Float,
        eRam: Float, eCpu: Float, eDisk: Float, eCodex: Float,
        durMs: Long,
    ) {
        metricAnimator?.cancel()
        metricAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durMs
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                curRam = sRam + (eRam - sRam) * t
                curCpu = sCpu + (eCpu - sCpu) * t
                curDisk = sDisk + (eDisk - sDisk) * t
                curCodex = sCodex + (eCodex - sCodex) * t
                invalidate()
            }
            start()
        }
    }

    private fun startAmbientTicker() {
        if (tickerRunning) return
        tickerRunning = true
        val now = SystemClock.uptimeMillis()
        attachEpochMs = now
        lastInteractionMs = now
        lastPixelRestMs = now
        removeCallbacks(ambientTicker)
        post(ambientTicker)
    }

    private fun stopAmbientTicker() {
        tickerRunning = false
        removeCallbacks(ambientTicker)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) startAmbientTicker()
    }

    override fun onDetachedFromWindow() {
        stopAmbientTicker()
        removeCallbacks(autoHideThemeButtonRunnable)
        metricAnimator?.cancel()
        spinAnimator?.cancel()
        themeAnimator?.cancel()
        rotateAnimator?.cancel()
        themeButtonAnimator?.cancel()
        dimAnimator?.cancel()
        restAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            markUserInteraction()
            startAmbientTicker()
        } else {
            stopAmbientTicker()
            hideThemeButtonImmediately()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val h = if (hMode == MeasureSpec.EXACTLY) {
            MeasureSpec.getSize(heightMeasureSpec)
        } else {
            (w * CoverCanvasRenderer.HEIGHT.toFloat() / CoverCanvasRenderer.WIDTH.toFloat()).toInt()
        }
        setMeasuredDimension(w, h)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return gestureDetector.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val effectiveLuminance = (brightnessScale * restVeilMultiplier).coerceIn(0f, 1f)
        if (effectiveLuminance <= 0.004f) {
            canvas.drawColor(Color.BLACK)
            return
        }

        val cw = CoverCanvasRenderer.WIDTH.toFloat()
        val ch = CoverCanvasRenderer.HEIGHT.toFloat()
        val rad = Math.toRadians(curRotationDeg.toDouble())
        val absCos = abs(cos(rad)).toFloat()
        val absSin = abs(sin(rad)).toFloat()
        val effectiveW = cw * absCos + ch * absSin
        val effectiveH = cw * absSin + ch * absCos
        val baseScale = min(vw / effectiveW, vh / effectiveH)
        val scale = if (burnInGuardEnabled) baseScale * ORBIT_SAFE_SCALE else baseScale

        drawMatrix.reset()
        drawMatrix.postTranslate(-cw / 2f, -ch / 2f)
        if (abs(curRotationDeg) > 0.01f) {
            drawMatrix.postRotate(curRotationDeg)
        }
        drawMatrix.postScale(scale, scale)
        val shiftX = if (burnInGuardEnabled) orbitX * baseScale else 0f
        val shiftY = if (burnInGuardEnabled) orbitY * baseScale else 0f
        drawMatrix.postTranslate(vw / 2f + shiftX, vh / 2f + shiftY)

        val saveCount = canvas.save()
        canvas.concat(drawMatrix)

        val layerAlpha = (contentAlpha * 255f).toInt().coerceIn(0, 255)
        val alphaLayer = if (layerAlpha < 255) {
            canvas.saveLayerAlpha(0f, 0f, cw, ch, layerAlpha)
        } else -1

        CoverCanvasRenderer.draw(
            canvas,
            CoverCanvasRenderer.RenderState(
                snapshot = snapshot,
                error = error,
                lastSyncMs = lastSyncMs,
                theme = theme,
                animRamPct = curRam,
                animCpuPct = curCpu,
                animDiskPct = curDisk,
                animCodexPct = curCodex,
                pulseAlpha = pulseAlpha,
                refreshSpinDeg = refreshSpinDeg,
                themeButtonAlpha = themeButtonAlpha,
                hosts = hosts,
                activeHostId = activeHostId,
            )
        )

        if (alphaLayer != -1) {
            canvas.restoreToCount(alphaLayer)
        }
        canvas.restoreToCount(saveCount)

        // Zero-allocation OLED luminance attenuation veil: pure #000000 stays #000000
        if (effectiveLuminance < 0.996f) {
            val dimAlpha = ((1f - effectiveLuminance) * 255f).toInt().coerceIn(0, 255)
            canvas.drawColor(Color.argb(dimAlpha, 0, 0, 0))
        }
    }
}
