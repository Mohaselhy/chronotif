// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

/** Pixel-only geometry: expanding changes the window origin, not the circle's screen position. */
internal object CompactGeometry {
    data class Bounds(val left: Int, val top: Int, val width: Int, val height: Int,
        val buttonLeft: Int, val buttonTop: Int, val panelHeight: Int)

    fun calculate(w: Int, h: Int, size: Int, gap: Int, margin: Int,
        xPercent: Int, yPercent: Int, widthPercent: Int, heightPercent: Int,
        expanded: Boolean): Bounds {
        val safeMargin = margin.coerceAtMost((w - size).coerceAtLeast(0) / 2)
        val x = safeMargin + (w - size - safeMargin * 2).coerceAtLeast(0) * xPercent.coerceIn(0, 100) / 100
        val y = (h * yPercent.coerceIn(25, 72) / 100 - size / 2)
            .coerceIn(0, (h * 3 / 4 - size).coerceAtLeast(0))
        val ph = if (expanded) minOf(h * heightPercent / 100, (y - gap - margin).coerceAtLeast(0)) else 0
        if (ph <= 0) return Bounds(x, y, size, size, 0, 0, 0)
        val pw = (w * widthPercent / 100).coerceIn(size, w)
        val left = (x + size / 2 - pw / 2).coerceIn(0, w - pw)
        val top = y - gap - ph
        return Bounds(left, top, pw, ph + gap + size, x - left, y - top, ph)
    }
}
