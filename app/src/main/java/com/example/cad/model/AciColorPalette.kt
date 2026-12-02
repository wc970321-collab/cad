package com.example.cad.model

import androidx.compose.ui.graphics.Color

/**
 * Full AutoCAD Color Index (ACI 0..255) palette with background-adaptive contrast
 * for color index 7 (White on dark CAD canvas / Dark Charcoal on light paper).
 */
object AciColorPalette {

    private val basePalette: IntArray = IntArray(256) { idx ->
        when (idx) {
            0 -> 0xFFFFFFFF.toInt() // BYBLOCK
            1 -> 0xFFFF3B30.toInt() // Red
            2 -> 0xFFFFD60A.toInt() // Yellow
            3 -> 0xFF34C759.toInt() // Green
            4 -> 0xFF32ADE6.toInt() // Cyan
            5 -> 0xFF3B82F6.toInt() // Blue
            6 -> 0xFFE879F9.toInt() // Magenta
            7 -> 0xFFF8FAFC.toInt() // White/Black adaptive
            8 -> 0xFF64748B.toInt() // Dark Gray
            9 -> 0xFFCBD5E1.toInt() // Light Gray
            250 -> 0xFF334155.toInt()
            251 -> 0xFF475569.toInt()
            252 -> 0xFF64748B.toInt()
            253 -> 0xFF94A3B8.toInt()
            254 -> 0xFFCBD5E1.toInt()
            255 -> 0xFFF8FAFC.toInt()
            else -> computeExtendedAciRgb(idx)
        }
    }

    private fun computeExtendedAciRgb(index: Int): Int {
        if (index < 10 || index > 249) return 0xFFF8FAFC.toInt()
        val hueBucket = (index - 10) / 10 // 0..23
        val shade = (index - 10) % 10 // 0..9
        val hue = (hueBucket / 24.0f) * 360.0f
        val (sat, light) = when (shade) {
            0 -> 1.0f to 0.55f
            1 -> 0.50f to 0.72f
            2 -> 1.0f to 0.45f
            3 -> 0.50f to 0.60f
            4 -> 1.0f to 0.36f
            5 -> 0.50f to 0.48f
            6 -> 1.0f to 0.28f
            7 -> 0.50f to 0.38f
            8 -> 1.0f to 0.20f
            else -> 0.50f to 0.26f
        }
        return hslToArgb(hue, sat, light)
    }

    private fun hslToArgb(h: Float, s: Float, l: Float): Int {
        val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
        val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun resolveColor(
        colorIndex: Int,
        trueColor: Int?,
        darkBackground: Boolean
    ): Color {
        if (trueColor != null) {
            val r = (trueColor shr 16) and 0xFF
            val g = (trueColor shr 8) and 0xFF
            val b = trueColor and 0xFF
            // Invert pure black on dark background or pure white on light background for readability
            if (darkBackground && r < 24 && g < 24 && b < 24) {
                return Color(0xFFF1F5F9)
            }
            if (!darkBackground && r > 235 && g > 235 && b > 235) {
                return Color(0xFF0F172A)
            }
            return Color((0xFF shl 24) or (trueColor and 0x00FFFFFF))
        }

        val absIdx = kotlin.math.abs(colorIndex).coerceIn(0, 255)
        if (absIdx == 7 || absIdx == 255 || absIdx == 0) {
            return if (darkBackground) Color(0xFFF1F5F9) else Color(0xFF0F172A)
        }
        if (!darkBackground && absIdx == 2) {
            // Yellow is hard to read on bright white paper, deepen to rich ochre-amber
            return Color(0xFFB45309)
        }
        if (!darkBackground && absIdx == 3) {
            return Color(0xFF15803D)
        }
        if (!darkBackground && absIdx == 4) {
            return Color(0xFF0369A1)
        }
        return Color(basePalette[absIdx])
    }
}
