// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

internal object FloatingCardAppearance {
    fun padding(shape: Int): Int = when (shape) { 1 -> 18; 2 -> 22; else -> 14 }
    fun font(base: Float, size: Int): Float = (base + size.coerceIn(12, 22) - 15).coerceAtLeast(10f)

    /** Radius in pixels. Keep short capsules, but cap tall collapsed cards as well as expanded cards. */
    fun radius(shape: Int, classic: Float, rounded: Float, expandedPill: Float,
        width: Int, height: Int, expanded: Boolean): Float {
        val half = if (width > 0 && height > 0) minOf(width, height) / 2f else expandedPill
        val requested = when (shape) {
            1 -> rounded
            2 -> if (expanded) expandedPill else minOf(half, expandedPill * 4f / 3f)
            else -> classic
        }
        return minOf(requested, half).coerceAtLeast(0f)
    }
}
