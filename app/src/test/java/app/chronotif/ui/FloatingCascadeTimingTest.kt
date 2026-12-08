package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingCascadeTimingTest {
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
