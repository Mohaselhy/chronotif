// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

internal object FloatingCardGeometry {
    data class Bounds(val screenHeight: Int, val width: Int, val top: Int, val bottom: Int,
        val triggerWidth: Int, val triggerHeight: Int, val triggerY: Int)

    fun calculate(w: Int, h: Int, margin: Int, sensorTop: Float?): Bounds? {
        if (w <= margin * 4 || h <= margin * 8) return null
        val top = h * 25 / 100
        val bottom = minOf(h * 76 / 100, ((sensorTop ?: .72f) * h).toInt() - maxOf(margin, h / 50))
        val triggerHeight = minOf(h * 10 / 100, bottom - h / 2)
        if (bottom - top < margin * 4 || triggerHeight < margin * 2) return null
        val triggerY = minOf(h * 58 / 100 - triggerHeight / 2, bottom - triggerHeight)
        return Bounds(h, w - margin * 2, top, bottom, w * 46 / 100, triggerHeight, triggerY)
    }
}
