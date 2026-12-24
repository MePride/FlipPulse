package com.mepride.flippulse

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** A fixed-pixel Galaxy Z Flip 6 Flex Window face (720×748). Strictly protects the bottom-right camera cutout. */
object CoverCanvasRenderer {
    const val WIDTH = 720
    const val HEIGHT = 748

    data class Quota(
        val remainingPercent: Double? = null,
        val subLabel: String = "",
    )

    data class Quotas(
        val antigravity: Quota = Quota(),
        val codex: Quota = Quota(),
        val claude: Quota = Quota(),
    )

    data class Session(
        val icon: String,
        val title: String,
        val status: String,
        val metric: String = "",
    )

    fun renderSnapshot(
        snapshot: TelemetrySnapshot?,
        error: String = "",
        lastSyncMs: Long = 0L,
        rotationDegrees: Int = 0,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
    ): Bitmap {
        val quotas = if (snapshot != null && snapshot.quotas.isNotEmpty()) {
            fun toQuota(id: String): Quota {
                val q = snapshot.quotaById(id) ?: return Quota()
                val sub = q.subLabel.ifBlank { q.resetLabel }
                return Quota(q.remainingPercent, sub)
            }
            Quotas(
                antigravity = toQuota("antigravity"),
                codex = toQuota("codex"),
                claude = toQuota("claude"),
            )
        } else {
            Quotas()
        }

        val sessions = if (snapshot != null && snapshot.sessions.isNotEmpty()) {
            snapshot.sessions.map { s ->
                Session(
                    icon = s.icon.ifBlank { s.agent },
                    title = s.title.ifBlank { s.agent },
                    status = s.status,
                    metric = s.metric,
                )
            }
        } else {
            null
        }

        val base = render(
            snapshot = snapshot,
            error = error,
            lastSyncMs = lastSyncMs,
            diskUsedPercent = snapshot?.diskUsedPercent,
            quotas = quotas,
            sessions = sessions,
            shiftX = shiftX,
            shiftY = shiftY,
        )
        val rot = ((rotationDegrees % 360) + 360) % 360
        if (rot == 0) return base

        val matrix = Matrix().apply { postRotate(rot.toFloat()) }
        val rotated = Bitmap.createBitmap(base, 0, 0, base.width, base.height, matrix, true)
        base.recycle()
        return rotated
    }

    fun render(
        snapshot: TelemetrySnapshot?,
        error: String = "",
        lastSyncMs: Long = 0L,
        diskUsedPercent: Double? = null,
        quotas: Quotas = Quotas(),
        sessions: List<Session>? = null,
        shiftX: Float = 0f,
        shiftY: Float = 0f,
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        bitmap.density = Bitmap.DENSITY_NONE
        bitmap.eraseColor(Color.BLACK)
        bitmap.setHasAlpha(false)

        val connection = when {
            error.isNotBlank() -> RED
            snapshot == null -> GRAY
            else -> GREEN
        }

        val sync = when {
            lastSyncMs > 0 -> lastSyncMs
            snapshot != null -> snapshot.timestamp * 1000L
            else -> 0L
        }

        val time = if (sync > 0L) {
            clock.format(Instant.ofEpochMilli(sync).atZone(ZoneId.systemDefault()))
        } else "--:--"

        val canvas = Canvas(bitmap)
        val face = Face(canvas)
        val rows = sessions ?: snapshot?.let(::sessionsFor).orEmpty()

        // Hard clip regions guarantee zero pixels touch the Z Flip 6 dual-camera cutout at [320,720) x [628,748).
        val dx = shiftX.coerceIn(-4f, 4f)
        val dy = shiftY.coerceIn(-4f, 4f)

        canvas.save()
        canvas.clipRect(0, 14, WIDTH, 620)
        canvas.translate(dx, dy)
        face.host(snapshot, diskUsedPercent.percent(), connection)
        face.gauge(40f, Brand.ANTIGRAVITY, quotas.antigravity, rows)
        face.gauge(264f, Brand.CODEX, quotas.codex, rows)
        face.gauge(488f, Brand.CLAUDE, quotas.claude, rows)
        face.processes(rows, snapshot != null)
        canvas.restore()

        canvas.save()
        canvas.clipRect(20, 646, 304, 728)
        canvas.translate(dx, dy)
        face.syncPill(time, connection)
        canvas.restore()

        return bitmap
    }

    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val medium = Typeface.create(Typeface.SANS_SERIF, 500, false)
    private val semibold = Typeface.create(Typeface.SANS_SERIF, 600, false)

