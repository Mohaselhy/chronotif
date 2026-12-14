package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerCloseHandoffTest {
    @Test fun innerCloseCanDrawImmediatelyOnlyWithValidatedGeometry() {
        assertTrue(FloatingRemovalAnchor.innerHandoffReady(true, false, true, true, true))
        assertFalse(FloatingRemovalAnchor.innerHandoffReady(false, false, true, true, true))
        assertFalse(FloatingRemovalAnchor.innerHandoffReady(true, true, true, true, true))
        assertFalse(FloatingRemovalAnchor.innerHandoffReady(true, false, false, true, true))
        assertFalse(FloatingRemovalAnchor.innerHandoffReady(true, false, true, false, true))
        assertFalse(FloatingRemovalAnchor.innerHandoffReady(true, false, true, true, false))
    }

    @Test fun surfaceKeepsFixedHeightAcrossCompactAndExpandedTransitions() {
        val atMost = android.view.View.MeasureSpec.AT_MOST
        val unspecified = android.view.View.MeasureSpec.UNSPECIFIED
        assertEquals(720, StableExpandedSurface.height(720, atMost, 1000))
        assertEquals(720, StableExpandedSurface.height(720, unspecified, 0))
        assertEquals(600, StableExpandedSurface.height(720, atMost, 600))
        assertEquals(720, StableExpandedSurface.height(720, android.view.View.MeasureSpec.EXACTLY, 720))
    }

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
}
