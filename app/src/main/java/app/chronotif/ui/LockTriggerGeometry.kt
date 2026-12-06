// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

/** A visible gesture zone near the centre, bounded away from keyguard navigation and fingerprint. */
internal object LockTriggerGeometry {
    data class Bounds(val x: Int, val y: Int, val width: Int, val height: Int)
    fun calculate(w: Int, h: Int, margin: Int, fingerprintTop: Float?,
        xPercent: Int, yPercent: Int, widthPercent: Int, heightPercent: Int): Bounds? {
        if (w <= 2 * margin || h <= 0) return null
        val top = h * 40 / 100
        // Unknown sensor position: conservatively reserve everything below 70%.
        val bottom = minOf(h * 77 / 100,
            ((fingerprintTop ?: .72f) * h).toInt() - maxOf(margin, h / 50))
        if (bottom - top < margin * 3) return null
        val width = (w * widthPercent.coerceIn(20, 60) / 100).coerceAtMost(w - 2 * margin)
        val height = (h * heightPercent.coerceIn(12, 36) / 100).coerceAtMost(bottom - top)
        if (width <= 0 || height <= 0) return null
        val x = ((w - width) * xPercent.coerceIn(10, 90) / 100).coerceIn(margin, w - margin - width)
        val y = (h * yPercent.coerceIn(45, 72) / 100 - height / 2).coerceIn(top, bottom - height)
        return Bounds(x, y, width, height)
    }
}
