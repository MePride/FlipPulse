package com.mepride.flippulse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View

/**
 * Compact 60fps luminous radar animation for LAN + Tailscale network sniffing.
 */
class RadarScanView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    var isScanning: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                startMs = SystemClock.uptimeMillis()
                postInvalidateOnAnimation()
            } else {
                invalidate()
            }
        }

    private var startMs = 0L

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.3f)
    }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#38BDF8")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxR = (minOf(width, height) * 0.5f) - dp(2f)
        if (maxR <= 0f) return

        // Base concentric glass rings
        ringPaint.color = Color.argb(56, 56, 189, 248)
        canvas.drawCircle(cx, cy, maxR, ringPaint)
        ringPaint.color = Color.argb(40, 56, 189, 248)
        canvas.drawCircle(cx, cy, maxR * 0.58f, ringPaint)

        if (isScanning) {
            val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
            val angle = (elapsed % 1200L) / 1200f * 360f
            val pulse1 = (elapsed % 1400L) / 1400f
            val pulse2 = ((elapsed + 700L) % 1400L) / 1400f

            // Expanding sonar ripples
            drawPulseRing(canvas, cx, cy, maxR, pulse1)
            drawPulseRing(canvas, cx, cy, maxR, pulse2)

            // Rotating radar sweep cone
            canvas.save()
            canvas.rotate(angle, cx, cy)
            sweepPaint.shader = SweepGradient(
                cx,
                cy,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    Color.argb(36, 56, 189, 248),
                    Color.argb(145, 52, 211, 153),
                ),
                floatArrayOf(0f, 0.70f, 0.90f, 1f),
            )
            canvas.drawCircle(cx, cy, maxR, sweepPaint)
            sweepPaint.shader = null
            canvas.restore()

            dotPaint.color = Color.parseColor("#34D399")
            canvas.drawCircle(cx, cy, dp(3.4f), dotPaint)
            postInvalidateOnAnimation()
        } else {
            dotPaint.color = Color.parseColor("#38BDF8")
            canvas.drawCircle(cx, cy, dp(3.0f), dotPaint)
        }
    }

    private fun drawPulseRing(canvas: Canvas, cx: Float, cy: Float, maxR: Float, progress: Float) {
        val alpha = ((1f - progress) * 145f).toInt().coerceIn(0, 145)
        ringPaint.color = Color.argb(alpha, 52, 211, 153)
        canvas.drawCircle(cx, cy, maxR * (0.22f + 0.78f * progress), ringPaint)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
