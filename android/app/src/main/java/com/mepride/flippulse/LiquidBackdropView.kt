package com.mepride.flippulse

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

/**
 * Ambient drifting luminous mesh behind the Liquid Glass settings cards.
 * Gives frosted translucent cards real depth, refraction tint, and calm motion.
 */
class LiquidBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var running = false
    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            postDelayed(this, 48L) // gentle ~20fps ambient drift
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startDrift()
    }

    override fun onDetachedFromWindow() {
        stopDrift()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) startDrift() else stopDrift()
    }

    fun startDrift() {
        if (running) return
        running = true
        removeCallbacks(frameRunnable)
        post(frameRunnable)
    }

    fun stopDrift() {
        running = false
        removeCallbacks(frameRunnable)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Deep obsidian midnight base
        canvas.drawColor(Color.parseColor("#05070E"))

        val t = SystemClock.uptimeMillis() * 0.00028f

        // Orb 1: Sapphire Cyan upper-left refraction glow
        drawOrb(
            canvas,
            cx = w * (0.16f + 0.10f * sin(t)),
            cy = h * (0.10f + 0.05f * cos(t * 0.8f)),
            radius = w * 0.72f,
            centerColor = Color.argb(66, 56, 189, 248),
            midColor = Color.argb(24, 14, 116, 144),
        )

        // Orb 2: Electric Indigo mid-right glow
        drawOrb(
            canvas,
            cx = w * (0.86f + 0.08f * cos(t * 0.75f + 1.3f)),
            cy = h * (0.38f + 0.07f * sin(t * 0.65f + 0.7f)),
            radius = w * 0.68f,
            centerColor = Color.argb(58, 99, 102, 241),
            midColor = Color.argb(18, 67, 56, 202),
        )

        // Orb 3: Emerald Mint lower-left glow
        drawOrb(
            canvas,
            cx = w * (0.22f + 0.11f * sin(t * 0.6f + 2.5f)),
            cy = h * (0.76f + 0.06f * cos(t * 0.7f + 1.9f)),
            radius = w * 0.70f,
            centerColor = Color.argb(52, 16, 185, 129),
            midColor = Color.argb(16, 6, 95, 70),
        )
    }

    private fun drawOrb(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        centerColor: Int,
        midColor: Int,
    ) {
        orbPaint.shader = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(centerColor, midColor, Color.TRANSPARENT),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, radius, orbPaint)
        orbPaint.shader = null
    }
}
