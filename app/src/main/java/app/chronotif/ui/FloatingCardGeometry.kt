// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

internal object FloatingCardGeometry {
    data class Bounds(val screenHeight: Int, val width: Int, val top: Int, val bottom: Int,
        val collapsedHeight: Int)

    /** Fixed upper-media position, independent of notification count and expansion. */
    fun pinnedMediaTop(screen: Int, top: Int, bottom: Int, pillHeight: Int, gap: Int): Int {
        val latest = (bottom - pillHeight - gap - pillHeight).coerceAtLeast(top)
        return (screen * 36 / 100).coerceIn(top, latest)
    }

    fun calculate(w: Int, h: Int, margin: Int, sensorTop: Float?, statusTop: Int = 0, navBottom: Int = 0, liftPercent: Int = 0): Bounds? {
        if (w <= margin * 4 || h <= margin * 8) return null
        // Allow the expanded list to grow upward, but keep status bar and cutout clear.
        val top = maxOf(h * 4 / 100, statusTop.coerceAtLeast(0) + margin)
        // Only a fitted or device-reported sensor allows the cards farther down.
        // Reserve the whole sensor area and a gap: never receive touches on its coordinates.
        val measured = sensorTop?.takeIf { it in 0.5f..1f }
        val safetyGap = maxOf(margin, h / 50)
        val safeBottom = minOf(h * (if (measured != null) 90 else 76) / 100,
            ((measured ?: .72f) * h).toInt() - safetyGap,
            h - navBottom.coerceAtLeast(0) - margin)
        val bottom = safeBottom - h * liftPercent.coerceIn(0, 12) / 100
        if (bottom - top < margin * 4 || bottom <= h / 2) return null
        // Preserve the previous folded height even in a constrained viewport.
        val previousTop = maxOf(h * 7 / 100, statusTop + margin)
        val collapsedHeight = minOf(h * 42 / 100, bottom - maxOf(top, previousTop)).coerceAtLeast(1)
        return Bounds(h, w - margin * 2, top, bottom, collapsedHeight)
    }
}
