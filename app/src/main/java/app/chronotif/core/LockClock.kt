// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

import kotlin.math.roundToInt

/**
 * Where the lock-screen view's clock rests and how big it is (ADR 0036), as plain numbers so the
 * real view and the preview in Settings place it by the same rule.
 */
object LockClock {
    /** Position 0 is the top, as the clock always was; 100 is the bottom of its room, above Tap to unlock. */
    const val POSITION_MAX = 100
    const val POSITION_DEFAULT = 0
    /** The slider moves in steps of 5%, fine enough to place it by eye. */
    const val POSITION_STEP = 5
    /** The least room left between a lowered clock and what rests under it, or the room's bottom. */
    const val CLEARANCE_DP = 24

    /** In sp, so it still grows with the system font size. 76 is the size it always had. */
    const val SIZE_MIN = 56
    const val SIZE_MAX = 120
    const val SIZE_DEFAULT = 76

    /**
     * How far below the top the clock (the date and the time together, [clockHeight] tall)
     * wants to rest in a room [roomHeight] tall, for [position] from 0 to [POSITION_MAX]. At the
     * most, its bottom stays [clearance] above the room's bottom.
     */
    fun wanted(position: Int, roomHeight: Int, clockHeight: Int, clearance: Int): Int {
        val p = position.coerceIn(0, POSITION_MAX) / POSITION_MAX.toFloat()
        val lowest = roomHeight - clearance - clockHeight
        return maxOf(0, (lowest * p).roundToInt())
    }

    /**
     * Where the clock rests: where it [wanted] to, or higher, so its bottom stays [clearance]
     * above [below], the top of whatever rests under it (the Pile, a player, a call). It never
     * goes above the top.
     */
    fun rest(wanted: Int, clockHeight: Int, below: Int, clearance: Int): Int =
        wanted.coerceAtMost(below - clearance - clockHeight).coerceAtLeast(0)
}
