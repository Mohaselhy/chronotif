// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingTopBoundaryFeedbackTest {
    @Test fun middleFoldRequiresFreshTopTouchOutsideReadingBody() {
        assertTrue(FloatingMainFoldGate.middleEligible(true, false))
        assertFalse(FloatingMainFoldGate.middleEligible(false, false))
        assertFalse(FloatingMainFoldGate.middleEligible(true, true))
        assertFalse(FloatingMainFoldGate.middleEligible(true, false, enabled = false))
        assertFalse(FloatingMainFoldGate.middleEligible(true, false, disabledGroupOrigin = true))
        assertTrue(FloatingMainFoldGate.middleEligible(true, false, enabled = true, disabledGroupOrigin = false))
        assertTrue(FloatingMainFoldGate.allows(true, true, false))
        assertFalse(FloatingMainFoldGate.longEnough(47f, 3f, 48f))
        assertTrue(FloatingMainFoldGate.longEnough(51f, 3f, 48f))
    }

    @Test fun twoPulsesOnlyAfterReturningFromBelow() {
        val f = FloatingTopBoundaryFeedback()
        assertEquals(0f, f.update(true, true, 0L, true), 0f)
        assertFalse(f.animating(0L))
        f.update(true, false, 20L, true)
        f.update(true, true, 100L, true)
        assertTrue(f.animating(100L))
        assertTrue(f.update(true, true, 220L, true) > .9f)
        assertEquals(0f, f.update(true, true, 360L, true), .001f)
        assertTrue(f.update(true, true, 520L, true) > .9f)
        assertEquals(0f, f.update(true, true, 700L, true), 0f)
        assertFalse(f.animating(900L))
        assertEquals(0f, f.update(true, true, 1000L, true), 0f)
    }

    @Test fun leavingBoundaryOrDisablingAnimationCancelsPulse() {
        val f = FloatingTopBoundaryFeedback()
        f.update(true, false, 0L, true)
        f.update(true, true, 20L, true)
        f.update(true, false, 40L, true)
        assertFalse(f.animating(40L))
        assertEquals(0f, f.update(true, true, 60L, false), 0f)
        assertFalse(f.animating(60L))
        f.update(true, false, 80L, true)
        f.update(true, true, 100L, true)
        f.update(false, false, 120L, true)
        assertFalse(f.animating(120L))
    }
}
