package com.mepride.flippulse

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pixel-faithful 748 x 720 Samsung Galaxy Z Flip 6 Flex Window renderer supporting two selectable themes:
 *  - APPLE_GLASS (Concept B): Deep obsidian frosted Bento cards, luminous concentric rounded-square gauges
 *  - NOTHING_DOT (Concept C): Pure OLED dot-matrix rounded-square rings, Swiss hairline grid, signature red accent
 *
 * Strictly protects hardware camera cutout Rect(379, 654, 748, 720).
 */
object CoverCanvasRenderer {
    const val WIDTH = 748
    const val HEIGHT = 720

    // Normalized hit boxes in 748 x 720 canvas space (all strictly left of camera cutout x=379)
    val HIT_SYNC_PILL = RectF(18f, 650f, 184f, 708f)
    val HIT_THEME_PILL = RectF(192f, 650f, 306f, 708f)
    val HIT_ROTATE_PILL = RectF(314f, 650f, 366f, 708f)

    data class RenderState(
        val snapshot: TelemetrySnapshot?,
        val error: String = "",
        val lastSyncMs: Long = 0L,
        val theme: CoverTheme = CoverTheme.NOTHING_DOT,
        val animRamPct: Float = 0f,
        val animCpuPct: Float = 0f,
        val animDiskPct: Float = 0f,
        val animCodexPct: Float = 0f,
        val pulseAlpha: Float = 1f,
        val refreshSpinDeg: Float = 0f,
        val themeButtonAlpha: Float = 1f,
    )

    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val regular = Typeface.create(Typeface.SANS_SERIF, 400, false)
    private val medium = Typeface.create(Typeface.SANS_SERIF, 500, false)
    private val semibold = Typeface.create(Typeface.SANS_SERIF, 600, false)
    private val bold = Typeface.create(Typeface.SANS_SERIF, 700, false)
    private val mono = Typeface.create(Typeface.MONOSPACE, 500, false)

