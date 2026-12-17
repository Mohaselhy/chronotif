// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

/** Drawing-only feedback. A genuine return from below arms exactly two pulses. */
internal class FloatingTopBoundaryFeedback {
    private var away = false
    private var startedAt: Long? = null

    fun reset() {
        away = false
        startedAt = null
    }

    fun update(eligible: Boolean, atTop: Boolean, now: Long, animate: Boolean): Float {
        if (!eligible) { reset(); return 0f }
        if (!atTop) { away = true; startedAt = null; return 0f }
        if (away) {
            away = false
            startedAt = if (animate) now else null
        }
        if (!animate) { startedAt = null; return 0f }
        val start = startedAt ?: return 0f
        val elapsed = (now - start).coerceAtLeast(0L)
        if (elapsed >= DURATION) { startedAt = null; return 0f }
        val phase = elapsed % PERIOD
        return if (phase >= ACTIVE) 0f else
            kotlin.math.sin(Math.PI * phase.toDouble() / ACTIVE).toFloat().coerceIn(0f, 1f)
    }

    fun animating(now: Long): Boolean = startedAt?.let { now - it < DURATION } == true

    private companion object {
        const val PERIOD = 300L
        const val ACTIVE = 240L
        const val DURATION = 2 * PERIOD
    }
}
