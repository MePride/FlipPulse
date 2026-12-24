package com.mepride.flippulse

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import kotlin.math.roundToInt

/**
 * Scheme H: Compact Top Multi-Device Fleet Bar (y = 12..78, full width x = 16..732).
 * Renders up to 3 computers side-by-side with live status dots, active focus highlight,
 * segmented RAM micro-bar, R%/C% readout, and active AI count — styled natively for all 4 themes.
 */
internal object FleetTopBar {

    const val BAR_TOP = 12f
    const val BAR_BOTTOM = 78f
    const val BAR_LEFT = 16f
    const val BAR_RIGHT = 732f
    private const val BAR_GAP = 10f

    private val bold = Typeface.create(Typeface.SANS_SERIF, 700, false)
    private val semibold = Typeface.create(Typeface.SANS_SERIF, 600, false)
    private val monoBold = Typeface.create(Typeface.MONOSPACE, 700, false)
    private val monoMed = Typeface.create(Typeface.MONOSPACE, 500, false)

    /** Picks up to 3 hosts to show in the top bar, always ensuring the active host is included. */
    fun visibleHosts(hosts: List<HostState>, activeHostId: String): List<HostState> {
        if (hosts.size <= 3) return hosts
        val activeIdx = hosts.indexOfFirst { it.config.id == activeHostId }.coerceAtLeast(0)
        // Window of 3 centered on active host
        val start = when {
            activeIdx <= 0 -> 0
            activeIdx >= hosts.lastIndex -> hosts.size - 3
            else -> activeIdx - 1
        }
        return hosts.subList(start, start + 3)
    }

    /** Deterministic hit boxes for the currently visible top-bar host pills. */
    fun slotRects(visibleCount: Int): List<RectF> {
        if (visibleCount <= 0) return emptyList()
        val count = visibleCount.coerceIn(1, 3)
        val totalW = BAR_RIGHT - BAR_LEFT - BAR_GAP * (count - 1)
        val cardW = totalW / count.toFloat()
        return List(count) { i ->
            val l = BAR_LEFT + i * (cardW + BAR_GAP)
            RectF(l, BAR_TOP, l + cardW, BAR_BOTTOM)
        }
    }

    /** Returns the tapped HostConfig.id if (cx, cy) hits a top-bar pill, else null. */
    fun hitTestHostId(hosts: List<HostState>, activeHostId: String, cx: Float, cy: Float): String? {
        if (hosts.size < 2) return null
        if (cy < BAR_TOP - 4f || cy > BAR_BOTTOM + 6f) return null
        val visible = visibleHosts(hosts, activeHostId)
        val rects = slotRects(visible.size)
        for (i in visible.indices) {
            if (rects[i].contains(cx, cy)) return visible[i].config.id
        }
        return null
    }

    fun draw(
        canvas: Canvas,
        state: CoverCanvasRenderer.RenderState,
        paint: Paint,
        text: TextPaint,
    ) {
        if (state.hosts.size < 2) return
        val visible = visibleHosts(state.hosts, state.activeHostId)
        val rects = slotRects(visible.size)

        for (i in visible.indices) {
            val host = visible[i]
            val rect = rects[i]
            val isSelected = host.config.id == state.activeHostId
            when (state.theme) {
                CoverTheme.NOTHING_DOT -> drawNothingCard(canvas, rect, host, isSelected, state.pulseAlpha, paint, text)
                CoverTheme.CRT_TERMINAL -> drawCrtCard(canvas, rect, host, isSelected, state.pulseAlpha, paint, text)
                CoverTheme.E_INK_PIXEL -> drawEInkCard(canvas, rect, host, isSelected, state.pulseAlpha, paint, text)
                CoverTheme.APPLE_GLASS -> drawGlassCard(canvas, rect, host, isSelected, state.pulseAlpha, paint, text)
            }
        }
    }

