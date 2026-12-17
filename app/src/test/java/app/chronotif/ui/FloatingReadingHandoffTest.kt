// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingReadingHandoffTest {
    @Test fun steadyHandoffUsesFortyPercentAfterGentleRamp() {
        val handoff = FloatingReadingHandoff(20f)
        assertEquals(6, handoff.transfer(20))
        assertEquals(40, handoff.transfer(100))
    }

    @Test fun tinyMovesAccumulateAndBatchingDoesNotChangeTravel() {
        val tiny = FloatingReadingHandoff(20f)
        val large = FloatingReadingHandoff(20f)
        val total = (1..120).sumOf { tiny.transfer(1) }
        assertEquals(large.transfer(120), total)
        assertEquals(46, total)
    }

    @Test fun reversedDirectionStartsFreshAndIsSymmetric() {
        val handoff = FloatingReadingHandoff(20f)
        assertEquals(46, handoff.transfer(120))
        assertEquals(-6, handoff.transfer(-20))
        assertEquals(-40, handoff.transfer(-100))
        handoff.reset()
        assertEquals(6, handoff.transfer(20))
    }

    @Test fun inheritedFlingIsSlowerAndCappedInBothDirections() {
        assertEquals(400f, FloatingReadingHandoff.flingVelocity(1000f, 1000f), .01f)
        assertEquals(-400f, FloatingReadingHandoff.flingVelocity(-1000f, 1000f), .01f)
        assertEquals(1000f, FloatingReadingHandoff.flingVelocity(6000f, 1000f), .01f)
        assertEquals(-1000f, FloatingReadingHandoff.flingVelocity(-6000f, 1000f), .01f)
        assertEquals(0f, FloatingReadingHandoff.flingVelocity(Float.NaN, 1000f), 0f)
    }
}