    private val INK = 0xFFF4F7FA.toInt()
    private val SECONDARY = 0xFFABB5C0.toInt()
    private val GRAY = 0xFF808A96.toInt()
    private val CYAN = 0xFF38BDF8.toInt()
    private val GREEN = 0xFF22C55E.toInt()
    private val VIOLET = 0xFFA855F7.toInt()
    private val AMBER = 0xFFF59E0B.toInt()
    private val RED = 0xFFEF4444.toInt()

    private enum class Brand(val label: String, val tint: Int) {
        ANTIGRAVITY("Antigravity", 0xFF60A5FA.toInt()),
        CODEX("Codex", 0xFF2DD4BF.toInt()),
        CLAUDE("Claude", AMBER),
        TERMINAL("Rex", SECONDARY),
    }

    private enum class State(val label: String, val tint: Int) {
        RUNNING("Running", GREEN),
        WAITING("Waiting", AMBER),
        IDLE("Idle", GRAY),
        ERROR("Error", RED),
    }

    private fun String.brand(): Brand {
        val name = lowercase(Locale.ROOT)
        return when {
            "antigravity" in name || name == "agy" -> Brand.ANTIGRAVITY
            "codex" in name -> Brand.CODEX
            "claude" in name -> Brand.CLAUDE
            else -> Brand.TERMINAL
        }
    }

    private fun String.state(): State = when (lowercase(Locale.ROOT)) {
        "active", "running" -> State.RUNNING
        "waiting" -> State.WAITING
        "error", "failed" -> State.ERROR
        else -> State.IDLE
    }

    private fun sessionsFor(snapshot: TelemetrySnapshot): List<Session> = buildList {
        for (task in snapshot.tasks) {
            val metric = when {
                task.id.startsWith("auto-rex-") -> "${snapshot.rexBlockCount}B"
                task.progress != null -> "${task.progress.coerceIn(0, 100)}%"
                else -> task.detail
            }
            add(Session(task.agent, task.title.ifBlank { task.agent }, task.status, metric))
        }

        for (agent in snapshot.agents) {
            val brand = agent.name.brand()
            val represented = snapshot.tasks.any {
                it.agent.equals(agent.name, ignoreCase = true) ||
                    (brand != Brand.TERMINAL && it.agent.brand() == brand)
            }
            if (represented) continue

            val metric = when {
                agent.name.equals("Rex", ignoreCase = true) -> "${snapshot.rexBlockCount}B"
                agent.memMb > 0 -> "${agent.memMb}M"
                else -> "×${agent.instances}"
            }
            add(Session(agent.name, agent.name, agent.status, metric))
        }
    }

