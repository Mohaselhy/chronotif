package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class GroupClearBottomAnchorTest {
    @Test fun preservesOriginalScrollWhileRealRowsStillFillViewport() {
        assertEquals(0, FloatingRemovalAnchor.groupClearScroll(1200, 1200, 600, 0))
        assertEquals(300, FloatingRemovalAnchor.groupClearScroll(1200, 950, 600, 300))
    }

    @Test fun advancesPastEmptyReserveAfterLargeGroupClear() {
        assertEquals(400, FloatingRemovalAnchor.groupClearScroll(1200, 800, 600, 0))
        assertEquals(600, FloatingRemovalAnchor.groupClearScroll(1200, 400, 600, 0))
    }

    @Test fun onlyStrandedFittingReserveNeedsRecovery() {
        org.junit.Assert.assertTrue(FloatingRemovalAnchor.strandedReserve(1200, 80, 600, 0))
        org.junit.Assert.assertTrue(FloatingRemovalAnchor.strandedReserve(1200, 400, 600, 300))
        org.junit.Assert.assertFalse(FloatingRemovalAnchor.strandedReserve(1200, 400, 600, 600))
        org.junit.Assert.assertFalse(FloatingRemovalAnchor.strandedReserve(1200, 900, 600, 0))
        org.junit.Assert.assertFalse(FloatingRemovalAnchor.strandedReserve(500, 500, 600, 0))
    }

    @Test fun fittingOrBottomAlignedListKeepsItsBottomAnchor() {
        assertEquals(0, FloatingRemovalAnchor.groupClearScroll(500, 300, 600, 0))
        assertEquals(600, FloatingRemovalAnchor.groupClearScroll(1200, 900, 600, 600))
        assertEquals(600, FloatingRemovalAnchor.groupClearScroll(1200, 100, 600, 600))
    }
}
