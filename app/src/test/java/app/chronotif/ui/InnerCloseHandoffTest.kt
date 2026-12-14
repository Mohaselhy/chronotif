package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerCloseHandoffTest {
    @Test fun openingUsesFixedBottomAcrossShortAndFullHeightLayouts() {
        // A survivor's natural screen position remains the same if a
        // bottom-anchored viewport grows and the relative row moves equally.
        val before = FloatingInnerGroupTiming.anchoredOpeningTop(900f, 400, 120f)
        val after = FloatingInnerGroupTiming.anchoredOpeningTop(900f, 650, 370f)
        assertEquals(620f, before, .001f)
        assertEquals(before, after, .001f)
        // A newly inserted row genuinely above the old card can animate
        // from the original anchor without using a stale window origin.
        assertEquals(420f,
            FloatingInnerGroupTiming.anchoredOpeningTop(900f, 650, 170f), .001f)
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