    private fun Double?.percent(): Double? =
        this?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)

    private class Face(private val canvas: Canvas) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }

        private val text = TextPaint(
            Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG
        ).apply {
            fontFeatureSettings = "'tnum'"
        }

        private val glow = BlurMaskFilter(7f, BlurMaskFilter.Blur.OUTER)
        private val path = Path()

        fun host(snapshot: TelemetrySnapshot?, disk: Double?, connection: Int) {
            val ram = snapshot?.memUsedPercent.percent()
            val cpu = snapshot?.cpuUsagePercent.percent()

            val ramColor = when {
                ram == null -> CYAN
                ram >= 92 -> RED
                ram >= 85 -> AMBER
                else -> CYAN
            }

            // Three mathematically concentric rounded squares (corner radius shrinks by ring pitch)
            roundedSquareRing(110f, 42f, ram, ramColor)
            roundedSquareRing(83f, 28f, cpu, GREEN)
            roundedSquareRing(56f, 16f, disk, VIOLET)
            pulseMark()

            dot(335f, 47f, connection)
            label(
                snapshot?.hostName.orEmpty().ifBlank { "FlipPulse" },
                357f, 56f, 274f, 27f, INK, semibold
            )
            refresh(665f, 47f, 30f)

            if (snapshot != null &&
                snapshot.memUsedGb.isFinite() && snapshot.memUsedGb >= 0 &&
                snapshot.memTotalGb.isFinite() && snapshot.memTotalGb > 0
            ) {
                val used = String.format(Locale.US, "%.1f", snapshot.memUsedGb)
                val total = String.format(Locale.US, "/%.0fG", snapshot.memTotalGb)
                reading("RAM", 126f, ramColor, used, total)
            } else {
                percentReading("RAM", 126f, ramColor, ram)
            }

            percentReading("CPU", 188f, GREEN, cpu)
            percentReading("DISK", 250f, VIOLET, disk)
        }

        private val segmentPath = Path()
        private val arcRect = RectF()

        /**
         * Builds a clockwise rounded-square path starting at 12 o'clock (top-center)
         * so progress sweeps cleanly from top-center around all 4 rounded corners.
         */
        private fun buildRoundedSquarePath(cx: Float, cy: Float, half: Float, cornerRadius: Float): Path {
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

        private fun roundedSquareRing(half: Float, cornerRadius: Float, value: Double?, tint: Int) {
            val x = 162f
            val y = 145f
            val fullPath = buildRoundedSquarePath(x, y, half, cornerRadius)
            val stroke = stroke(tint, 18f)

            // 16% tinted track
            stroke.alpha = 41
            canvas.drawPath(fullPath, stroke)

            if (value == null || value <= 0.0) return

            val measure = PathMeasure(fullPath, false)
            val totalLen = measure.length
            val stopLen = (totalLen * (value / 100.0)).toFloat().coerceIn(0f, totalLen)
            segmentPath.rewind()
            measure.getSegment(0f, stopLen, segmentPath, true)

            // Soft outer bloom, then crisp foreground stroke
            stroke.alpha = 46
            stroke.maskFilter = glow
            canvas.drawPath(segmentPath, stroke)

            stroke.maskFilter = null
            stroke.alpha = 255
            canvas.drawPath(segmentPath, stroke)
        }

        private fun percentReading(
            name: String,
            baseline: Float,
            tint: Int,
            value: Double?,
        ) {
            reading(
                name,
                baseline,
                tint,
                value?.roundToInt()?.toString() ?: "--",
                if (value == null) "" else "%"
            )
        }

        private fun reading(
            name: String,
            baseline: Float,
            tint: Int,
            value: String,
            unit: String,
        ) {
            label(
                name, 327f, baseline - 4f,
                76f, 23f, tint, semibold, tracking = .08f
            )

            val unitWidth = label(
                unit, 680f, baseline,
                120f, 30f, SECONDARY, right = true
            )

            val right = 680f - unitWidth - if (unit.isEmpty()) 0f else 4f
            val width = label(
                value, right, baseline,
                right - 417f, 50f, INK, right = true
            )

            dots(418f, right - width - 22f, baseline - 14f)
        }

        fun gauge(
            x: Float,
            brand: Brand,
            quota: Quota,
            sessions: List<Session>,
        ) {
            val right = x + 192f
            val remaining = quota.remainingPercent.percent()

            icon(brand, x, 292f, 29f)
            label(brand.label, x + 39f, 315f, 153f, 24f, INK, semibold)

            val value = remaining?.let { "${it.roundToInt()}%" } ?: "--"
            val width = label(value, x, 372f, 114f, 40f, INK)

            val detail = quota.subLabel.ifBlank {
                val active = sessions.count {
                    it.icon.brand() == brand && it.status.state() == State.RUNNING
                }
                when {
                    active > 0 -> "$active active"
                    remaining != null -> "left"
                    else -> "No data"
                }
            }

            label(
                detail, right, 370f,
                (right - x - width - 10f).coerceAtLeast(36f), 18f, SECONDARY, right = true
            )

            canvas.drawRoundRect(
                x, 392f, right, 400f,
                4f, 4f, fill(0xFF20242A.toInt())
            )

            if (remaining != null && remaining > 0) {
                val end = x + (192 * remaining / 100).toFloat()
                canvas.drawRoundRect(
                    x, 392f, end, 400f,
                    4f, 4f, fill(brand.tint)
                )
            }
        }

        fun processes(rows: List<Session>, hasSnapshot: Boolean) {
            val width = label(
                "SESSIONS", 40f, 442f,
                180f, 19f, SECONDARY, semibold, tracking = .14f
            )

            dots(60f + width, 680f, 435f)

            if (rows.isEmpty()) {
                val message = if (hasSnapshot) {
                    "No active sessions"
                } else {
                    "Waiting for first sync"
                }
                label(message, 40f, 496f, 640f, 25f, SECONDARY)
            }

            for (i in 0 until minOf(4, rows.size)) {
                val row = rows[i]
                val y = 474f + i * 41f
                val brand = row.icon.brand()
                val state = row.status.state()

                icon(brand, 42f, y - 13f, 26f)

                label(
                    row.title.ifBlank { brand.label },
                    86f, y + 9f, 406f, 24f, INK
                )

                dot(520f, y, state.tint)

                label(
                    row.metric.ifBlank { state.label },
                    680f, y + 8f, 138f, 22f, SECONDARY, right = true
                )
            }
        }

        fun syncPill(time: String, connection: Int) {
            canvas.drawRoundRect(
                40f, 658f, 252f, 716f,
                29f, 29f, fill(0xFF111519.toInt())
            )
            dot(69f, 687f, connection)
            label(time, 92f, 697f, 82f, 27f, INK)
            canvas.drawCircle(187f, 687f, 2.4f, fill(GRAY))
            refresh(219f, 687f, 24f)
        }

        private fun label(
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
            text.typeface = face
            text.textSize = size
            text.letterSpacing = tracking
            text.color = color
            text.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT

            val line = value.replace('\n', ' ').replace('\r', ' ').trim()
            val visible = TextUtils.ellipsize(
                line, text, maxWidth, TextUtils.TruncateAt.END
            ).toString()

            canvas.drawText(visible, x, baseline, text)
            return text.measureText(visible)
        }

        private fun fill(tint: Int): Paint = paint.apply {
            style = Paint.Style.FILL
            color = tint
        }

        private fun stroke(tint: Int, width: Float): Paint = paint.apply {
            style = Paint.Style.STROKE
            color = tint
            strokeWidth = width
        }

        private fun dot(x: Float, y: Float, tint: Int) {
            val p = fill(tint)
            p.alpha = 38
            canvas.drawCircle(x, y, 10f, p)
            p.alpha = 255
            canvas.drawCircle(x, y, 5.5f, p)
        }

        private fun dots(start: Float, end: Float, y: Float) {
            val p = fill(0xFF39404A.toInt())
            var x = start
            while (x <= end) {
                canvas.drawCircle(x, y, 1.5f, p)
                x += 10f
            }
        }

        private fun pulseMark() {
            path.rewind()
            path.moveTo(135f, 146f)
            path.lineTo(146f, 146f)
            path.lineTo(153f, 130f)
            path.lineTo(164f, 161f)
            path.lineTo(173f, 140f)
            path.lineTo(178f, 146f)
            path.lineTo(189f, 146f)
            canvas.drawPath(path, stroke(INK, 4.5f))
        }

        private fun refresh(x: Float, y: Float, size: Float) {
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(size / 24f, size / 24f)

            path.rewind()
            path.addArc(-9f, -9f, 9f, 9f, 10f, 318f)
            path.moveTo(8f, -10f)
            path.lineTo(8f, -4.5f)
            path.lineTo(2.5f, -4.5f)

            canvas.drawPath(path, stroke(SECONDARY, 2.3f))
            canvas.restore()
        }

        private fun icon(brand: Brand, x: Float, y: Float, size: Float) {
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(size / 32f, size / 32f)

            path.rewind()
            val tint = brand.tint

            when (brand) {
                Brand.ANTIGRAVITY -> {
                    path.moveTo(3f, 28f)
                    path.lineTo(13f, 5f)
                    path.quadTo(14.5f, 1.5f, 16f, 5f)
                    path.lineTo(26f, 28f)
                    canvas.drawPath(path, stroke(tint, 4f))

                    path.rewind()
                    path.moveTo(2f, 25f)
                    path.cubicTo(9f, 20f, 20f, 22f, 30f, 13f)
                    path.cubicTo(24f, 23f, 11f, 22f, 2f, 29f)
                    path.close()

                    path.moveTo(26f, 1f)
                    path.quadTo(26.8f, 6.2f, 32f, 7f)
                    path.quadTo(26.8f, 7.8f, 26f, 13f)
                    path.quadTo(25.2f, 7.8f, 20f, 7f)
                    path.quadTo(25.2f, 6.2f, 26f, 1f)

                    canvas.drawPath(path, fill(tint))
                }

                Brand.CODEX -> {
                    path.moveTo(16f, 2f)
                    path.lineTo(28.5f, 9f)
                    path.lineTo(28.5f, 23f)
                    path.lineTo(16f, 30f)
                    path.lineTo(3.5f, 23f)
                    path.lineTo(3.5f, 9f)
                    path.close()

                    path.moveTo(10f, 12f)
                    path.lineTo(14.5f, 16f)
                    path.lineTo(10f, 20f)
                    path.moveTo(17.5f, 20f)
                    path.lineTo(22f, 20f)

                    canvas.drawPath(path, stroke(tint, 3.6f))
                }

                Brand.CLAUDE -> {
                    path.moveTo(15f, 16f)
                    path.lineTo(12.8f, 1.8f)
                    path.lineTo(17.5f, .5f)
                    path.lineTo(17.5f, 16f)
                    path.close()

                    canvas.rotate(12f, 16f, 16f)
                    repeat(8) {
                        canvas.drawPath(path, fill(tint))
                        canvas.rotate(45f, 16f, 16f)
                    }
                }

                Brand.TERMINAL -> {
                    path.addRoundRect(
                        2f, 4f, 30f, 28f,
                        5f, 5f, Path.Direction.CW
                    )
                    path.moveTo(8f, 11f)
                    path.lineTo(13f, 16f)
                    path.lineTo(8f, 21f)
                    path.moveTo(17f, 21f)
                    path.lineTo(23f, 21f)

                    canvas.drawPath(path, stroke(tint, 2.8f))
                }
            }

            canvas.restore()
        }
    }
}
