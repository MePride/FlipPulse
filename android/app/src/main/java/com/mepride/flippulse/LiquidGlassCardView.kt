package com.mepride.flippulse

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.interpolator.view.animation.FastOutSlowInInterpolator

/**
 * Liquid Glass container inspired by ClashMetaForAndroid's stateful ActionCard
 * fused with translucent frosted glass depth, specular refraction rim, interactive
 * finger glow, and real spring-physics touch feedback.
 */
class LiquidGlassCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Tone(
        val topFill: Int,
        val bottomFill: Int,
        val rimHighlight: Int,
        val rimAccent: Int,
        val sheenAlpha: Int,
    ) {
        NEUTRAL(
            topFill = Color.argb(190, 22, 30, 46),
            bottomFill = Color.argb(166, 12, 16, 26),
            rimHighlight = Color.argb(92, 255, 255, 255),
            rimAccent = Color.argb(56, 125, 211, 252),
            sheenAlpha = 28,
        ),
        EMERALD(
            topFill = Color.argb(198, 12, 54, 44),
            bottomFill = Color.argb(176, 8, 28, 26),
            rimHighlight = Color.argb(120, 167, 243, 208),
            rimAccent = Color.argb(96, 52, 211, 153),
            sheenAlpha = 36,
        ),
        AMBER(
            topFill = Color.argb(198, 56, 38, 14),
            bottomFill = Color.argb(176, 30, 19, 9),
            rimHighlight = Color.argb(122, 253, 230, 138),
            rimAccent = Color.argb(92, 251, 191, 36),
            sheenAlpha = 34,
        ),
        CYAN(
            topFill = Color.argb(198, 14, 44, 68),
            bottomFill = Color.argb(176, 8, 24, 38),
            rimHighlight = Color.argb(122, 186, 230, 253),
            rimAccent = Color.argb(98, 56, 189, 248),
            sheenAlpha = 36,
        ),
        SUBTLE(
            topFill = Color.argb(148, 26, 35, 52),
            bottomFill = Color.argb(120, 15, 21, 33),
            rimHighlight = Color.argb(66, 255, 255, 255),
            rimAccent = Color.argb(38, 148, 163, 184),
            sheenAlpha = 20,
        ),
    }

    var cornerRadiusDp: Float = 24f
        set(value) {
            field = value
            invalidateOutline()
            invalidate()
        }

    var isPressable: Boolean = false

    private var currentTone: Tone = Tone.NEUTRAL
    private var topFillColor: Int = Tone.NEUTRAL.topFill
    private var bottomFillColor: Int = Tone.NEUTRAL.bottomFill
    private var rimHighlightColor: Int = Tone.NEUTRAL.rimHighlight
    private var rimAccentColor: Int = Tone.NEUTRAL.rimAccent
    private var sheenAlpha: Int = Tone.NEUTRAL.sheenAlpha
    private var toneAnimator: ValueAnimator? = null

    private val cardRect = RectF()
    private val borderRect = RectF()
    private val sheenRect = RectF()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val touchGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private var touchGlowAlpha: Float = 0f
    private var touchX: Float = 0f
    private var touchY: Float = 0f
    private var glowAnimator: ValueAnimator? = null

    private val scaleXSpring = SpringAnimation(this, DynamicAnimation.SCALE_X, 1f).apply {
        spring = SpringForce(1f).apply {
            dampingRatio = 0.56f
            stiffness = 420f
        }
    }
    private val scaleYSpring = SpringAnimation(this, DynamicAnimation.SCALE_Y, 1f).apply {
        spring = SpringForce(1f).apply {
            dampingRatio = 0.56f
            stiffness = 420f
        }
    }

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(cornerRadiusDp))
            }
        }
        elevation = dp(6f)
    }

    fun setTone(tone: Tone, animate: Boolean = true) {
        if (tone == currentTone && toneAnimator == null) return
        currentTone = tone
        toneAnimator?.cancel()
        if (!animate || !isLaidOut) {
            topFillColor = tone.topFill
            bottomFillColor = tone.bottomFill
            rimHighlightColor = tone.rimHighlight
            rimAccentColor = tone.rimAccent
            sheenAlpha = tone.sheenAlpha
            invalidate()
            return
        }
        val startTop = topFillColor
        val startBot = bottomFillColor
        val startRimHi = rimHighlightColor
        val startRimAcc = rimAccentColor
        val startSheen = sheenAlpha
        val eval = ArgbEvaluator()
        toneAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                topFillColor = eval.evaluate(f, startTop, tone.topFill) as Int
                bottomFillColor = eval.evaluate(f, startBot, tone.bottomFill) as Int
                rimHighlightColor = eval.evaluate(f, startRimHi, tone.rimHighlight) as Int
                rimAccentColor = eval.evaluate(f, startRimAcc, tone.rimAccent) as Int
                sheenAlpha = (startSheen + (tone.sheenAlpha - startSheen) * f).toInt()
                invalidate()
            }
            start()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isPressable || isClickable) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchX = ev.x
                    touchY = ev.y
                    animatePress(true)
                    animateGlow(1f, 140L)
                }
                MotionEvent.ACTION_MOVE -> {
                    touchX = ev.x
                    touchY = ev.y
                    if (touchGlowAlpha > 0.05f) invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    animatePress(false)
                    animateGlow(0f, 280L)
                    if (isClickable) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    animatePress(false)
                    animateGlow(0f, 220L)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun animatePress(pressed: Boolean) {
        val target = if (pressed) 0.976f else 1.0f
        scaleXSpring.animateToFinalPosition(target)
        scaleYSpring.animateToFinalPosition(target)
    }

    private fun animateGlow(target: Float, dur: Long) {
        glowAnimator?.cancel()
        glowAnimator = ValueAnimator.ofFloat(touchGlowAlpha, target).apply {
            duration = dur
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener {
                touchGlowAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val radius = dp(cornerRadiusDp)
        val strokeW = dp(1.1f)
        cardRect.set(0f, 0f, w, h)
        borderRect.set(strokeW * 0.5f, strokeW * 0.5f, w - strokeW * 0.5f, h - strokeW * 0.5f)

        // 1. Translucent frosted liquid glass body fill
        fillPaint.shader = LinearGradient(
            0f,
            0f,
            w * 0.25f,
            h,
            topFillColor,
            bottomFillColor,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(cardRect, radius, radius, fillPaint)
        fillPaint.shader = null

        // 2. Upper curved specular glass sheen (gives liquid lens depth)
        sheenRect.set(dp(1.5f), dp(1.5f), w - dp(1.5f), (h * 0.44f).coerceAtMost(dp(110f)))
        sheenPaint.shader = LinearGradient(
            0f,
            sheenRect.top,
            0f,
            sheenRect.bottom,
            Color.argb(sheenAlpha, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(sheenRect, radius - dp(1f), radius - dp(1f), sheenPaint)
        sheenPaint.shader = null

        // 3. Interactive liquid specular glow following finger touch
        if (touchGlowAlpha > 0.01f) {
            val glowRadius = (w * 0.52f).coerceAtLeast(dp(140f))
            val alphaCenter = (touchGlowAlpha * 56f).toInt().coerceIn(0, 80)
            touchGlowPaint.shader = RadialGradient(
                touchX,
                touchY,
                glowRadius,
                intArrayOf(Color.argb(alphaCenter, 224, 242, 254), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(cardRect, radius, radius, touchGlowPaint)
            touchGlowPaint.shader = null
        }

        // 4. Directional iridescent specular border rim
        borderPaint.strokeWidth = strokeW
        borderPaint.shader = LinearGradient(
            0f,
            0f,
            w,
            h,
            intArrayOf(
                rimHighlightColor,
                rimAccentColor,
                Color.argb(26, 255, 255, 255),
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(borderRect, radius - strokeW * 0.5f, radius - strokeW * 0.5f, borderPaint)
        borderPaint.shader = null

        // 5. Ultra-fine top inner highlight line
        innerRimPaint.strokeWidth = dp(0.7f)
        innerRimPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            dp(26f),
            Color.argb(46, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(
            dp(1.8f),
            dp(1.8f),
            w - dp(1.8f),
            h - dp(1.8f),
            radius - dp(1.8f),
            radius - dp(1.8f),
            innerRimPaint,
        )
        innerRimPaint.shader = null

        super.onDraw(canvas)
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density
}
