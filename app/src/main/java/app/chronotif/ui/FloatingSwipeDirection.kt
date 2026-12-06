// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import kotlin.math.abs

/** Direction is decided once per gesture; ambiguous diagonals favor reading. */
internal enum class FloatingSwipeDirection {
    UNDECIDED, HORIZONTAL, VERTICAL;

    companion object {
        fun choose(current: FloatingSwipeDirection, dx: Float, dy: Float, slop: Float): FloatingSwipeDirection {
            if (current != UNDECIDED) return current
            val x = abs(dx)
            val y = abs(dy)
            if (maxOf(x, y) <= slop) return UNDECIDED
            return if (x > y * 1.5f) HORIZONTAL else VERTICAL
        }
    }
}
