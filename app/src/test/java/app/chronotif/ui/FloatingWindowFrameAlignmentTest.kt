package app.chronotif.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingWindowFrameAlignmentTest {
    @Test fun alignedGrowthAndShrinkNeverDelayDrawing() {
        val guard = FloatingWindowFrameAlignment()
        assertTrue(guard.shouldDraw(200, 2700))
        assertTrue(guard.shouldDraw(500, 2700))
        assertTrue(guard.shouldDraw(300, 2701))
        assertTrue(guard.shouldDraw(200, 2700))
    }

    @Test fun mismatchedResizeDefersOnceThenAllowsDrawing() {
        val guard = FloatingWindowFrameAlignment()
        assertTrue(guard.shouldDraw(200, 2700))
        assertFalse(guard.shouldDraw(400, 2900))
        assertTrue(guard.shouldDraw(450, 2950))
        assertTrue(guard.shouldDraw(500, 3000))
        assertTrue(guard.shouldDraw(500, 2700))
        assertFalse(guard.shouldDraw(350, 2550))
        assertTrue(guard.shouldDraw(350, 2700))
    }

    @Test fun unchangedHeightAndNewAttachmentRemainVisible() {
        val guard = FloatingWindowFrameAlignment()
        assertTrue(guard.shouldDraw(0, 0))
        assertTrue(guard.shouldDraw(200, 2700))
        assertTrue(guard.shouldDraw(200, 2750))
        guard.reset()
        assertTrue(guard.shouldDraw(300, 2500))
        assertTrue(guard.shouldDraw(400, 2500))
    }
}
