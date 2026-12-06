// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

internal object FloatingCardGeometry {
    data class Bounds(val screenHeight: Int, val width: Int, val top: Int, val bottom: Int,
        val collapsedHeight: Int)

    fun calculate(w: Int, h: Int, margin: Int, sensorTop: Float?, statusTop: Int = 0, navBottom: Int = 0, liftPercent: Int = 0): Bounds? {
        if (w <= margin * 4 || h <= margin * 8) return null
        val top = maxOf(h * 7 / 100, statusTop + margin)
        // Only a fitted or device-reported sensor allows the cards farther down.
        // Reserve the whole sensor area and a gap: never receive touches on its coordinates.
        val measured = sensorTop?.takeIf { it in 0.5f..1f }
        val safetyGap = maxOf(margin, h / 50)
        val safeBottom = minOf(h * (if (measured != null) 85 else 76) / 100,
            ((measured ?: .72f) * h).toInt() - safetyGap,
            h - navBottom.coerceAtLeast(0) - margin)
        val bottom = safeBottom - h * liftPercent.coerceIn(0, 12) / 100
        if (bottom - top < margin * 4 || bottom <= h / 2) return null
        val collapsedHeight = minOf(h * 24 / 100, bottom - top)
        return Bounds(h, w - margin * 2, top, bottom, collapsedHeight)
    }
}
