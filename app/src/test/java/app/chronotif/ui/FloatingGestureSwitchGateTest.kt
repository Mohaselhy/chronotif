package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingGestureSwitchGateTest {
    @Test fun disabledGestureCannotClaimOrContinueEvenOnMatchingTouch() {
        assertFalse(FloatingGestureSwitchGate.accepts(10L, 10L, false))
        assertTrue(FloatingGestureSwitchGate.accepts(10L, 10L, true))
        assertFalse(FloatingGestureSwitchGate.accepts(10L, 10L, false))
    }

    @Test fun laterTouchCannotReusePreviousGestureCapture() {
        assertFalse(FloatingGestureSwitchGate.accepts(10L, 20L, true))
        assertFalse(FloatingGestureSwitchGate.accepts(null, 20L, true))
        assertTrue(FloatingGestureSwitchGate.accepts(20L, 20L, true))
    }

    @Test fun middleFoldOffDoesNotRemoveSideFoldEligibility() {
        assertFalse(FloatingMainFoldGate.middleEligible(true, false, enabled = false))
        assertTrue(FloatingMainFoldGate.allows(true, true, false))
    }
}
