package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingBoundaryFitTest {
    private val rows = (0..4).map { FloatingBoundaryFit.Row(it * 100, it * 100 + 90) }

    @Test fun restingBoundsTrimOnlyPartialFacesAtEitherEnd() {
        assertEquals(FloatingBoundaryFit.Bounds(0, 200),
            FloatingBoundaryFit.wholeRows(rows, 250, 0))
        assertEquals(FloatingBoundaryFit.Bounds(75, 285),
            FloatingBoundaryFit.wholeRows(rows, 290, 15))
        assertEquals(FloatingBoundaryFit.Bounds(75, 285),
            FloatingBoundaryFit.wholeRows(rows, 300, 15))
    }

    @Test fun restingBoundsKeepCompleteAndOversizedContentAccessible() {
        assertEquals(null, FloatingBoundaryFit.wholeRows(rows, 500, 0))
        assertEquals(null, FloatingBoundaryFit.wholeRows(
            listOf(FloatingBoundaryFit.Row(0, 300)), 150, 40))
        assertEquals(null, FloatingBoundaryFit.wholeRows(
            listOf(FloatingBoundaryFit.Row(0, 90), FloatingBoundaryFit.Row(100, 190)), 80, 60))
    }

    @Test fun nearbyGapCanAlignBothEdges() {
        assertEquals(100, FloatingBoundaryFit.target(rows, 190, 300, 113, 48))
        assertEquals(95, FloatingBoundaryFit.target(rows, 200, 290, 95, 48))
    }

    @Test fun impossibleOrDistantFitKeepsNaturalScroll() {
        assertEquals(115, FloatingBoundaryFit.target(rows, 145, 345, 115, 48))
        assertEquals(150, FloatingBoundaryFit.target(rows, 190, 300, 150, 20))
    }

    @Test fun absoluteEndpointsAndFittingContentRemainUnchanged() {
        assertEquals(0, FloatingBoundaryFit.target(rows, 190, 300, 0, 48))
        assertEquals(300, FloatingBoundaryFit.target(rows, 190, 300, 300, 48))
        assertEquals(0, FloatingBoundaryFit.target(rows, 500, 0, 0, 48))
    }
}
