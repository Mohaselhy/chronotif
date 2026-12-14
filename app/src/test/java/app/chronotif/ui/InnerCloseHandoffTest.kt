package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerCloseHandoffTest {
    @Test fun expandedSurfaceKeepsFixedHeightAcrossContentChanges() {
        val atMost = android.view.View.MeasureSpec.AT_MOST
        val unspecified = android.view.View.MeasureSpec.UNSPECIFIED
        assertEquals(720, StableExpandedSurface.height(true, 720, atMost, 1000))
        assertEquals(720, StableExpandedSurface.height(true, 720, unspecified, 0))
        assertEquals(600, StableExpandedSurface.height(true, 720, atMost, 600))
        org.junit.Assert.assertNull(StableExpandedSurface.height(false, 720, atMost, 1000))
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
