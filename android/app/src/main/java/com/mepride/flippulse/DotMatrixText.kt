package com.mepride.flippulse

import android.graphics.Canvas
import android.graphics.Paint
import java.util.Locale

enum class CoverTheme(val id: String, val chipLabel: String, val displayName: String) {
    NOTHING_DOT("nothing", "C · DOT", "Nothing Dot (C)"),
    CRT_TERMINAL("crt", "F · CRT", "CRT Terminal (F)"),
    E_INK_PIXEL("eink", "G · E-INK", "E-Ink Pixel (G)"),
    APPLE_GLASS("glass", "B · GLASS", "Apple Glass (B)");

    fun next(): CoverTheme {
        val list = entries
        return list[(ordinal + 1) % list.size]
    }

    companion object {
        fun fromId(id: String?): CoverTheme =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: NOTHING_DOT
    }
}

/**
 * Crisp 5x7 dot-matrix / pixel-matrix vector glyph renderer for Nothing OS (dots)
 * and Retro CRT / E-Ink (crisp squares). Zero external font files needed.
 */
object DotMatrixText {

    private val GLYPHS: Map<Char, IntArray> = mapOf(
        '0' to intArrayOf(0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110),
        '1' to intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110),
        '2' to intArrayOf(0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111),
        '3' to intArrayOf(0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110),
        '4' to intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010),
        '5' to intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110),
        '6' to intArrayOf(0b00110, 0b01000, 0b10000, 0b11110, 0b10001, 0b10001, 0b01110),
        '7' to intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000),
        '8' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110),
        '9' to intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100),
        'A' to intArrayOf(0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001),
        'B' to intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110),
        'C' to intArrayOf(0b01110, 0b10001, 0b10000, 0b10000, 0b10000, 0b10001, 0b01110),
        'D' to intArrayOf(0b11100, 0b10010, 0b10001, 0b10001, 0b10001, 0b10010, 0b11100),
        'E' to intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111),
        'F' to intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000),
        'G' to intArrayOf(0b01110, 0b10001, 0b10000, 0b10111, 0b10001, 0b10001, 0b01110),
        'H' to intArrayOf(0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001),
        'I' to intArrayOf(0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110),
        'J' to intArrayOf(0b00111, 0b00010, 0b00010, 0b00010, 0b10010, 0b10010, 0b01100),
        'K' to intArrayOf(0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001),
        'L' to intArrayOf(0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111),
        'M' to intArrayOf(0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001),
        'N' to intArrayOf(0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001),
        'O' to intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110),
        'P' to intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10000, 0b10000, 0b10000),
        'Q' to intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10101, 0b10010, 0b01101),
        'R' to intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001),
        'S' to intArrayOf(0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110),
        'T' to intArrayOf(0b11111, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100),
        'U' to intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110),
        'V' to intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01010, 0b00100),
        'W' to intArrayOf(0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b11011, 0b10001),
        'X' to intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b01010, 0b10001, 0b10001),
        'Y' to intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b00100, 0b00100, 0b00100),
        'Z' to intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b10000, 0b11111),
        '.' to intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b01100, 0b01100),
        ':' to intArrayOf(0b00000, 0b00100, 0b00100, 0b00000, 0b00100, 0b00100, 0b00000),
        '/' to intArrayOf(0b00001, 0b00010, 0b00010, 0b00100, 0b01000, 0b01000, 0b10000),
        '%' to intArrayOf(0b11001, 0b11010, 0b00010, 0b00100, 0b01000, 0b01011, 0b10011),
        '-' to intArrayOf(0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000),
        '>' to intArrayOf(0b10000, 0b01000, 0b00100, 0b00010, 0b00100, 0b01000, 0b10000),
        '[' to intArrayOf(0b01110, 0b01000, 0b01000, 0b01000, 0b01000, 0b01000, 0b01110),
        ']' to intArrayOf(0b01110, 0b00010, 0b00010, 0b00010, 0b00010, 0b00010, 0b01110),
        ' ' to intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000),
    )

    private fun charCols(ch: Char): Int = when (ch) {
        ' ' -> 3
        '.', ':' -> 3
        else -> 5
    }

    fun measureWidth(text: String, pitch: Float, charGap: Float = pitch * 1.4f): Float {
        if (text.isEmpty()) return 0f
        val upper = text.uppercase(Locale.US)
        var total = 0f
        for (i in upper.indices) {
            total += charCols(upper[i]) * pitch
            if (i < upper.lastIndex) total += charGap
        }
        return total
    }

    fun draw(
        canvas: Canvas,
        text: String,
        x: Float,
        top: Float,
        pitch: Float,
        dotRadius: Float,
        paint: Paint,
        alignRight: Boolean = false,
        charGap: Float = pitch * 1.4f,
        squarePixels: Boolean = false,
    ) {
        val upper = text.uppercase(Locale.US)
        var cursorX = if (alignRight) x - measureWidth(upper, pitch, charGap) else x
        for (i in upper.indices) {
            val ch = upper[i]
            val rows = GLYPHS[ch] ?: GLYPHS['-']!!
            val cols = charCols(ch)
            val colOffset = if (cols == 3) 1 else 0
            for (r in 0 until 7) {
                val bits = rows[r]
                for (c in 0 until cols) {
                    val bitIdx = 4 - (c + colOffset)
                    if (((bits shr bitIdx) and 1) == 1) {
                        val cx = cursorX + c * pitch + dotRadius
                        val cy = top + r * pitch + dotRadius
                        if (squarePixels) {
                            canvas.drawRect(
                                cx - dotRadius,
                                cy - dotRadius,
                                cx + dotRadius,
                                cy + dotRadius,
                                paint
                            )
                        } else {
                            canvas.drawCircle(cx, cy, dotRadius, paint)
                        }
                    }
                }
            }
            cursorX += cols * pitch + charGap
        }
    }
}
