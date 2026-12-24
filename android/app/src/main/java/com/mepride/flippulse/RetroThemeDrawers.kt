package com.mepride.flippulse

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Pixel-faithful Canvas renderers for:
 *  - Theme F: 1983 Retro Phosphor-Green CRT / VFD Terminal (concept_f_crt_terminal.png)
 *  - Theme G: Playdate / Kindle 1-Bit Pixel E-Ink Paper Monitor (concept_g_eink_pixel.png)
 *
 * Both strictly protect the Galaxy Z Flip 6 bottom-right dual-camera cutout Rect(379, 654, 748, 720).
 */
internal object RetroThemeDrawers {

    private val monoBold = Typeface.create(Typeface.MONOSPACE, 700, false)
    private val monoMed = Typeface.create(Typeface.MONOSPACE, 500, false)

    // Lazily cached 4x4 1-bit Bayer halftone dither shader for Theme G (E-Ink)
    private val ditherShader: BitmapShader by lazy {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val ink = 0xFF141414.toInt()
        val paper = 0xFFEBE8DF.toInt()
        val mid = 0xFF9A968D.toInt()
        // Crisp 1-bit checkerboard halftone
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                val c = when {
                    (x + y) % 2 == 0 -> ink
                    (x % 2 == 0 && y % 2 == 1) -> mid
                    else -> paper
                }
                bmp.setPixel(x, y, c)
            }
        }
        BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    // Crisp 1-bit pixel-art bitmap patterns (drawn as sharp pixel rects)
    private val PIXEL_MAC_STUDIO = arrayOf(
        "....XXXXXXXXXXXX....",
        "..XX............XX..",
        ".X.X.X.X.X.X.X.X.XX.",
        ".XXXXXXXXXXXXXXXXXX.",
        "X..................X",
        "X..................X",
        "X..................X",
        "X............X.....X",
        "X..................X",
        "X..................X",
        ".XXXXXXXXXXXXXXXXXX.",
        "..XXX..........XXX..",
    )

    private val PIXEL_ANTIGRAVITY = arrayOf(
        ".......XX.......",
        "......XXXX......",
        ".....XX..XX.....",
        "..X..XX..XX..X..",
        ".XXX.XXXXXX.XXX.",
        "..X.XX....XX.X..",
        "....XX....XX....",
        "...XXX....XXX...",
    )

    private val PIXEL_CODEX_TERM = arrayOf(
        ".XXXXXXXXXXXXXX.",
        "X..X..X........X",
        "XXXXXXXXXXXXXXXX",
        "X..............X",
        "X..XX..........X",
        "X....XX........X",
        "X..XX...XXXX...X",
        "X..............X",
        ".XXXXXXXXXXXXXX.",
    )

    private val PIXEL_CLAUDE_SUN = arrayOf(
        "......XX......",
        "..X...XX...X..",
        "...XX.XX.XX...",
        "....XXXXXX....",
        "XXXXXXXXXXXXXX",
        "....XXXXXX....",
        "...XX.XX.XX...",
        "..X...XX...X..",
        "......XX......",
    )

    private fun drawPixelSprite(
        canvas: Canvas,
        pattern: Array<String>,
        cx: Float,
        cy: Float,
        pixelSize: Float,
        color: Int,
        paint: Paint,
    ) {
        val rows = pattern.size
        val cols = pattern[0].length
        val startX = cx - (cols * pixelSize) / 2f
        val startY = cy - (rows * pixelSize) / 2f
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.maskFilter = null
        paint.color = color
        for (r in 0 until rows) {
            val row = pattern[r]
            for (c in 0 until cols) {
                if (row[c] == 'X') {
                    val x = startX + c * pixelSize
                    val y = startY + r * pixelSize
                    canvas.drawRect(x, y, x + pixelSize, y + pixelSize, paint)
                }
            }
        }
    }

    // =========================================================================
    // THEME F: 1983 Retro Phosphor-Green CRT / VFD Hardware Terminal
    // =========================================================================
    fun drawCrtTerminal(
        canvas: Canvas,
        state: CoverCanvasRenderer.RenderState,
        hostLabel: String,
        timeText: String,
        isOnline: Boolean,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            fontFeatureSettings = "'tnum'"
        }
        val path = Path()
        val arcRect = RectF()

        val BG = 0xFF020603.toInt()
        val PHOSPHOR = 0xFF39FF7A.toInt()
        val CYAN_PHOSPHOR = 0xFF42F5B3.toInt()
        val BORDER = 0xFF28D663.toInt()
        val DIM_SEG = 0xFF0C2E17.toInt()
        val MUTED = 0xFF1E8E45.toInt()
        val SCANLINE = 0x1A39FF7A

        paint.style = Paint.Style.FILL
        paint.color = BG
        canvas.drawRect(0f, 0f, CoverCanvasRenderer.WIDTH.toFloat(), CoverCanvasRenderer.HEIGHT.toFloat(), paint)

        // Subtle CRT scanlines (strictly clipped outside camera cutout Rect(379,654,748,720))
        paint.style = Paint.Style.FILL
        paint.color = SCANLINE
        var sy = 2f
        while (sy < CoverCanvasRenderer.HEIGHT) {
            val endX = if (sy >= 650f) 374f else CoverCanvasRenderer.WIDTH.toFloat()
            canvas.drawRect(0f, sy, endX, sy + 1.1f, paint)
            sy += 4f
        }

        // Helper: terminal box with sharp corner ticks
        fun drawTerminalBox(l: Float, t: Float, r: Float, b: Float) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.8f
            paint.color = BORDER
            paint.maskFilter = null
            canvas.drawRect(l, t, r, b, paint)
            // Tiny crisp ASCII '+' corner accents
            paint.style = Paint.Style.FILL
            paint.color = PHOSPHOR
            val cs = 2.6f
            canvas.drawRect(l - cs * 0.5f, t - cs * 0.5f, l + cs * 0.5f, t + cs * 0.5f, paint)
            canvas.drawRect(r - cs * 0.5f, t - cs * 0.5f, r + cs * 0.5f, t + cs * 0.5f, paint)
            canvas.drawRect(l - cs * 0.5f, b - cs * 0.5f, l + cs * 0.5f, b + cs * 0.5f, paint)
            canvas.drawRect(r - cs * 0.5f, b - cs * 0.5f, r + cs * 0.5f, b + cs * 0.5f, paint)
        }

        // 1. Top row boxes
        drawTerminalBox(14f, 14f, 256f, 246f)
        drawTerminalBox(268f, 14f, 734f, 246f)

        // Top-left: 3 concentric VFD segmented rounded-square gauges
        val gcx = 135f
        val gcy = 130f
        fun drawVfdRing(half: Float, corner: Float, segCount: Int, pct: Float, segW: Float, segH: Float, activeColor: Int) {
            val p = CoverCanvasRenderer.buildRoundedSquarePath(path, arcRect, gcx, gcy, half, corner)
            val pm = PathMeasure(p, false)
            val len = pm.length
            val litCount = ((pct.coerceIn(0f, 100f) / 100f) * segCount).roundToInt().coerceIn(0, segCount)
            val pos = FloatArray(2)
            val tan = FloatArray(2)

            paint.style = Paint.Style.FILL
            for (i in 0 until segCount) {
                val dist = (i.toFloat() / segCount.toFloat()) * len
                pm.getPosTan(dist, pos, tan)
                val angleDeg = Math.toDegrees(atan2(tan[1].toDouble(), tan[0].toDouble())).toFloat()
                val lit = i < litCount
                paint.color = if (lit) activeColor else DIM_SEG
                paint.maskFilter = if (lit) BlurMaskFilter(3.5f, BlurMaskFilter.Blur.SOLID) else null

                canvas.save()
                canvas.translate(pos[0], pos[1])
                canvas.rotate(angleDeg)
                canvas.drawRoundRect(-segW / 2f, -segH / 2f, segW / 2f, segH / 2f, 2f, 2f, paint)
                canvas.restore()
            }
            paint.maskFilter = null
        }

        drawVfdRing(94f, 34f, 36, state.animRamPct, 13.5f, 10.5f, PHOSPHOR)
        drawVfdRing(68f, 24f, 28, state.animCpuPct, 12.0f, 9.5f, CYAN_PHOSPHOR)
        drawVfdRing(43f, 15f, 20, state.animDiskPct, 10.0f, 8.5f, PHOSPHOR)

        // Top-right: '> MAC STUDIO █' + tabular RAM / CPU / DSK
        paint.style = Paint.Style.FILL
        paint.color = PHOSPHOR
        paint.maskFilter = BlurMaskFilter(4f, BlurMaskFilter.Blur.SOLID)
        val headerStr = "> ${hostLabel.uppercase()}"
        DotMatrixText.draw(
            canvas,
            headerStr,
            290f,
            34f,
            pitch = 4.9f,
            dotRadius = 2.35f,
            paint = paint,
            charGap = 6.5f,
            squarePixels = true,
        )
        // Calm breathing block cursor at end of host header
        val headerW = DotMatrixText.measureWidth(headerStr, 4.9f, 6.5f)
        val cursorX = (290f + headerW + 12f).coerceAtMost(694f)
        paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(85, 255)
        canvas.drawRect(cursorX, 32f, cursorX + 18f, 68f, paint)
        paint.alpha = 255
        paint.maskFilter = null

        val snap = state.snapshot
        val ramVal = if (snap != null) String.format(java.util.Locale.US, "%.1f/%.0fG", snap.memUsedGb, snap.memTotalGb) else "--"
        val cpuVal = if (snap != null) "${state.animCpuPct.roundToInt()}%" else "--"
        val dskVal = if (snap != null) "${state.animDiskPct.roundToInt()}%" else "--"

        val rows = listOf("RAM" to ramVal, "CPU" to cpuVal, "DSK" to dskVal)
        for ((idx, pair) in rows.withIndex()) {
            val topY = 92f + idx * 48f
            paint.color = PHOSPHOR
            DotMatrixText.draw(canvas, pair.first, 290f, topY, pitch = 4.2f, dotRadius = 2.0f, paint = paint, charGap = 5.5f, squarePixels = true)
            DotMatrixText.draw(canvas, pair.second, 708f, topY, pitch = 4.2f, dotRadius = 2.0f, paint = paint, alignRight = true, charGap = 5.5f, squarePixels = true)
        }

        // 2. Middle row: 3 crisp terminal cells (Antigravity / Codex / Claude)
        val midTop = 260f
        val midBot = 424f
        val cellGap = 12f
        val cellW = (734f - 14f - cellGap * 2f) / 3f
        val ids = listOf(
            Triple(0, "antigravity", "Antigravity"),
            Triple(1, "codex", "Codex"),
            Triple(2, "claude", "Claude"),
        )
        for ((idx, id, label) in ids) {
            val l = 14f + idx * (cellW + cellGap)
            val r = l + cellW
            val cx = (l + r) / 2f
            drawTerminalBox(l, midTop, r, midBot)

            val q = snap?.quotaById(id)
            val remPct = if (id == "codex" && q?.remainingPercent != null) state.animCodexPct.toDouble() else q?.remainingPercent

            // Pixel-art icon centered at top of cell
            val sprite = when (id) {
                "antigravity" -> PIXEL_ANTIGRAVITY
                "codex" -> PIXEL_CODEX_TERM
                else -> PIXEL_CLAUDE_SUN
            }
            val pxSize = when (id) {
                "antigravity" -> 4.8f
                "codex" -> 4.3f
                else -> 4.8f
            }
            drawPixelSprite(canvas, sprite, cx, midTop + 44f, pxSize, PHOSPHOR, paint)

            // Label
            text.typeface = monoBold
            text.textSize = 23f
            text.color = PHOSPHOR
            text.textAlign = Paint.Align.CENTER
            text.letterSpacing = 0.02f
            canvas.drawText(label, cx, midTop + 102f, text)

            if (remPct != null) {
                val pctStr = "${remPct.roundToInt()}%"
                val sub = q?.subLabel.orEmpty().substringAfter("·").trim().ifBlank { "" }
                text.textSize = 19f
                text.color = PHOSPHOR
                canvas.drawText(if (sub.isNotBlank()) "$pctStr  $sub" else pctStr, cx, midTop + 128f, text)

                // ASCII-style bracketed segmented block meter [██████░░░░]
                val segs = 10
                val lit = ((remPct / 100.0) * segs).roundToInt().coerceIn(0, segs)
                val barW = cellW - 54f
                val bx = l + 27f
                val by = midTop + 139f
                val sw = (barW - (segs - 1) * 3f) / segs
                // Left/right brackets
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2f
                paint.color = PHOSPHOR
                canvas.drawLine(bx - 8f, by - 2f, bx - 8f, by + 16f, paint)
                canvas.drawLine(bx - 8f, by - 2f, bx - 3f, by - 2f, paint)
                canvas.drawLine(bx - 8f, by + 16f, bx - 3f, by + 16f, paint)
                val br = bx + barW + 8f
                canvas.drawLine(br, by - 2f, br, by + 16f, paint)
                canvas.drawLine(br - 5f, by - 2f, br, by - 2f, paint)
                canvas.drawLine(br - 5f, by + 16f, br, by + 16f, paint)

                paint.style = Paint.Style.FILL
                for (s in 0 until segs) {
                    paint.color = if (s < lit) PHOSPHOR else DIM_SEG
                    val sx = bx + s * (sw + 3f)
                    canvas.drawRect(sx, by, sx + sw, by + 14f, paint)
                }
            } else {
                val isActive = q?.status == "active" || (q?.activeCount ?: 0) > 0
                val tag = if (isActive) "[RUN]" else "[IDLE]"
                text.textSize = 21f
                text.color = if (isActive) PHOSPHOR else MUTED
                if (isActive) {
                    paint.style = Paint.Style.FILL
                    paint.color = PHOSPHOR
                    paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(130, 255)
                    canvas.drawCircle(cx - 52f, midTop + 137f, 6.5f, paint)
                    paint.alpha = 255
                    canvas.drawText(tag, cx + 10f, midTop + 145f, text)
                } else {
                    canvas.drawText(tag, cx, midTop + 145f, text)
                }
            }
        }

        // 3. Lower box: [ SESSIONS ] embedded into top border
        val sesTop = 442f
        val sesBot = 626f
        drawTerminalBox(14f, sesTop, 734f, sesBot)
        // Erase border segment behind "[ SESSIONS ]" label
        paint.style = Paint.Style.FILL
        paint.color = BG
        canvas.drawRect(28f, sesTop - 12f, 224f, sesTop + 12f, paint)
        text.typeface = monoBold
        text.textSize = 21f
        text.color = PHOSPHOR
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0.08f
        canvas.drawText("[ SESSIONS ]", 34f, sesTop + 8f, text)
        text.letterSpacing = 0f

        val sessions = snap?.sessions.orEmpty()
        if (sessions.isEmpty()) {
            CoverCanvasRenderer.drawEllipsized(canvas, text, "> NO ACTIVE PROCESSES", 34f, 530f, 640f, 23f, MUTED, monoMed)
        } else {
            val rowH = 52f
            for (i in 0 until minOf(3, sessions.size)) {
                val s = sessions[i]
                val cy = 486f + i * rowH
                val isLive = s.status.equals("running", true) || s.status.equals("active", true)

                if (isLive) {
                    paint.style = Paint.Style.FILL
                    paint.color = PHOSPHOR
                    paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(140, 255)
                    canvas.drawCircle(42f, cy, 7f, paint)
                    paint.alpha = 255
                } else {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2.2f
                    paint.color = PHOSPHOR
                    canvas.drawCircle(42f, cy, 6.5f, paint)
                }

                CoverCanvasRenderer.drawEllipsized(canvas, text, s.title, 66f, cy + 8f, 498f, 24f, PHOSPHOR, monoBold)
                val metric = s.metric.ifBlank { s.status }
                CoverCanvasRenderer.drawEllipsized(canvas, text, metric, 712f, cy + 8f, 138f, 22f, PHOSPHOR, monoBold, right = true)
            }
        }

        // 4. Footer pills strictly left of camera cutout (x < 379)
        val syncRect = CoverCanvasRenderer.HIT_SYNC_PILL
        val themeRect = CoverCanvasRenderer.HIT_THEME_PILL
        val rotRect = CoverCanvasRenderer.HIT_ROTATE_PILL
        val cy = syncRect.centerY()

        // Sync pill
        paint.style = Paint.Style.FILL
        paint.color = 0xFF041208.toInt()
        canvas.drawRoundRect(syncRect, 8f, 8f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.8f
        paint.color = BORDER
        canvas.drawRoundRect(syncRect, 8f, 8f, paint)

        paint.style = Paint.Style.FILL
        paint.color = if (isOnline) PHOSPHOR else 0xFFFF5555.toInt()
        paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(150, 255)
        canvas.drawCircle(38f, cy, 5.5f, paint)
        paint.alpha = 255

        text.typeface = monoBold
        text.textSize = 22f
        text.color = PHOSPHOR
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(timeText, 55f, cy + 8f, text)
        CoverCanvasRenderer.drawRefreshGlyph(canvas, 160f, cy, 20f, PHOSPHOR, state.refreshSpinDeg, paint, path)

        // Auto-hiding Theme + Rotate pills
        if (state.themeButtonAlpha > 0.02f) {
            val layer = canvas.saveLayerAlpha(themeRect.left - 4f, themeRect.top - 4f, rotRect.right + 4f, rotRect.bottom + 4f, (state.themeButtonAlpha * 255f).roundToInt().coerceIn(0, 255))
            paint.style = Paint.Style.FILL
            paint.color = 0xFF041208.toInt()
            canvas.drawRoundRect(themeRect, 8f, 8f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.8f
            paint.color = PHOSPHOR
            canvas.drawRoundRect(themeRect, 8f, 8f, paint)

            text.typeface = monoBold
            text.textSize = 16f
            text.color = PHOSPHOR
            text.textAlign = Paint.Align.CENTER
            text.letterSpacing = 0.04f
            canvas.drawText("F · CRT", themeRect.centerX(), cy + 6f, text)
            text.letterSpacing = 0f

            paint.style = Paint.Style.FILL
            paint.color = 0xFF041208.toInt()
            canvas.drawRoundRect(rotRect, 8f, 8f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.8f
            paint.color = PHOSPHOR
            canvas.drawRoundRect(rotRect, 8f, 8f, paint)
            CoverCanvasRenderer.drawRotateGlyph(canvas, rotRect.centerX(), cy, 21f, PHOSPHOR, paint, path)
            canvas.restoreToCount(layer)
        }

        // Hard safety guard: guarantee Z Flip 6 camera zone is 100% pure black
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        canvas.drawRect(379f, 654f, 748f, 720f, paint)
    }

    // =========================================================================
    // THEME G: Playdate / Kindle 1-Bit Pixel E-Ink Paper Monitor
    // =========================================================================
    fun drawEInkPixel(
        canvas: Canvas,
        state: CoverCanvasRenderer.RenderState,
        hostLabel: String,
        timeText: String,
        isOnline: Boolean,
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            fontFeatureSettings = "'tnum'"
        }
        val path = Path()
        val arcRect = RectF()
        val dashEffect = DashPathEffect(floatArrayOf(3.5f, 5.5f), 0f)
        val ringDash = DashPathEffect(floatArrayOf(3f, 6f), 0f)

        val PAPER = 0xFFEBE8DF.toInt()
        val INK = 0xFF141414.toInt()
        val RED = 0xFFD93025.toInt()

        // Fill strictly within 748x720 canvas with warm matte E-Ink paper (keeps letterbox & camera bezel pure OLED black)
        paint.style = Paint.Style.FILL
        paint.shader = null
        paint.color = PAPER
        canvas.drawRoundRect(0f, 0f, CoverCanvasRenderer.WIDTH.toFloat(), CoverCanvasRenderer.HEIGHT.toFloat(), 26f, 26f, paint)

        // Helper: crisp 2.5px ink-outlined rounded architectural card
        fun drawInkCard(l: Float, t: Float, r: Float, b: Float, radius: Float = 16f) {
            paint.style = Paint.Style.FILL
            paint.shader = null
            paint.pathEffect = null
            paint.color = PAPER
            canvas.drawRoundRect(l, t, r, b, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.6f
            paint.color = INK
            canvas.drawRoundRect(l, t, r, b, radius, radius, paint)
        }

        // 1. Top-left card: 3 concentric 1-bit E-Ink rounded-square gauges + dotted leader labels
        drawInkCard(14f, 14f, 354f, 250f, 16f)

        val gcx = 132f
        val gcy = 132f
        fun drawEInkRing(half: Float, corner: Float, strokeW: Float, pct: Float, useRed: Boolean, useDither: Boolean) {
            val p = CoverCanvasRenderer.buildRoundedSquarePath(path, arcRect, gcx, gcy, half, corner)
            // Dotted inactive track
            paint.style = Paint.Style.STROKE
            paint.shader = null
            paint.strokeWidth = 2.4f
            paint.strokeCap = Paint.Cap.ROUND
            paint.pathEffect = ringDash
            paint.color = INK
            canvas.drawPath(p, paint)
            paint.pathEffect = null

            val pm = PathMeasure(p, false)
            val seg = Path()
            val drawLen = pm.length * (pct.coerceIn(0f, 100f) / 100f)
            if (drawLen > 1f) {
                pm.getSegment(0f, drawLen, seg, true)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeW
                paint.strokeCap = Paint.Cap.BUTT
                paint.strokeJoin = Paint.Join.ROUND
                if (useDither) {
                    paint.color = INK
                    paint.shader = ditherShader
                } else {
                    paint.shader = null
                    paint.color = if (useRed) RED else INK
                }
                canvas.drawPath(seg, paint)
                paint.shader = null
            }
        }

        drawEInkRing(94f, 32f, 17f, state.animRamPct, useRed = false, useDither = false)
        drawEInkRing(68f, 23f, 14f, state.animCpuPct, useRed = true, useDither = false)
        drawEInkRing(45f, 15f, 14f, state.animDiskPct, useRed = false, useDither = true)

        // Dotted leader lines + right-aligned percentages inside top-left card
        val ringLabels = listOf(
            "${state.animRamPct.roundToInt()}%",
            "${state.animCpuPct.roundToInt()}%",
            "${state.animDiskPct.roundToInt()}%",
        )
        for ((idx, label) in ringLabels.withIndex()) {
            val y = 60f + idx * 54f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f
            paint.color = INK
            paint.pathEffect = dashEffect
            canvas.drawLine(242f, y - 8f, 272f, y - 8f, paint)
            paint.pathEffect = null
            CoverCanvasRenderer.drawEllipsized(canvas, text, label, 338f, y, 70f, 27f, INK, monoBold, right = true)
        }

        // 2. Top-right card: Cute pixel-art Mac Studio cube + 'MAC STUDIO' + dotted telemetry rows
        drawInkCard(366f, 14f, 734f, 250f, 16f)

        drawPixelSprite(canvas, PIXEL_MAC_STUDIO, 434f, 62f, 4.4f, INK, paint)
        CoverCanvasRenderer.drawEllipsized(canvas, text, hostLabel.uppercase(), 492f, 75f, 228f, 33f, INK, monoBold)

        val snap = state.snapshot
        val ramVal = if (snap != null) String.format(java.util.Locale.US, "%.1f/%.0fG", snap.memUsedGb, snap.memTotalGb) else "--"
        val cpuVal = if (snap != null) "${state.animCpuPct.roundToInt()}%" else "--"
        val dskVal = if (snap != null) "${state.animDiskPct.roundToInt()}%" else "--"

        val stats = listOf("RAM" to ramVal, "CPU" to cpuVal, "DISK" to dskVal)
        for ((idx, pair) in stats.withIndex()) {
            val divY = 104f + idx * 45f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.0f
            paint.color = INK
            paint.pathEffect = dashEffect
            canvas.drawLine(386f, divY, 714f, divY, paint)
            paint.pathEffect = null

            val baseline = divY + 34f
            CoverCanvasRenderer.drawEllipsized(canvas, text, pair.first, 386f, baseline, 92f, 25f, INK, monoBold)
            CoverCanvasRenderer.drawEllipsized(canvas, text, pair.second, 714f, baseline, 210f, 25f, INK, monoBold, right = true)
        }

        // 3. Middle row: 3 crisp ink-outlined cards (Antigravity / Codex / Claude)
        val midTop = 264f
        val midBot = 450f
        val gap = 12f
        val colW = (734f - 14f - gap * 2f) / 3f

        val cards = listOf(
            Triple(0, "antigravity", "Antigravity"),
            Triple(1, "codex", "Codex"),
            Triple(2, "claude", "Claude"),
        )
        for ((idx, id, label) in cards) {
            val l = 14f + idx * (colW + gap)
            val r = l + colW
            val cx = (l + r) / 2f
            drawInkCard(l, midTop, r, midBot, 16f)

            val q = snap?.quotaById(id)
            val remPct = if (id == "codex" && q?.remainingPercent != null) state.animCodexPct.toDouble() else q?.remainingPercent

            val sprite = when (id) {
                "antigravity" -> PIXEL_ANTIGRAVITY
                "codex" -> PIXEL_CODEX_TERM
                else -> PIXEL_CLAUDE_SUN
            }
            val px = when (id) {
                "antigravity" -> 5.6f
                "codex" -> 5.2f
                else -> 5.6f
            }
            drawPixelSprite(canvas, sprite, cx, midTop + 48f, px, INK, paint)

            text.typeface = monoBold
            text.textSize = 23f
            text.color = INK
            text.textAlign = Paint.Align.CENTER
            text.letterSpacing = 0f
            canvas.drawText(label, cx, midTop + 112f, text)

            if (remPct != null) {
                val pctStr = "${remPct.roundToInt()}%"
                val sub = q?.subLabel.orEmpty().substringAfter("·").trim().ifBlank { "" }
                text.textSize = 28f
                text.color = INK
                canvas.drawText(if (sub.isNotBlank()) "$pctStr $sub" else pctStr, cx, midTop + 144f, text)

                // Chunky 1-bit segmented black + dithered pixel progress bar
                val bx = l + 18f
                val br = r - 18f
                val by = midTop + 156f
                val bh = 18f
                val bw = br - bx
                val fillW = (bw * (remPct / 100.0).toFloat()).coerceIn(0f, bw)

                // Dithered remaining fill
                paint.style = Paint.Style.FILL
                paint.color = INK
                paint.shader = ditherShader
                canvas.drawRoundRect(bx, by, br, by + bh, 6f, 6f, paint)
                paint.shader = null

                // Solid ink active portion with crisp paper segment ticks
                if (fillW > 2f) {
                    canvas.save()
                    canvas.clipRect(bx, by, bx + fillW, by + bh)
                    paint.color = INK
                    canvas.drawRoundRect(bx, by, br, by + bh, 6f, 6f, paint)
                    // Paper tick dividers
                    paint.color = PAPER
                    paint.strokeWidth = 2f
                    val step = bw / 10f
                    for (k in 1 until 10) {
                        val tx = bx + k * step
                        if (tx < bx + fillW) canvas.drawLine(tx, by + 2f, tx, by + bh - 2f, paint)
                    }
                    canvas.restore()
                }
                // Crisp outer border
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.2f
                paint.color = INK
                canvas.drawRoundRect(bx, by, br, by + bh, 6f, 6f, paint)
            } else {
                val isActive = q?.status == "active" || (q?.activeCount ?: 0) > 0
                val pillL = cx - 44f
                val pillR = cx + 44f
                val pillT = midTop + 134f
                val pillB = midTop + 168f
                if (isActive) {
                    paint.style = Paint.Style.FILL
                    paint.color = RED
                    paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(200, 255)
                    canvas.drawRoundRect(pillL, pillT, pillR, pillB, 10f, 10f, paint)
                    paint.alpha = 255
                    text.textSize = 20f
                    text.color = PAPER
                    canvas.drawText("RUN", cx, pillT + 24f, text)
                } else {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2.4f
                    paint.color = INK
                    canvas.drawRoundRect(pillL, pillT, pillR, pillB, 10f, 10f, paint)
                    text.textSize = 20f
                    text.color = INK
                    canvas.drawText("IDLE", cx, pillT + 24f, text)
                }
            }
        }

        // 4. Lower card: SESSIONS with bold header rule & dotted rows
        drawInkCard(14f, 464f, 734f, 634f, 16f)
        CoverCanvasRenderer.drawEllipsized(canvas, text, "SESSIONS", 32f, 496f, 180f, 20f, INK, monoBold, tracking = 0.16f)
        paint.style = Paint.Style.FILL
        paint.color = INK
        canvas.drawRect(204f, 485f, 714f, 492f, paint)

        val sessions = snap?.sessions.orEmpty()
        if (sessions.isEmpty()) {
            CoverCanvasRenderer.drawEllipsized(canvas, text, "NO ACTIVE SESSIONS", 32f, 560f, 600f, 22f, INK, monoMed)
        } else {
            val rowH = 44f
            for (i in 0 until minOf(3, sessions.size)) {
                val s = sessions[i]
                val cy = 524f + i * rowH

                if (i > 0) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 1.8f
                    paint.color = INK
                    paint.pathEffect = dashEffect
                    val divY = cy - rowH / 2f
                    canvas.drawLine(32f, divY, 714f, divY, paint)
                    paint.pathEffect = null
                }

                val isLive = s.status.equals("running", true) || s.status.equals("active", true)
                if (isLive) {
                    paint.style = Paint.Style.FILL
                    paint.color = RED
                    paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(170, 255)
                    canvas.drawRect(32f, cy - 6f, 44f, cy + 6f, paint)
                    paint.alpha = 255
                } else {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 2.4f
                    paint.color = INK
                    canvas.drawRect(32f, cy - 6f, 44f, cy + 6f, paint)
                }

                CoverCanvasRenderer.drawEllipsized(canvas, text, s.title, 60f, cy + 8f, 505f, 23f, INK, monoBold)
                val metric = s.metric.ifBlank { s.status }
                CoverCanvasRenderer.drawEllipsized(canvas, text, metric, 714f, cy + 8f, 134f, 22f, INK, monoBold, right = true)
            }
        }

        // 5. Footer pills strictly left of camera cutout (x < 379)
        val syncRect = CoverCanvasRenderer.HIT_SYNC_PILL
        val themeRect = CoverCanvasRenderer.HIT_THEME_PILL
        val rotRect = CoverCanvasRenderer.HIT_ROTATE_PILL
        val cy = syncRect.centerY()

        // Sync pill: paper fill + 2.6px ink outline
        paint.style = Paint.Style.FILL
        paint.color = PAPER
        canvas.drawRoundRect(syncRect, 14f, 14f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f
        paint.color = INK
        canvas.drawRoundRect(syncRect, 14f, 14f, paint)

        paint.style = Paint.Style.FILL
        paint.color = if (isOnline) INK else RED
        paint.alpha = (255 * state.pulseAlpha).roundToInt().coerceIn(160, 255)
        canvas.drawCircle(38f, cy, 5.5f, paint)
        paint.alpha = 255

        text.typeface = monoBold
        text.textSize = 22f
        text.color = INK
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(timeText, 55f, cy + 8f, text)
        CoverCanvasRenderer.drawRefreshGlyph(canvas, 160f, cy, 20f, INK, state.refreshSpinDeg, paint, path)

        // Auto-hiding Theme + Rotate pills
        if (state.themeButtonAlpha > 0.02f) {
            val layer = canvas.saveLayerAlpha(themeRect.left - 4f, themeRect.top - 4f, rotRect.right + 4f, rotRect.bottom + 4f, (state.themeButtonAlpha * 255f).roundToInt().coerceIn(0, 255))
            paint.style = Paint.Style.FILL
            paint.color = INK
            canvas.drawRoundRect(themeRect, 14f, 14f, paint)

            text.typeface = monoBold
            text.textSize = 16f
            text.color = PAPER
            text.textAlign = Paint.Align.CENTER
            text.letterSpacing = 0.03f
            canvas.drawText("G · E-INK", themeRect.centerX(), cy + 6f, text)
            text.letterSpacing = 0f

            paint.style = Paint.Style.FILL
            paint.color = PAPER
            canvas.drawRoundRect(rotRect, 14f, 14f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.6f
            paint.color = INK
            canvas.drawRoundRect(rotRect, 14f, 14f, paint)
            CoverCanvasRenderer.drawRotateGlyph(canvas, rotRect.centerX(), cy, 21f, INK, paint, path)
            canvas.restoreToCount(layer)
        }

        // 6. Sleek rounded pure-black camera cutout notch flush to bottom-right edge (374..748, 648..720)
        paint.style = Paint.Style.FILL
        paint.color = Color.BLACK
        val cutL = 374f
        val cutT = 648f
        val cutR = CoverCanvasRenderer.WIDTH.toFloat() + 4f
        val cutB = CoverCanvasRenderer.HEIGHT.toFloat() + 4f
        val cutRad = 22f
        path.rewind()
        path.moveTo(cutL, cutB)
        path.lineTo(cutL, cutT + cutRad)
        arcRect.set(cutL, cutT, cutL + cutRad * 2f, cutT + cutRad * 2f)
        path.arcTo(arcRect, 180f, 90f, false)
        path.lineTo(cutR, cutT)
        path.lineTo(cutR, cutB)
        path.close()
        canvas.drawPath(path, paint)
    }
}