    fun renderSnapshot(
        snapshot: TelemetrySnapshot?,
        error: String = "",
        lastSyncMs: Long = 0L,
        theme: CoverTheme = CoverTheme.APPLE_GLASS,
        rotationDegrees: Int = 0,
    ): Bitmap {
        val state = RenderState(
            snapshot = snapshot,
            error = error,
            lastSyncMs = lastSyncMs,
            theme = theme,
            animRamPct = snapshot?.memUsedPercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f,
            animCpuPct = snapshot?.cpuUsagePercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f,
            animDiskPct = snapshot?.diskUsedPercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f,
            animCodexPct = snapshot?.quotaById("codex")?.remainingPercent?.toFloat()?.coerceIn(0f, 100f) ?: 0f,
        )
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        bmp.density = Bitmap.DENSITY_NONE
        bmp.eraseColor(Color.BLACK)
        bmp.setHasAlpha(false)
        draw(Canvas(bmp), state)

        val rot = ((rotationDegrees % 360) + 360) % 360
        if (rot == 0) return bmp
        val matrix = Matrix().apply { postRotate(rot.toFloat()) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        bmp.recycle()
        return rotated
    }

    /** Direct hardware-accelerated Canvas draw (used by 60fps CoverFaceView and bitmap widget renderer). */
    fun draw(canvas: Canvas, state: RenderState) {
        canvas.drawColor(Color.BLACK)
        val syncMs = when {
            state.lastSyncMs > 0L -> state.lastSyncMs
            state.snapshot != null -> state.snapshot.timestamp * 1000L
            else -> 0L
        }
        val timeText = if (syncMs > 0L) {
            clock.format(Instant.ofEpochMilli(syncMs).atZone(ZoneId.systemDefault()))
        } else "--:--"

        val isOnline = state.snapshot != null && state.error.isBlank()
        val hostLabel = cleanHostName(state.snapshot?.hostName)

        // Hard clip: main region strictly y=[0..638], footer strictly x=[0..366], camera Rect(379,654,748,720) untouched!
        when (state.theme) {
            CoverTheme.APPLE_GLASS -> AppleGlassDrawer(canvas, state, hostLabel, timeText, isOnline).drawAll()
            CoverTheme.NOTHING_DOT -> NothingDotDrawer(canvas, state, hostLabel, timeText, isOnline).drawAll()
            CoverTheme.CRT_TERMINAL -> RetroThemeDrawers.drawCrtTerminal(canvas, state, hostLabel, timeText, isOnline)
            CoverTheme.E_INK_PIXEL -> RetroThemeDrawers.drawEInkPixel(canvas, state, hostLabel, timeText, isOnline)
        }
    }

    private fun cleanHostName(raw: String?): String {
        val name = raw?.trim().orEmpty()
        if (name.isEmpty()) return "Mac Studio"
        return name
            .replace("Prides-", "", ignoreCase = true)
            .replace('-', ' ')
            .trim()
            .ifEmpty { "Mac Studio" }
    }

    private enum class Brand { ANTIGRAVITY, CODEX, CLAUDE, TERMINAL }

    private fun parseBrand(raw: String): Brand {
        val low = raw.lowercase(Locale.ROOT)
        return when {
            "antigravity" in low || low == "agy" -> Brand.ANTIGRAVITY
            "codex" in low -> Brand.CODEX
            "claude" in low -> Brand.CLAUDE
            else -> Brand.TERMINAL
        }
    }

    private fun drawBrandIcon(
        canvas: Canvas,
        brand: Brand,
        x: Float,
        y: Float,
        size: Float,
        tint: Int,
        paint: Paint,
        path: Path,
        monochromeStyle: Boolean = false,
    ) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(size / 32f, size / 32f)
        paint.shader = null
        paint.maskFilter = null
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        when (brand) {
            Brand.ANTIGRAVITY -> {
                // Crisp swept-A + orbital four-point star
                path.rewind()
                path.moveTo(4f, 28f)
                path.lineTo(13.5f, 4.5f)
                path.quadTo(15f, 1.5f, 16.5f, 4.5f)
                path.lineTo(25.5f, 28f)
                paint.style = Paint.Style.STROKE
                paint.color = tint
                paint.strokeWidth = if (monochromeStyle) 3.4f else 3.8f
                canvas.drawPath(path, paint)

                path.rewind()
                path.moveTo(7.5f, 21f)
                path.quadTo(15f, 16.5f, 22.5f, 21f)
                paint.strokeWidth = 2.8f
                canvas.drawPath(path, paint)

                path.rewind()
                path.moveTo(26f, 1f)
                path.quadTo(26.8f, 6.0f, 31.5f, 6.8f)
                path.quadTo(26.8f, 7.6f, 26f, 12.6f)
                path.quadTo(25.2f, 7.6f, 20.5f, 6.8f)
                path.quadTo(25.2f, 6.0f, 26f, 1f)
                path.close()
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
            }

            Brand.CODEX -> {
                // Point-up hexagon with clean >_ terminal mark
                path.rewind()
                path.moveTo(16f, 2f)
                path.lineTo(28.5f, 9f)
                path.lineTo(28.5f, 23f)
                path.lineTo(16f, 30f)
                path.lineTo(3.5f, 23f)
                path.lineTo(3.5f, 9f)
                path.close()
                path.moveTo(10f, 12.2f)
                path.lineTo(14.5f, 16f)
                path.lineTo(10f, 19.8f)
                path.moveTo(17.2f, 19.8f)
                path.lineTo(22.2f, 19.8f)
                paint.style = Paint.Style.STROKE
                paint.color = tint
                paint.strokeWidth = 2.9f
                canvas.drawPath(path, paint)
            }

            Brand.CLAUDE -> {
                // Clean 8-ray Anthropic starburst
                paint.style = Paint.Style.STROKE
                paint.color = tint
                paint.strokeWidth = 2.9f
                canvas.save()
                canvas.rotate(11f, 16f, 16f)
                repeat(8) {
                    canvas.drawLine(16f, 2.5f, 16f, 11.2f, paint)
                    canvas.rotate(45f, 16f, 16f)
                }
                canvas.restore()
            }

            Brand.TERMINAL -> {
                path.rewind()
                path.addRoundRect(2.5f, 4.5f, 29.5f, 27.5f, 5f, 5f, Path.Direction.CW)
                path.moveTo(8f, 11.5f)
                path.lineTo(13f, 16f)
                path.lineTo(8f, 20.5f)
                path.moveTo(16.5f, 20.5f)
                path.lineTo(23f, 20.5f)
                paint.style = Paint.Style.STROKE
                paint.color = tint
                paint.strokeWidth = 2.7f
                canvas.drawPath(path, paint)
            }
        }
        canvas.restore()
    }

