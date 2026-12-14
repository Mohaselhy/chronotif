package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerCloseHandoffTest {
    @Test fun clippedFaceCrossfadesOnlyAtVisibleFinalLanding() {
        assertTrue(FloatingInnerGroupTiming.canRevealFoldedFace(200f, 120, 100f, 700f))
        assertFalse(FloatingInnerGroupTiming.canRevealFoldedFace(60f, 120, 100f, 700f))
        assertFalse(FloatingInnerGroupTiming.canRevealFoldedFace(650f, 120, 100f, 700f))
        assertEquals(0f, FloatingInnerGroupTiming.foldedFaceAlpha(0f), .001f)
        assertEquals(0f, FloatingInnerGroupTiming.foldedFaceAlpha(.55f), .001f)
        assertEquals(.5f, FloatingInnerGroupTiming.foldedFaceAlpha(.775f), .001f)
        assertEquals(1f, FloatingInnerGroupTiming.foldedFaceAlpha(1f), .001f)
    }

    @Test fun upperSurvivorsRevealDuringCollapseOnlyWhenFinalPositionIsVisible() {
        assertTrue(FloatingInnerGroupTiming.upperRowWillBeVisible(-120f, 60, 180f, 100f, 700f))
        assertFalse(FloatingInnerGroupTiming.upperRowWillBeVisible(-120f, 60, 80f, 100f, 700f))
        assertFalse(FloatingInnerGroupTiming.upperRowWillBeVisible(-120f, 60, 900f, 100f, 700f))
        assertEquals(0f, FloatingInnerGroupTiming.upperRowReveal(30f, 60, 100f, 24f, .5f), .001f)
        assertEquals(.5f, FloatingInnerGroupTiming.upperRowReveal(52f, 60, 100f, 24f, .5f), .001f)
        assertEquals(1f, FloatingInnerGroupTiming.upperRowReveal(52f, 60, 100f, 24f, 1f), .001f)
    }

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
