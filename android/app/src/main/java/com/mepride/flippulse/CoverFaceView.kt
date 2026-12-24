package com.mepride.flippulse

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlin.math.cos
import kotlin.math.min

/**
 * Hardware-accelerated 60fps FlipPulse cover face with restrained, silky motion:
 *  - Smooth 650ms ease-in-out interpolation on RAM / CPU / Disk / Codex progress updates
 *  - Calm 2.8s ambient pulse ONLY on live status dots (zero layout jumping)
 *  - Smooth 360° spin on refresh tap
 *  - Clean 220ms fade transition when switching between Theme B (Apple Glass) and Theme C (Nothing Dot)
 */
class CoverFaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onRefreshRequested: (() -> Unit)? = null
    var onThemeToggled: (() -> Unit)? = null
    var onLongPressRotate: (() -> Unit)? = null

    private var snapshot: TelemetrySnapshot? = null
    private var error: String = ""
    private var lastSyncMs: Long = 0L
    private var theme: CoverTheme = CoverTheme.APPLE_GLASS
    private var rotationDeg: Int = 0

    // Animated ring values (no snapping!)
    private var curRam = 0f
    private var curCpu = 0f
    private var curDisk = 0f
    private var curCodex = 0f
    private var hasAnimatedOnce = false

    private var pulseAlpha = 1f
    private var refreshSpinDeg = 0f
    private var contentAlpha = 1f

    private var metricAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var spinAnimator: ValueAnimator? = null
    private var themeAnimator: ValueAnimator? = null

    private val drawMatrix = Matrix()
    private val inverseMatrix = Matrix()
    private val touchPts = FloatArray(2)

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                touchPts[0] = e.x
                touchPts[1] = e.y
                if (drawMatrix.invert(inverseMatrix)) {
                    inverseMatrix.mapPoints(touchPts)
                    val cx = touchPts[0]
                    val cy = touchPts[1]
                    if (CoverCanvasRenderer.HIT_THEME_PILL.contains(cx, cy)) {
                        onThemeToggled?.invoke()
                        return true
                    }
                    if (CoverCanvasRenderer.HIT_SYNC_PILL.contains(cx, cy)) {
                        triggerRefreshSpin()
                        onRefreshRequested?.invoke()
                        return true
                    }
                }
                triggerRefreshSpin()
                onRefreshRequested?.invoke()
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                onLongPressRotate?.invoke()
            }
        }
    )

    init {
        setBackgroundColor(Color.BLACK)
        // Software layer only for BlurMaskFilter compatibility on outer bloom; 748x720 stays ultra-fast
        setLayerType(LAYER_TYPE_SOFTWARE, null)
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

    fun setRotationDegrees(deg: Int) {
        val norm = ((deg % 360) + 360) % 360
        if (rotationDeg != norm) {
            rotationDeg = norm
            invalidate()
        }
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

    private fun startPulseIfVisible() {
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
            duration = 2800L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val rad = anim.animatedValue as Float
                // Gentle breathing between 0.68 and 1.0 (calm, never frantic)
                pulseAlpha = (0.84f + 0.16f * cos(rad.toDouble()).toFloat())
                invalidate()
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) startPulseIfVisible()
    }

    override fun onDetachedFromWindow() {
        stopPulse()
        metricAnimator?.cancel()
        spinAnimator?.cancel()
        themeAnimator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) {
            startPulseIfVisible()
        } else {
            stopPulse()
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

        val cw = CoverCanvasRenderer.WIDTH.toFloat()
        val ch = CoverCanvasRenderer.HEIGHT.toFloat()
        val rotatedQuarter = (rotationDeg == 90 || rotationDeg == 270)
        val effectiveW = if (rotatedQuarter) ch else cw
        val effectiveH = if (rotatedQuarter) cw else ch
        val scale = min(vw / effectiveW, vh / effectiveH)

        drawMatrix.reset()
        drawMatrix.postTranslate(-cw / 2f, -ch / 2f)
        if (rotationDeg != 0) {
            drawMatrix.postRotate(rotationDeg.toFloat())
        }
        drawMatrix.postScale(scale, scale)
        drawMatrix.postTranslate(vw / 2f, vh / 2f)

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
            )
        )

        if (alphaLayer != -1) {
            canvas.restoreToCount(alphaLayer)
        }
        canvas.restoreToCount(saveCount)
    }
}