    internal fun drawRotateGlyph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        paint: Paint,
        path: Path,
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(size / 24f, size / 24f)
        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 2.1f
        paint.color = color
        // Small rotated phone/screen rectangle + curved corner arrow
        canvas.drawRoundRect(-5.5f, -3.5f, 5.5f, 7.5f, 2f, 2f, paint)
        path.rewind()
        path.addArc(-9.5f, -9.5f, 9.5f, 9.5f, -125f, 88f)
        path.moveTo(4.2f, -10.0f)
        path.lineTo(6.8f, -6.2f)
        path.lineTo(2.4f, -5.6f)
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    internal fun drawRefreshGlyph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        spinDeg: Float,
        paint: Paint,
        path: Path,
    ) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(spinDeg)
        canvas.scale(size / 24f, size / 24f)
        path.rewind()
        path.addArc(-8.5f, -8.5f, 8.5f, 8.5f, 18f, 305f)
        path.moveTo(7.5f, -9.5f)
        path.lineTo(7.8f, -4.0f)
        path.lineTo(2.4f, -4.4f)
        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 2.4f
        paint.color = color
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    internal fun buildRoundedSquarePath(
        path: Path,
        arcRect: RectF,
        cx: Float,
        cy: Float,
        half: Float,
        cornerRadius: Float,
    ): Path {
        val r = cornerRadius.coerceIn(4f, half - 1f)
        val left = cx - half
        val top = cy - half
        val right = cx + half
        val bottom = cy + half
        val d = r * 2f

        path.rewind()
        path.moveTo(cx, top)
        path.lineTo(right - r, top)
        arcRect.set(right - d, top, right, top + d)
        path.arcTo(arcRect, -90f, 90f, false)

        path.lineTo(right, bottom - r)
        arcRect.set(right - d, bottom - d, right, bottom)
        path.arcTo(arcRect, 0f, 90f, false)

        path.lineTo(left + r, bottom)
        arcRect.set(left, bottom - d, left + d, bottom)
        path.arcTo(arcRect, 90f, 90f, false)

        path.lineTo(left, top + r)
        arcRect.set(left, top, left + d, top + d)
        path.arcTo(arcRect, 180f, 90f, false)

        path.close()
        return path
    }

    internal fun drawEllipsized(
        canvas: Canvas,
        tp: TextPaint,
        value: String,
        x: Float,
        baseline: Float,
        maxWidth: Float,
        size: Float,
        color: Int,
        face: Typeface = medium,
        right: Boolean = false,
        tracking: Float = 0f,
    ): Float {
        tp.typeface = face
        tp.textSize = size
        tp.color = color
        tp.letterSpacing = tracking
        tp.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        val clean = value.replace('\n', ' ').trim()
        val vis = TextUtils.ellipsize(clean, tp, maxWidth.coerceAtLeast(10f), TextUtils.TruncateAt.END).toString()
        canvas.drawText(vis, x, baseline, tp)
        return tp.measureText(vis)
    }

    // =========================================================================
    // THEME B: Apple Watch Ultra / Deep Obsidian Frosted Bento Glass
    // =========================================================================
    private class AppleGlassDrawer(
        private val canvas: Canvas,
        private val state: RenderState,
        private val hostLabel: String,
        private val timeText: String,
        private val isOnline: Boolean,
    ) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            fontFeatureSettings = "'tnum'"
        }
        private val path = Path()
        private val segPath = Path()
        private val arcRect = RectF()
        private val glow = BlurMaskFilter(8f, BlurMaskFilter.Blur.OUTER)

        private val INK = 0xFFF5F7FB.toInt()
        private val SUB = 0xFF9AA5B8.toInt()
        private val CYAN = 0xFF60C5FF.toInt()
        private val MINT = 0xFF3EE0A0.toInt()
        private val VIOLET = 0xFF9B8CFF.toInt()
        private val AMBER = 0xFFF59E0B.toInt()
        private val RED = 0xFFEF4444.toInt()

        fun drawAll() {
            canvas.save()
            canvas.clipRect(0, 0, WIDTH, 638)
            drawTopBentoCard()
            drawQuotaBentoRow()
            drawSessionsBentoCard()
            canvas.restore()

            canvas.save()
            canvas.clipRect(0, 642, 366, HEIGHT)
            drawFooterPills()
            canvas.restore()
        }

        private fun drawGlassCard(left: Float, top: Float, right: Float, bottom: Float, radius: Float) {
            paint.maskFilter = null
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, top, 0f, bottom,
                0xFF171D2A.toInt(),
                0xFF0C1018.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.4f
            paint.shader = LinearGradient(
                0f, top, 0f, bottom,
                0x44C8DCFF.toInt(),
                0x14334155.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint)
            paint.shader = null
        }

        private fun drawTopBentoCard() {
            drawGlassCard(18f, 16f, 730f, 240f, 34f)

            val ramColor = when {
                state.animRamPct >= 92f -> RED
                state.animRamPct >= 85f -> AMBER
                else -> CYAN
            }
            val cx = 148f
            val cy = 128f
            drawSquircleGauge(cx, cy, 88f, 34f, state.animRamPct, ramColor, 14.5f)
            drawSquircleGauge(cx, cy, 65f, 23f, state.animCpuPct, MINT, 14.5f)
            drawSquircleGauge(cx, cy, 42f, 13f, state.animDiskPct, VIOLET, 14.5f)

            // Crisp pulse waveform in center
            path.rewind()
            path.moveTo(cx - 21f, cy + 1f)
            path.lineTo(cx - 12f, cy + 1f)
            path.lineTo(cx - 6f, cy - 13f)
            path.lineTo(cx + 3f, cy + 14f)
            path.lineTo(cx + 10f, cy - 5f)
            path.lineTo(cx + 14f, cy + 1f)
            path.lineTo(cx + 21f, cy + 1f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3.6f
            paint.color = INK
            canvas.drawPath(path, paint)

            // Right telemetry stack (faithful to Concept B)
            val snap = state.snapshot
            drawEllipsized(canvas, text, hostLabel, 294f, 84f, 412f, 46f, INK, bold)

            val ramLine = if (snap != null && snap.memTotalGb > 0.0) {
                String.format(Locale.US, "RAM  %.1f / %.0fG", snap.memUsedGb, snap.memTotalGb)
            } else {
                "RAM  -- / --G"
            }
            drawEllipsized(canvas, text, ramLine, 294f, 132f, 412f, 30f, ramColor, semibold)

            val cpuLine = if (snap != null) {
                String.format(Locale.US, "CPU  %d%%", state.animCpuPct.roundToInt())
            } else "CPU  --%"
            drawEllipsized(canvas, text, cpuLine, 294f, 174f, 412f, 30f, MINT, semibold)

            val diskLine = if (snap?.diskUsedPercent != null) {
                String.format(Locale.US, "DISK %d%%", state.animDiskPct.roundToInt())
            } else "DISK --%"
            drawEllipsized(canvas, text, diskLine, 294f, 216f, 412f, 30f, VIOLET, semibold)
        }

        private fun drawSquircleGauge(
            cx: Float,
            cy: Float,
            half: Float,
            radius: Float,
            pct: Float,
            color: Int,
            strokeW: Float,
        ) {
            val full = buildRoundedSquarePath(path, arcRect, cx, cy, half, radius)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeW
            paint.maskFilter = null
            paint.color = color
            paint.alpha = 40
            canvas.drawPath(full, paint)

            if (pct <= 0.2f) return
            val measure = PathMeasure(full, false)
            val len = measure.length
            val stop = (len * (pct.coerceIn(0f, 100f) / 100f))
            segPath.rewind()
            measure.getSegment(0f, stop, segPath, true)

            paint.alpha = 65
            paint.maskFilter = glow
            canvas.drawPath(segPath, paint)

            paint.maskFilter = null
            paint.alpha = 255
            canvas.drawPath(segPath, paint)
        }

        private fun drawQuotaBentoRow() {
            val top = 256f
            val bottom = 424f
            val cardW = 228f
            val gap = 14f
            val snap = state.snapshot

            val specs = listOf(
                Triple(18f, "antigravity", Brand.ANTIGRAVITY),
                Triple(18f + cardW + gap, "codex", Brand.CODEX),
                Triple(18f + (cardW + gap) * 2f, "claude", Brand.CLAUDE),
            )

            for ((x, id, brand) in specs) {
                val right = x + cardW
                val cx = x + cardW / 2f
                drawGlassCard(x, top, right, bottom, 28f)

                val q = snap?.quotaById(id)
                val iconColor = when (brand) {
                    Brand.ANTIGRAVITY -> INK
                    Brand.CODEX -> 0xFFD9F5FF.toInt()
                    Brand.CLAUDE -> 0xFFEDE9FE.toInt()
                    Brand.TERMINAL -> SUB
                }
                drawBrandIcon(canvas, brand, cx - 23f, top + 18f, 46f, iconColor, paint, path)

                val label = when (brand) {
                    Brand.ANTIGRAVITY -> "Antigravity"
                    Brand.CODEX -> "Codex"
                    Brand.CLAUDE -> "Claude"
                    Brand.TERMINAL -> "Rex"
                }
                text.typeface = semibold
                text.textSize = 24f
                text.color = INK
                text.textAlign = Paint.Align.CENTER
                canvas.drawText(label, cx, top + 102f, text)

                val remPct = if (id == "codex" && q?.remainingPercent != null) {
                    state.animCodexPct.toDouble()
                } else {
                    q?.remainingPercent
                }

                if (remPct != null) {
                    val pctText = "${remPct.roundToInt()}%"
                    drawEllipsized(canvas, text, pctText, x + 18f, top + 136f, 70f, 22f, INK, semibold)

                    val barL = x + 84f
                    val barR = right - 18f
                    val barT = top + 122f
                    val barB = top + 134f
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFF232C3C.toInt()
                    canvas.drawRoundRect(barL, barT, barR, barB, 6f, 6f, paint)
                    val fillW = (barR - barL) * (remPct.toFloat().coerceIn(0f, 100f) / 100f)
                    if (fillW > 2f) {
                        paint.color = CYAN
                        canvas.drawRoundRect(barL, barT, barL + fillW, barB, 6f, 6f, paint)
                    }

                    val sub = q?.subLabel.orEmpty().ifBlank { "left" }
                    text.typeface = medium
                    text.textSize = 19f
                    text.color = SUB
                    text.textAlign = Paint.Align.CENTER
                    canvas.drawText(sub, cx, top + 158f, text)
                } else {
                    val isActive = q?.status == "active" || (q?.activeCount ?: 0) > 0
                    val statusText = when {
                        isActive -> "ACTIVE"
                        q?.status == "running" -> "READY"
                        else -> "IDLE"
                    }
                    text.typeface = semibold
                    text.textSize = 22f
                    text.color = if (isActive) MINT else SUB
                    text.textAlign = Paint.Align.CENTER
                    text.letterSpacing = 0.06f
                    canvas.drawText(statusText, cx, top + 138f, text)
                    text.letterSpacing = 0f
                }
            }
        }

        private fun drawSessionsBentoCard() {
            val top = 440f
            val bottom = 632f
            drawGlassCard(18f, top, 730f, bottom, 28f)

            drawEllipsized(canvas, text, "SESSIONS", 42f, top + 38f, 200f, 20f, SUB, semibold, tracking = 0.08f)

            val sessions = state.snapshot?.sessions.orEmpty()
            if (sessions.isEmpty()) {
                drawEllipsized(
                    canvas, text,
                    if (state.snapshot == null) "Waiting for Mac daemon..." else "No active sessions",
                    42f, top + 106f, 640f, 24f, SUB, medium
                )
                return
            }

            val rowHeight = 47f
            for (i in 0 until minOf(3, sessions.size)) {
                val s = sessions[i]
                val rowCenterY = top + 72f + i * rowHeight

                if (i > 0) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1f
                    paint.color = 0x2294A3B8.toInt()
                    val divY = rowCenterY - rowHeight / 2f
                    canvas.drawLine(42f, divY, 706f, divY, paint)
                }

                val brand = parseBrand(s.icon.ifBlank { s.agent })
                drawBrandIcon(canvas, brand, 42f, rowCenterY - 13f, 26f, 0xFFDCE4F2.toInt(), paint, path)

                val dotColor = when (s.status.lowercase(Locale.ROOT)) {
                    "running", "active" -> MINT
                    "waiting" -> AMBER
                    "error" -> RED
                    else -> 0xFF64748B.toInt()
                }
                val isLive = s.status.equals("running", true) || s.status.equals("active", true)
                drawPulseDot(94f, rowCenterY, dotColor, if (isLive) state.pulseAlpha else 1f)

                drawEllipsized(canvas, text, s.title, 118f, rowCenterY + 9f, 455f, 24f, INK, semibold)
                val metric = s.metric.ifBlank { s.status }
                drawEllipsized(canvas, text, metric, 704f, rowCenterY + 8f, 125f, 22f, SUB, medium, right = true)
            }
        }

        private fun drawFooterPills() {
            // Left: Sync pill (tap to refresh)
            drawGlassCard(HIT_SYNC_PILL.left, HIT_SYNC_PILL.top, HIT_SYNC_PILL.right, HIT_SYNC_PILL.bottom, 29f)
            val cy = HIT_SYNC_PILL.centerY()
            drawPulseDot(40f, cy, if (isOnline) MINT else RED, if (isOnline) state.pulseAlpha else 1f)
            drawEllipsized(canvas, text, timeText, 56f, cy + 8f, 78f, 23f, INK, medium)
            drawRefreshGlyph(canvas, 158f, cy, 22f, INK, state.refreshSpinDeg, paint, path)

            // Right of sync pill (strictly left of camera x=379): Auto-hiding Theme + Rotate pills
            if (state.themeButtonAlpha > 0.02f) {
                val layer = canvas.saveLayerAlpha(
                    HIT_THEME_PILL.left - 4f,
                    HIT_THEME_PILL.top - 4f,
                    HIT_ROTATE_PILL.right + 4f,
                    HIT_ROTATE_PILL.bottom + 4f,
                    (state.themeButtonAlpha * 255f).roundToInt().coerceIn(0, 255)
                )
                drawGlassCard(HIT_THEME_PILL.left, HIT_THEME_PILL.top, HIT_THEME_PILL.right, HIT_THEME_PILL.bottom, 29f)
                text.typeface = semibold
                text.textSize = 16f
                text.color = CYAN
                text.textAlign = Paint.Align.CENTER
                text.letterSpacing = 0.04f
                canvas.drawText("B · GLASS", HIT_THEME_PILL.centerX(), cy + 6f, text)
                text.letterSpacing = 0f

                drawGlassCard(HIT_ROTATE_PILL.left, HIT_ROTATE_PILL.top, HIT_ROTATE_PILL.right, HIT_ROTATE_PILL.bottom, 26f)
                drawRotateGlyph(canvas, HIT_ROTATE_PILL.centerX(), cy, 22f, INK, paint, path)
                canvas.restoreToCount(layer)
            }
        }

        private fun drawPulseDot(cx: Float, cy: Float, color: Int, pulse: Float) {
            paint.style = Paint.Style.FILL
            paint.color = color
            paint.alpha = (46 * pulse).roundToInt().coerceIn(15, 70)
            canvas.drawCircle(cx, cy, 11f, paint)
            paint.alpha = (255 * pulse).roundToInt().coerceIn(160, 255)
            canvas.drawCircle(cx, cy, 6f, paint)
            paint.alpha = 255
        }
    }

    // =========================================================================
    // THEME C: Nothing OS / Swiss Dot-Matrix Monochrome Minimal
    // =========================================================================
    private class NothingDotDrawer(
        private val canvas: Canvas,
        private val state: RenderState,
        private val hostLabel: String,
        private val timeText: String,
        private val isOnline: Boolean,
    ) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            fontFeatureSettings = "'tnum'"
        }
        private val path = Path()
        private val arcRect = RectF()

        private val CHALK = 0xFFF4F4F5.toInt()
        private val ZINC_BG = 0xFF131519.toInt()
        private val HAIRLINE = 0xFF2B303A.toInt()
        private val DIM_DOT = 0xFF23262E.toInt()
        private val MUTED = 0xFF8B929E.toInt()
        private val RED = 0xFFFF2B2B.toInt()

        fun drawAll() {
            canvas.save()
            canvas.clipRect(0, 0, WIDTH, 638)
            drawTopDotSection()
            drawMiddleSwissStrip()
            drawSessionsSection()
            canvas.restore()

            canvas.save()
            canvas.clipRect(0, 642, 366, HEIGHT)
            drawFooterPills()
            canvas.restore()
        }

        private fun drawTopDotSection() {
            val cx = 148f
            val cy = 132f
            drawDotSquircle(cx, cy, 102f, 38f, 48, state.animRamPct, CHALK, 5.4f)
            drawDotSquircle(cx, cy, 75f, 26f, 36, state.animCpuPct, RED, 5.2f)
            drawDotSquircle(cx, cy, 48f, 15f, 24, state.animDiskPct, 0xFF9CA3AF.toInt(), 4.8f)

            // Right: Authentic Dot-Matrix MAC STUDIO + values
            paint.style = Paint.Style.FILL
            paint.color = CHALK
            val hostShort = hostLabel.take(11)
            DotMatrixText.draw(canvas, hostShort, 304f, 24f, pitch = 6.2f, dotRadius = 2.4f, paint = paint, charGap = 9.0f)

            val snap = state.snapshot
            val ramVal = if (snap != null && snap.memTotalGb > 0.0) {
                String.format(Locale.US, "%.1f/%.0fG", snap.memUsedGb, snap.memTotalGb)
            } else "--/--G"
            val cpuVal = if (snap != null) "${state.animCpuPct.roundToInt()}%" else "--%"
            val diskVal = if (snap?.diskUsedPercent != null) "${state.animDiskPct.roundToInt()}%" else "--%"

            drawMetricRow("RAM", ramVal, 104f)
            drawMetricRow("CPU", cpuVal, 156f)
            drawMetricRow("DISK", diskVal, 208f)
        }

        private fun drawMetricRow(label: String, value: String, topY: Float) {
            drawEllipsized(canvas, text, label, 304f, topY + 26f, 120f, 28f, CHALK, bold, tracking = 0.04f)
            paint.style = Paint.Style.FILL
            paint.color = CHALK
            DotMatrixText.draw(
                canvas, value, 720f, topY,
                pitch = 4.6f, dotRadius = 1.95f, paint = paint,
                alignRight = true, charGap = 6.5f
            )
        }

        private fun drawDotSquircle(
            cx: Float,
            cy: Float,
            half: Float,
            radius: Float,
            dotCount: Int,
            pct: Float,
            activeColor: Int,
            dotRadius: Float,
        ) {
            val full = buildRoundedSquarePath(path, arcRect, cx, cy, half, radius)
            val pm = PathMeasure(full, false)
            val totalLen = pm.length
            val litCount = ((pct.coerceIn(0f, 100f) / 100f) * dotCount).roundToInt()
            val pos = FloatArray(2)

            paint.style = Paint.Style.FILL
            for (i in 0 until dotCount) {
                val dist = (i.toFloat() / dotCount.toFloat()) * totalLen
                pm.getPosTan(dist, pos, null)
                paint.color = if (i < litCount) activeColor else DIM_DOT
                canvas.drawCircle(pos[0], pos[1], dotRadius, paint)
            }
        }

        private fun drawMiddleSwissStrip() {
            val top = 266f
            val bottom = 396f
            paint.style = Paint.Style.FILL
            paint.color = ZINC_BG
            canvas.drawRect(0f, top, WIDTH.toFloat(), bottom, paint)

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.2f
            paint.color = HAIRLINE
            canvas.drawLine(0f, top, WIDTH.toFloat(), top, paint)
            canvas.drawLine(0f, bottom, WIDTH.toFloat(), bottom, paint)
            val colW = WIDTH / 3f
            canvas.drawLine(colW, top, colW, bottom, paint)
            canvas.drawLine(colW * 2f, top, colW * 2f, bottom, paint)

            val snap = state.snapshot
            val cells = listOf(
                Triple(0f, "antigravity", Brand.ANTIGRAVITY),
                Triple(colW, "codex", Brand.CODEX),
                Triple(colW * 2f, "claude", Brand.CLAUDE),
            )

            for ((x, id, brand) in cells) {
                val q = snap?.quotaById(id)
                val label = when (brand) {
                    Brand.ANTIGRAVITY -> "Antigravity"
                    Brand.CODEX -> "Codex"
                    Brand.CLAUDE -> "Claude"
                    Brand.TERMINAL -> "Rex"
                }

                val remPct = if (id == "codex" && q?.remainingPercent != null) {
                    state.animCodexPct.toDouble()
                } else {
                    q?.remainingPercent
                }

                drawBrandIcon(canvas, brand, x + 18f, top + 28f, 44f, CHALK, paint, path, monochromeStyle = true)
                drawEllipsized(canvas, text, label, x + 74f, top + 52f, colW - 84f, 23f, CHALK, bold)

                if (remPct != null) {
                    drawEllipsized(canvas, text, "${remPct.roundToInt()}%", x + 74f, top + 82f, 80f, 22f, MUTED, medium)

                    // Signature red dot-matrix progress bar + balance
                    val dotTotal = 12
                    val lit = ((remPct / 100.0) * dotTotal).roundToInt().coerceIn(0, dotTotal)
                    paint.style = Paint.Style.FILL
                    for (d in 0 until dotTotal) {
                        paint.color = if (d < lit) RED else 0xFF3A3F4B.toInt()
                        canvas.drawCircle(x + 24f + d * 12.5f, top + 109f, 4.0f, paint)
                    }
                    val sub = q?.subLabel.orEmpty().substringAfter("·").trim().ifBlank { q?.subLabel.orEmpty() }
                    if (sub.isNotBlank()) {
                        drawEllipsized(canvas, text, sub, x + colW - 14f, top + 115f, 68f, 19f, CHALK, medium, right = true)
                    }
                } else {
                    val isActive = q?.status == "active" || (q?.activeCount ?: 0) > 0
                    val tag = if (isActive) "RUN" else "IDLE"
                    drawEllipsized(canvas, text, tag, x + 74f, top + 82f, 90f, 21f, if (isActive) CHALK else MUTED, medium, tracking = 0.08f)
                }
            }
        }

        private fun drawSessionsSection() {
            val headerY = 434f
            drawEllipsized(canvas, text, "SESSIONS", 24f, headerY, 220f, 19f, CHALK, bold, tracking = 0.22f)

            val sessions = state.snapshot?.sessions.orEmpty()
            if (sessions.isEmpty()) {
                drawEllipsized(canvas, text, "NO ACTIVE SESSIONS", 24f, 502f, 600f, 22f, MUTED, mono)
                return
            }

            val rowH = 58f
            for (i in 0 until minOf(3, sessions.size)) {
                val s = sessions[i]
                val rowCenterY = 480f + i * rowH

                if (i > 0) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1f
                    paint.color = HAIRLINE
                    val divY = rowCenterY - rowH / 2f
                    canvas.drawLine(24f, divY, 724f, divY, paint)
                }

                val brand = parseBrand(s.icon.ifBlank { s.agent })
                drawBrandIcon(canvas, brand, 26f, rowCenterY - 14f, 28f, CHALK, paint, path, monochromeStyle = true)

                drawEllipsized(canvas, text, s.title, 76f, rowCenterY + 9f, 468f, 25f, CHALK, semibold)

                val isLive = s.status.equals("running", true) || s.status.equals("active", true)
                val dotColor = if (isLive) RED else CHALK
                paint.style = Paint.Style.FILL
                paint.color = dotColor
                paint.alpha = if (isLive) (255 * state.pulseAlpha).roundToInt().coerceIn(155, 255) else 220
                canvas.drawCircle(576f, rowCenterY, 6.2f, paint)
                paint.alpha = 255

                val metric = s.metric.ifBlank { s.status }
                drawEllipsized(canvas, text, metric, 724f, rowCenterY + 8f, 128f, 22f, CHALK, mono, right = true)
            }
        }

        private fun drawFooterPills() {
            // Left: Dark zinc pill with dot-matrix HH:mm and refresh glyph
            paint.style = Paint.Style.FILL
            paint.color = 0xFF171A20.toInt()
            canvas.drawRoundRect(HIT_SYNC_PILL, 22f, 22f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.2f
            paint.color = HAIRLINE
            canvas.drawRoundRect(HIT_SYNC_PILL, 22f, 22f, paint)

            val cy = HIT_SYNC_PILL.centerY()
            paint.style = Paint.Style.FILL
            paint.color = if (isOnline) CHALK else RED
            paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(160, 255)
            canvas.drawCircle(38f, cy, 5.2f, paint)
            paint.alpha = 255

            paint.color = CHALK
            DotMatrixText.draw(canvas, timeText, 54f, cy - 10f, pitch = 3.0f, dotRadius = 1.3f, paint = paint, charGap = 3.8f)
            drawRefreshGlyph(canvas, 160f, cy, 20f, CHALK, state.refreshSpinDeg, paint, path)

            // Right of sync pill: Auto-hiding Theme + Rotate pills
            if (state.themeButtonAlpha > 0.02f) {
                val layer = canvas.saveLayerAlpha(
                    HIT_THEME_PILL.left - 4f,
                    HIT_THEME_PILL.top - 4f,
                    HIT_ROTATE_PILL.right + 4f,
                    HIT_ROTATE_PILL.bottom + 4f,
                    (state.themeButtonAlpha * 255f).roundToInt().coerceIn(0, 255)
                )
                paint.style = Paint.Style.FILL
                paint.color = 0xFF171A20.toInt()
                canvas.drawRoundRect(HIT_THEME_PILL, 22f, 22f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.2f
                paint.color = HAIRLINE
                canvas.drawRoundRect(HIT_THEME_PILL, 22f, 22f, paint)

                text.typeface = bold
                text.textSize = 16f
                text.color = RED
                text.textAlign = Paint.Align.CENTER
                text.letterSpacing = 0.06f
                canvas.drawText("C · DOT", HIT_THEME_PILL.centerX(), cy + 6f, text)
                text.letterSpacing = 0f

                paint.style = Paint.Style.FILL
                paint.color = 0xFF171A20.toInt()
                canvas.drawRoundRect(HIT_ROTATE_PILL, 22f, 22f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.2f
                paint.color = HAIRLINE
                canvas.drawRoundRect(HIT_ROTATE_PILL, 22f, 22f, paint)
                drawRotateGlyph(canvas, HIT_ROTATE_PILL.centerX(), cy, 21f, CHALK, paint, path)
                canvas.restoreToCount(layer)
            }
        }
    }
}
