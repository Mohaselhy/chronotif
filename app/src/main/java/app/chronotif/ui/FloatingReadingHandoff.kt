// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import kotlin.math.abs

/** Resistance applies solely to unconsumed reading-body motion. Carry
 * fractional pixels so slow drags do not lose their movement. Integrate
 * the initial ramp so batched and individual touch samples agree. */
internal class FloatingReadingHandoff(rampPx: Float) {
    private val ramp = rampPx.toDouble().coerceAtLeast(1.0)
    private var direction = 0
    private var distance = 0.0
    private var remainder = 0.0

    fun reset() {
        direction = 0
        distance = 0.0
        remainder = 0.0
    }

    private fun integrated(x: Double): Double {
        val inside = x.coerceAtMost(ramp)
        return .25 * inside + .15 * inside * inside / (2.0 * ramp) +
            .4 * (x - inside)
    }

    fun transfer(unconsumed: Int): Int {
        if (unconsumed == 0) return 0
        val sign = if (unconsumed > 0) 1 else -1
        if (direction != sign) {
            reset()
            direction = sign
        }
        val next = distance + abs(unconsumed.toDouble())
        val exact = integrated(next) - integrated(distance) + remainder
        distance = next
        val pixels = exact.toInt()
        remainder = exact - pixels
        return pixels * direction
    }

    companion object {
        fun flingVelocity(velocity: Float, cap: Float): Float {
            if (!velocity.isFinite() || !cap.isFinite() || cap <= 0f) return 0f
            return (velocity * .4f).coerceIn(-cap, cap)
        }
    }
}
