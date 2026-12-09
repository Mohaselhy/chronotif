package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingCascadeTimingTest {
    @Test fun closingOnlyFrontRemainsVisibleAtHandoff() {
        assertEquals(1f, FloatingCascadeTiming.closingOpacity(1f, true), .001f)
        assertEquals(0f, FloatingCascadeTiming.closingOpacity(1f, false), .001f)
        assertEquals(1f, FloatingCascadeTiming.closingOpacity(0f, false), .001f)
    }

    @Test fun compactBottomCorrectionCompensatesWindowRelocation() {
        assertEquals(80f, FloatingCascadeTiming.bottomCorrection(1000f, 920f, 200f), .001f)
        assertEquals(-20f, FloatingCascadeTiming.bottomCorrection(1000f, 1020f, 200f), .001f)
        assertEquals(0f, FloatingCascadeTiming.bottomCorrection(1000f, 1000f, 200f), .001f)
        assertEquals(200f, FloatingCascadeTiming.bottomCorrection(1000f, 500f, 200f), .001f)
    }

    @Test fun collapseTargetsMeasuredCompactPositionRatherThanExpandedHeight() {
        assertEquals(840f, FloatingCascadeTiming.collapseTarget(1000f, 160f, 350f), .001f)
        assertEquals(650f, FloatingCascadeTiming.collapseTarget(1000f, null, 350f), .001f)
    }

    @Test fun frontCardRemainsOpaqueAndOtherRowsNeverDisappearCompletely() {
        for (step in 0..10) {
            val travel = step / 10f
            assertEquals(1f, FloatingCascadeTiming.opacity(travel, true), .001f)
            assertTrue(FloatingCascadeTiming.opacity(travel, false) >= .34f)
        }
    }

    @Test fun laterRowsStartLater() {
        assertTrue(FloatingCascadeTiming.delay(0) < FloatingCascadeTiming.delay(1))
        assertEquals(0f, FloatingCascadeTiming.progress(.04f, FloatingCascadeTiming.delay(1)), .001f)
        assertTrue(FloatingCascadeTiming.progress(.5f, FloatingCascadeTiming.delay(0)) >
            FloatingCascadeTiming.progress(.5f, FloatingCascadeTiming.delay(3)))
    }

    @Test fun everyRowFinishesTogetherAndDelayIsBounded() {
        for (i in 0..30) {
            val delay = FloatingCascadeTiming.delay(i)
            assertTrue(delay <= .33f)
            assertEquals(1f, FloatingCascadeTiming.progress(1f, delay), .001f)
        }
    }
}
