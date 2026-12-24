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
        val hosts: List<HostState> = emptyList(),
        val activeHostId: String = "",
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
        theme: CoverTheme = CoverTheme.NOTHING_DOT,
        rotationDegrees: Int = 0,
        hosts: List<HostState> = emptyList(),
        activeHostId: String = "",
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
            hosts = hosts,
            activeHostId = activeHostId,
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
        val activeHost = state.hosts.firstOrNull { it.config.id == state.activeHostId }
        val hostLabel = activeHost?.shortName ?: cleanHostName(state.snapshot?.hostName)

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

        private val multi: Boolean get() = state.hosts.size >= 2

        fun drawAll() {
            canvas.save()
            canvas.clipRect(0, 0, WIDTH, 638)
            if (multi) {
                FleetTopBar.draw(canvas, state, paint, text)
            }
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
            val cardTop = if (multi) 88f else 16f
            val cardBot = if (multi) 274f else 240f
            drawGlassCard(18f, cardTop, 730f, cardBot, if (multi) 28f else 34f)

            val ramColor = when {
                state.animRamPct >= 92f -> RED
                state.animRamPct >= 85f -> AMBER
                else -> CYAN
            }
            val cx = if (multi) 136f else 148f
            val cy = (cardTop + cardBot) / 2f
            val scale = if (multi) 0.82f else 1f
            val sw = if (multi) 12.2f else 14.5f
            drawSquircleGauge(cx, cy, 88f * scale, 34f * scale, state.animRamPct, ramColor, sw)
            drawSquircleGauge(cx, cy, 65f * scale, 23f * scale, state.animCpuPct, MINT, sw)
            drawSquircleGauge(cx, cy, 42f * scale, 13f * scale, state.animDiskPct, VIOLET, sw)

            // Crisp pulse waveform in center
            path.rewind()
            path.moveTo(cx - 21f * scale, cy + 1f)
            path.lineTo(cx - 12f * scale, cy + 1f)
            path.lineTo(cx - 6f * scale, cy - 13f * scale)
            path.lineTo(cx + 3f * scale, cy + 14f * scale)
            path.lineTo(cx + 10f * scale, cy - 5f * scale)
            path.lineTo(cx + 14f * scale, cy + 1f)
            path.lineTo(cx + 21f * scale, cy + 1f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (multi) 3.0f else 3.6f
            paint.color = INK
            canvas.drawPath(path, paint)

            // Right telemetry stack (faithful to Concept B)
            val snap = state.snapshot
            val tx = if (multi) 268f else 294f
            val tw = if (multi) 440f else 412f
            val titleY = if (multi) 138f else 84f
            val titleSize = if (multi) 38f else 46f
            val rowSize = if (multi) 26f else 30f
            val rowGap = if (multi) 36f else 42f
            val row1Y = if (multi) 180f else 132f

            drawEllipsized(canvas, text, hostLabel, tx, titleY, tw, titleSize, INK, bold)

            val ramLine = if (snap != null && snap.memTotalGb > 0.0) {
                String.format(Locale.US, "RAM  %.1f / %.0fG", snap.memUsedGb, snap.memTotalGb)
            } else {
                "RAM  -- / --G"
            }
            drawEllipsized(canvas, text, ramLine, tx, row1Y, tw, rowSize, ramColor, semibold)

            val cpuLine = if (snap != null) {
                String.format(Locale.US, "CPU  %d%%", state.animCpuPct.roundToInt())
            } else "CPU  --%"
            drawEllipsized(canvas, text, cpuLine, tx, row1Y + rowGap, tw, rowSize, MINT, semibold)

            val diskLine = if (snap?.diskUsedPercent != null) {
                String.format(Locale.US, "DISK %d%%", state.animDiskPct.roundToInt())
            } else "DISK --%"
            drawEllipsized(canvas, text, diskLine, tx, row1Y + rowGap * 2f, tw, rowSize, VIOLET, semibold)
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
            val top = if (multi) 286f else 256f
            val bottom = if (multi) 422f else 424f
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
                drawGlassCard(x, top, right, bottom, if (multi) 24f else 28f)

                val q = snap?.quotaById(id)
                val iconColor = when (brand) {
                    Brand.ANTIGRAVITY -> INK
                    Brand.CODEX -> 0xFFD9F5FF.toInt()
                    Brand.CLAUDE -> 0xFFEDE9FE.toInt()
                    Brand.TERMINAL -> SUB
                }
                val iconSize = if (multi) 36f else 46f
                drawBrandIcon(canvas, brand, cx - iconSize / 2f, top + (if (multi) 12f else 18f), iconSize, iconColor, paint, path)

                val label = when (brand) {
                    Brand.ANTIGRAVITY -> "Antigravity"
                    Brand.CODEX -> "Codex"
                    Brand.CLAUDE -> "Claude"
                    Brand.TERMINAL -> "Rex"
                }
                text.typeface = semibold
                text.textSize = if (multi) 21f else 24f
                text.color = INK
                text.textAlign = Paint.Align.CENTER
                canvas.drawText(label, cx, top + (if (multi) 76f else 102f), text)

                val remPct = if (id == "codex" && q?.remainingPercent != null) {
                    state.animCodexPct.toDouble()
                } else {
                    q?.remainingPercent
                }

                if (remPct != null) {
                    val primaryText = q?.primaryQuotaText(if (id == "codex") remPct else null).orEmpty()
                        .ifBlank { "周 ${remPct.roundToInt()}%" }
                    val barBaseline = top + (if (multi) 102f else 132f)
                    drawEllipsized(canvas, text, primaryText, x + 14f, barBaseline, 86f, if (multi) 17.5f else 20f, INK, semibold)

                    val barL = x + 98f
                    val barR = right - 14f
                    val barT = barBaseline - 12f
                    val barB = barBaseline - 2f
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFF232C3C.toInt()
                    canvas.drawRoundRect(barL, barT, barR, barB, 5f, 5f, paint)
                    val fillW = (barR - barL) * (remPct.toFloat().coerceIn(0f, 100f) / 100f)
                    if (fillW > 2f) {
                        paint.color = when {
                            remPct <= 20.0 -> RED
                            remPct <= 40.0 -> AMBER
                            else -> CYAN
                        }
                        canvas.drawRoundRect(barL, barT, barL + fillW, barB, 5f, 5f, paint)
                    }

                    val secondary = q?.secondaryQuotaText().orEmpty()
                    val rst = q?.weeklyReset?.ifBlank { q.resetLabel }.orEmpty()
                    val bottomLine = listOf(secondary, rst).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                        .ifBlank { q?.subLabel.orEmpty().ifBlank { "left" } }
                    text.typeface = medium
                    text.textSize = if (multi) 15.5f else 17.5f
                    text.color = SUB
                    text.textAlign = Paint.Align.CENTER
                    val clipped = TextUtils.ellipsize(bottomLine, text, cardW - 22f, TextUtils.TruncateAt.END).toString()
                    canvas.drawText(clipped, cx, top + (if (multi) 124f else 156f), text)
                } else {
                    val isActive = q?.status == "active" || (q?.activeCount ?: 0) > 0
                    val statusText = when {
                        isActive -> "ACTIVE"
                        q?.status == "running" -> "READY"
                        else -> "IDLE"
                    }
                    text.typeface = semibold
                    text.textSize = if (multi) 20f else 22f
                    text.color = if (isActive) MINT else SUB
                    text.textAlign = Paint.Align.CENTER
                    text.letterSpacing = 0.06f
                    canvas.drawText(statusText, cx, top + (if (multi) 110f else 138f), text)
                    text.letterSpacing = 0f
                }
            }
        }

        private fun drawSessionsBentoCard() {
            val top = if (multi) 434f else 440f
            val bottom = 634f
            drawGlassCard(18f, top, 730f, bottom, if (multi) 24f else 28f)

            drawEllipsized(canvas, text, "SESSIONS", 42f, top + 34f, 200f, 19f, SUB, semibold, tracking = 0.08f)

            val sessions = state.snapshot?.sessions.orEmpty()
            if (sessions.isEmpty()) {
                drawEllipsized(
                    canvas, text,
                    if (state.snapshot == null) "Waiting for daemon..." else "No active sessions",
                    42f, top + 104f, 640f, 24f, SUB, medium
                )
                return
            }

            val rowHeight = if (multi) 46f else 47f
            for (i in 0 until minOf(3, sessions.size)) {
                val s = sessions[i]
                val rowCenterY = top + (if (multi) 68f else 72f) + i * rowHeight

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

        private val multi: Boolean get() = state.hosts.size >= 2

        fun drawAll() {
            canvas.save()
            canvas.clipRect(0, 0, WIDTH, 638)
            if (multi) {
                FleetTopBar.draw(canvas, state, paint, text)
            }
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
            val cx = if (multi) 132f else 148f
            val cy = if (multi) 182f else 132f
            if (multi) {
                drawDotSquircle(cx, cy, 82f, 30f, 44, state.animRamPct, CHALK, 4.4f)
                drawDotSquircle(cx, cy, 60f, 21f, 34, state.animCpuPct, RED, 4.2f)
                drawDotSquircle(cx, cy, 38f, 12f, 22, state.animDiskPct, 0xFF9CA3AF.toInt(), 3.9f)
            } else {
                drawDotSquircle(cx, cy, 102f, 38f, 48, state.animRamPct, CHALK, 5.4f)
                drawDotSquircle(cx, cy, 75f, 26f, 36, state.animCpuPct, RED, 5.2f)
                drawDotSquircle(cx, cy, 48f, 15f, 24, state.animDiskPct, 0xFF9CA3AF.toInt(), 4.8f)
            }

            // Right: Authentic Dot-Matrix host title + values
            paint.style = Paint.Style.FILL
            paint.color = CHALK
            val hostShort = hostLabel.take(11)
            val tx = if (multi) 268f else 304f
            if (multi) {
                DotMatrixText.draw(canvas, hostShort, tx, 98f, pitch = 5.4f, dotRadius = 2.15f, paint = paint, charGap = 7.6f)
            } else {
                DotMatrixText.draw(canvas, hostShort, tx, 24f, pitch = 6.2f, dotRadius = 2.4f, paint = paint, charGap = 9.0f)
            }

            val snap = state.snapshot
            val ramVal = if (snap != null && snap.memTotalGb > 0.0) {
                String.format(Locale.US, "%.1f/%.0fG", snap.memUsedGb, snap.memTotalGb)
            } else "--/--G"
            val cpuVal = if (snap != null) "${state.animCpuPct.roundToInt()}%" else "--%"
            val diskVal = if (snap?.diskUsedPercent != null) "${state.animDiskPct.roundToInt()}%" else "--%"

            if (multi) {
                drawMetricRow("RAM", ramVal, 156f, tx, 4.0f, 1.7f, 5.4f, 24f)
                drawMetricRow("CPU", cpuVal, 196f, tx, 4.0f, 1.7f, 5.4f, 24f)
                drawMetricRow("DISK", diskVal, 236f, tx, 4.0f, 1.7f, 5.4f, 24f)
            } else {
                drawMetricRow("RAM", ramVal, 104f, tx, 4.6f, 1.95f, 6.5f, 28f)
                drawMetricRow("CPU", cpuVal, 156f, tx, 4.6f, 1.95f, 6.5f, 28f)
                drawMetricRow("DISK", diskVal, 208f, tx, 4.6f, 1.95f, 6.5f, 28f)
            }
        }

        private fun drawMetricRow(
            label: String,
            value: String,
            topY: Float,
            tx: Float,
            pitch: Float,
            dotR: Float,
            charGap: Float,
            labelSize: Float,
        ) {
            drawEllipsized(canvas, text, label, tx, topY + labelSize * 0.92f, 120f, labelSize, CHALK, bold, tracking = 0.04f)
            paint.style = Paint.Style.FILL
            paint.color = CHALK
            DotMatrixText.draw(
                canvas, value, 720f, topY,
                pitch = pitch, dotRadius = dotR, paint = paint,
                alignRight = true, charGap = charGap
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
            val top = if (multi) 284f else 266f
            val bottom = if (multi) 402f else 396f
            val left = if (multi) 16f else 0f
            val right = if (multi) 732f else WIDTH.toFloat()
            val stripW = right - left
            val colW = stripW / 3f

            paint.style = Paint.Style.FILL
            paint.color = ZINC_BG
            if (multi) {
                canvas.drawRoundRect(left, top, right, bottom, 18f, 18f, paint)
            } else {
                canvas.drawRect(left, top, right, bottom, paint)
            }

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.2f
            paint.color = HAIRLINE
            if (multi) {
                canvas.drawRoundRect(left, top, right, bottom, 18f, 18f, paint)
            } else {
                canvas.drawLine(left, top, right, top, paint)
                canvas.drawLine(left, bottom, right, bottom, paint)
            }
            canvas.drawLine(left + colW, top, left + colW, bottom, paint)
            canvas.drawLine(left + colW * 2f, top, left + colW * 2f, bottom, paint)

            val snap = state.snapshot
            val cells = listOf(
                Triple(left, "antigravity", Brand.ANTIGRAVITY),
                Triple(left + colW, "codex", Brand.CODEX),
                Triple(left + colW * 2f, "claude", Brand.CLAUDE),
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

                drawBrandIcon(canvas, brand, x + 14f, top + (if (multi) 20f else 24f), 38f, CHALK, paint, path, monochromeStyle = true)
                drawEllipsized(canvas, text, label, x + 60f, top + (if (multi) 44f else 48f), colW - 70f, 21f, CHALK, bold)

                if (remPct != null) {
                    val primaryText = q?.primaryQuotaText(if (id == "codex") remPct else null).orEmpty()
                        .ifBlank { "周 ${remPct.roundToInt()}%" }
                    val secondaryText = q?.secondaryQuotaText().orEmpty()
                    val row2Y = top + (if (multi) 73f else 80f)
                    drawEllipsized(canvas, text, primaryText, x + 60f, row2Y, 84f, 18.5f, CHALK, semibold)
                    if (secondaryText.isNotBlank()) {
                        drawEllipsized(canvas, text, secondaryText, x + colW - 10f, row2Y, 92f, 16.5f, MUTED, medium, right = true)
                    }

                    // Signature red dot-matrix progress bar (Weekly %) + reset countdown
                    val dotTotal = 12
                    val lit = ((remPct / 100.0) * dotTotal).roundToInt().coerceIn(0, dotTotal)
                    val dotY = top + (if (multi) 98f else 108f)
                    paint.style = Paint.Style.FILL
                    for (d in 0 until dotTotal) {
                        paint.color = if (d < lit) RED else 0xFF3A3F4B.toInt()
                        canvas.drawCircle(x + 20f + d * 11.8f, dotY, 3.6f, paint)
                    }
                    val rst = q?.weeklyReset?.ifBlank { q.resetLabel }.orEmpty()
                    if (rst.isNotBlank()) {
                        drawEllipsized(canvas, text, rst, x + colW - 10f, dotY + 5.5f, 64f, 15.5f, MUTED, medium, right = true)
                    }
                } else {
                    val isActive = q?.status == "active" || (q?.activeCount ?: 0) > 0
                    val tag = if (isActive) "RUN" else "IDLE"
                    drawEllipsized(canvas, text, tag, x + 60f, top + (if (multi) 73f else 80f), 90f, 19f, if (isActive) CHALK else MUTED, medium, tracking = 0.08f)
                }
            }
        }

        private fun drawSessionsSection() {
            val headerY = if (multi) 432f else 434f
            drawEllipsized(canvas, text, "SESSIONS", 24f, headerY, 220f, 19f, CHALK, bold, tracking = 0.22f)

            val sessions = state.snapshot?.sessions.orEmpty()
            if (sessions.isEmpty()) {
                drawEllipsized(canvas, text, "NO ACTIVE SESSIONS", 24f, 502f, 600f, 22f, MUTED, mono)
                return
            }

            val rowH = if (multi) 54f else 58f
            val firstRowY = if (multi) 474f else 480f
            for (i in 0 until minOf(3, sessions.size)) {
                val s = sessions[i]
                val rowCenterY = firstRowY + i * rowH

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
