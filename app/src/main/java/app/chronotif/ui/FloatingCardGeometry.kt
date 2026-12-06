// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

internal object FloatingCardGeometry {
    data class Bounds(val screenHeight: Int, val width: Int, val top: Int, val bottom: Int,
        val collapsedHeight: Int)

    fun calculate(w: Int, h: Int, margin: Int, sensorTop: Float?, statusTop: Int = 0): Bounds? {
        if (w <= margin * 4 || h <= margin * 8) return null
        val top = maxOf(h * 7 / 100, statusTop + margin)
        val bottom = minOf(h * 76 / 100, ((sensorTop ?: .72f) * h).toInt() - maxOf(margin, h / 50))
        if (bottom - top < margin * 4 || bottom <= h / 2) return null
        val collapsedHeight = minOf(h * 24 / 100, bottom - top)
        return Bounds(h, w - margin * 2, top, bottom, collapsedHeight)
    }
}
