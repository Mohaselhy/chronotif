package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerCloseHandoffTest {
    @Test fun fullyClippedUpperRowCannotFallDuringInnerClose() {
        assertTrue(FloatingInnerGroupTiming.hiddenAboveClosingGroup(1, 3, 20f, 60, 100f))
        assertEquals(0f, FloatingInnerGroupTiming.clippedCloseOffset(100f, 20f, 20f), .001f)
        assertEquals(-15f, FloatingInnerGroupTiming.clippedCloseOffset(-15f, 20f, 20f), .001f)
    }

    @Test fun visibleUpperRowsAndRowsInsideOrBelowKeepOriginalMovement() {
        assertFalse(FloatingInnerGroupTiming.hiddenAboveClosingGroup(1, 3, 60f, 60, 100f))
        assertFalse(FloatingInnerGroupTiming.hiddenAboveClosingGroup(3, 3, 20f, 60, 100f))
        assertFalse(FloatingInnerGroupTiming.hiddenAboveClosingGroup(4, 3, 20f, 60, 100f))
    }
    @Test fun centerGestureUsesFortyPercentAndReversedDirections() {
        assertFalse(FloatingInnerGroupTiming.centerSwipe(29f, 100f))
        assertTrue(FloatingInnerGroupTiming.centerSwipe(30f, 100f))
        assertTrue(FloatingInnerGroupTiming.centerSwipe(70f, 100f))
        assertFalse(FloatingInnerGroupTiming.centerSwipe(71f, 100f))
        assertEquals(-1, FloatingInnerGroupTiming.openUpDirection(-40f, 3f, 8f))
        assertEquals(0, FloatingInnerGroupTiming.openUpDirection(40f, 3f, 8f))
        assertEquals(1, FloatingInnerGroupTiming.closeDirection(40f, 3f, 8f))
        assertEquals(0, FloatingInnerGroupTiming.closeDirection(-40f, 3f, 8f))
        assertEquals(0, FloatingInnerGroupTiming.openUpDirection(-40f, 40f, 8f))
        assertEquals(0, FloatingInnerGroupTiming.closeDirection(40f, 40f, 8f))
    }
}