    private fun drawNothingCard(
        canvas: Canvas,
        rect: RectF,
        host: HostState,
        selected: Boolean,
        pulseAlpha: Float,
        paint: Paint,
        text: TextPaint,
    ) {
        val chalk = 0xFFF4F4F5.toInt()
        val red = 0xFFE11D2E.toInt()
        val muted = 0xFF8B929E.toInt()
        val hairline = 0xFF2B303A.toInt()
        val dimSeg = 0xFF2A2E38.toInt()

        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.FILL
        paint.color = if (selected) 0xFF15181F.toInt() else 0xFF0C0E13.toInt()
        canvas.drawRoundRect(rect, 16f, 16f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (selected) 1.9f else 1.1f
        paint.color = if (selected) chalk else hairline
        canvas.drawRoundRect(rect, 16f, 16f, paint)

        drawHostCardContent(
            canvas = canvas,
            rect = rect,
            host = host,
            selected = selected,
            pulseAlpha = pulseAlpha,
            paint = paint,
            text = text,
            titleColor = if (selected) chalk else 0xFFD9DCE2.toInt(),
            subColor = if (selected) 0xFFCFD4DE.toInt() else muted,
            accentColor = red,
            offlineColor = 0xFF4B5160.toInt(),
            dimSegColor = dimSeg,
            titleFace = bold,
            monoFace = monoMed,
        )
    }

    private fun drawCrtCard(
        canvas: Canvas,
        rect: RectF,
        host: HostState,
        selected: Boolean,
        pulseAlpha: Float,
        paint: Paint,
        text: TextPaint,
    ) {
        val phosphor = 0xFF39FF7A.toInt()
        val border = 0xFF28D663.toInt()
        val muted = 0xFF1E8E45.toInt()
        val dimSeg = 0xFF0C2E17.toInt()

        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.FILL
        paint.color = if (selected) 0xFF082411.toInt() else 0xFF030B05.toInt()
        canvas.drawRect(rect, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (selected) 2.2f else 1.2f
        paint.color = if (selected) phosphor else border
        canvas.drawRect(rect, paint)

        drawHostCardContent(
            canvas = canvas,
            rect = rect,
            host = host,
            selected = selected,
            pulseAlpha = pulseAlpha,
            paint = paint,
            text = text,
            titleColor = phosphor,
            subColor = if (selected) phosphor else muted,
            accentColor = phosphor,
            offlineColor = 0xFF174A28.toInt(),
            dimSegColor = dimSeg,
            titleFace = monoBold,
            monoFace = monoBold,
        )
    }

    private fun drawEInkCard(
        canvas: Canvas,
        rect: RectF,
        host: HostState,
        selected: Boolean,
        pulseAlpha: Float,
        paint: Paint,
        text: TextPaint,
    ) {
        val paper = 0xFFEBE8DF.toInt()
        val ink = 0xFF141414.toInt()
        val red = 0xFFD93025.toInt()

        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.FILL
        paint.color = if (selected) ink else paper
        canvas.drawRoundRect(rect, 14f, 14f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.4f
        paint.color = ink
        canvas.drawRoundRect(rect, 14f, 14f, paint)

        drawHostCardContent(
            canvas = canvas,
            rect = rect,
            host = host,
            selected = selected,
            pulseAlpha = pulseAlpha,
            paint = paint,
            text = text,
            titleColor = if (selected) paper else ink,
            subColor = if (selected) 0xFFD6D2C7.toInt() else 0xFF44423C.toInt(),
            accentColor = if (selected) red else red,
            offlineColor = if (selected) 0xFF7B7870.toInt() else 0xFF9A968D.toInt(),
            dimSegColor = if (selected) 0xFF424242.toInt() else 0xFFC5C1B6.toInt(),
            titleFace = monoBold,
            monoFace = monoBold,
        )
    }

    private fun drawGlassCard(
        canvas: Canvas,
        rect: RectF,
        host: HostState,
        selected: Boolean,
        pulseAlpha: Float,
        paint: Paint,
        text: TextPaint,
    ) {
        val ink = 0xFFF2F6FA.toInt()
        val sub = 0xFF8FA0B5.toInt()
        val cyan = 0xFF38BDF8.toInt()
        val mint = 0xFF34D399.toInt()

        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.FILL
        paint.color = if (selected) 0xFF182230.toInt() else 0xFF10151E.toInt()
        canvas.drawRoundRect(rect, 18f, 18f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (selected) 1.8f else 1.1f
        paint.color = if (selected) cyan else 0xFF283447.toInt()
        canvas.drawRoundRect(rect, 18f, 18f, paint)

        drawHostCardContent(
            canvas = canvas,
            rect = rect,
            host = host,
            selected = selected,
            pulseAlpha = pulseAlpha,
            paint = paint,
            text = text,
            titleColor = ink,
            subColor = if (selected) 0xFFB8D4EB.toInt() else sub,
            accentColor = if (host.activeAiCount > 0) mint else cyan,
            offlineColor = 0xFF4D596B.toInt(),
            dimSegColor = 0xFF222D3D.toInt(),
            titleFace = semibold,
            monoFace = monoMed,
        )
    }

    private fun drawHostCardContent(
        canvas: Canvas,
        rect: RectF,
        host: HostState,
        selected: Boolean,
        pulseAlpha: Float,
        paint: Paint,
        text: TextPaint,
        titleColor: Int,
        subColor: Int,
        accentColor: Int,
        offlineColor: Int,
        dimSegColor: Int,
        titleFace: Typeface,
        monoFace: Typeface,
    ) {
        val padX = 12f
        val dotX = rect.left + padX + 5f
        val topRowY = rect.top + 24f

        // Status dot
        paint.style = Paint.Style.FILL
        val dotColor = when {
            !host.isOnline -> offlineColor
            host.activeAiCount > 0 -> accentColor
            else -> titleColor
        }
        paint.color = dotColor
        paint.alpha = if (host.isOnline && host.activeAiCount > 0) {
            (255 * pulseAlpha).roundToInt().coerceIn(155, 255)
        } else 240
        canvas.drawCircle(dotX, topRowY - 5f, 5.2f, paint)
        paint.alpha = 255

        val aiTag = when {
            !host.isOnline -> "OFF"
            host.activeAiCount > 0 -> "${host.activeAiCount} AI"
            else -> "IDLE"
        }

        if (selected) {
            // Focused card: clean Name on top row + "76% · 3 AI" on bottom row (matches Concept H!)
            val nameMaxW = (rect.width() - padX * 2f - 18f).coerceAtLeast(40f)
            CoverCanvasRenderer.drawEllipsized(
                canvas, text, host.shortName.uppercase(),
                dotX + 12f, topRowY, nameMaxW, 18.5f, titleColor, titleFace
            )
            val detail = if (host.isOnline) {
                "${host.ramPct}% · $aiTag"
            } else {
                "OFFLINE"
            }
            CoverCanvasRenderer.drawEllipsized(
                canvas, text, detail,
                dotX + 12f, rect.bottom - 14f, nameMaxW, 16f, subColor, monoFace
            )
        } else {
            // Other device compact thumbnail card:
            // Top: dot + Name + right-aligned "2 AI"
            // Bottom: 10-segment micro RAM bar + right-aligned "R54 C12"
            val tagW = 48f
            val nameMaxW = (rect.width() - padX * 2f - 18f - tagW).coerceAtLeast(36f)
            CoverCanvasRenderer.drawEllipsized(
                canvas, text, host.shortName.uppercase(),
                dotX + 12f, topRowY, nameMaxW, 17f, titleColor, titleFace
            )
            CoverCanvasRenderer.drawEllipsized(
                canvas, text, aiTag,
                rect.right - padX, topRowY, tagW + 6f, 14.5f,
                if (host.isOnline && host.activeAiCount > 0) titleColor else subColor,
                monoFace, right = true
            )

            // Bottom micro segmented bar + compact R/C numbers
            val statText = if (host.isOnline) "R${host.ramPct} C${host.cpuPct}" else "OFFLINE"
            val statW = if (host.isOnline) 76f else 66f
            CoverCanvasRenderer.drawEllipsized(
                canvas, text, statText,
                rect.right - padX, rect.bottom - 13f, statW + 6f, 13.5f, subColor, monoFace, right = true
            )

            val barLeft = rect.left + padX
            val barRight = (rect.right - padX - statW - 6f).coerceAtLeast(barLeft + 44f)
            val barTop = rect.bottom - 22f
            val barH = 8f
            val segs = 9
            val segGap = 2.5f
            val segW = ((barRight - barLeft) - segGap * (segs - 1)) / segs
            val lit = if (host.isOnline) ((host.ramPct / 100f) * segs).roundToInt().coerceIn(0, segs) else 0
            paint.style = Paint.Style.FILL
            for (s in 0 until segs) {
                paint.color = if (s < lit) accentColor else dimSegColor
                val sx = barLeft + s * (segW + segGap)
                canvas.drawRoundRect(sx, barTop, sx + segW, barTop + barH, 1.5f, 1.5f, paint)
            }
        }
    }
}
