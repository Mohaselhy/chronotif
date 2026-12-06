// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

internal object FloatingCardAppearance {
    fun padding(shape: Int): Int = when (shape) { 1 -> 18; 2 -> 22; else -> 14 }
    fun font(base: Float, size: Int): Float = (base + size.coerceIn(12, 22) - 15).coerceAtLeast(10f)

    /** Use measured content, not character count, for wrapped text and font sizes. */
    fun tallContent(expanded: Boolean, bodyLines: Int, extraLines: Boolean): Boolean =
        expanded || bodyLines >= 3 || extraLines

    /** Radius in pixels. Keep short capsules, but cap tall collapsed cards as well as expanded cards. */
    fun radius(shape: Int, classic: Float, rounded: Float, expandedPill: Float,
        width: Int, height: Int, expanded: Boolean): Float {
        val half = if (width > 0 && height > 0) minOf(width, height) / 2f else expandedPill
        val requested = when (shape) {
            1 -> rounded
            2 -> {
                // 80dp or less is a capsule; smoothly move to 28dp by 120dp.
                val shortHeight = expandedPill * 80f / 36f
                val tallHeight = expandedPill * 120f / 36f
                val tallRadius = expandedPill * 28f / 36f
                val fraction = ((height - shortHeight) / (tallHeight - shortHeight)).coerceIn(0f, 1f)
                if (expanded) tallRadius
                else if (height <= shortHeight) half
                else minOf(half, shortHeight / 2f + (tallRadius - shortHeight / 2f) * fraction)
            }
            else -> classic
        }
        return minOf(requested, half).coerceAtLeast(0f)
    }
}
