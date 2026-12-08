package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingCardGeometryTest {
    @Test fun unknownSensorReservesLowerArea() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, null)!!
        assertTrue(g.bottom <= 1638)
        assertTrue(g.collapsedHeight < g.bottom - g.top)
        assertTrue(g.top <= 2340 / 10)
        assertTrue(g.bottom - g.top > 2340 / 2)
        assertTrue(g.top > 0)
    }
    @Test fun expandedViewportGrowsUpwardWithoutMovingBottomOrFoldedHeight() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, .86f)!!
        assertEquals(93, g.top)
        assertEquals((2340 * .86f).toInt() - 46, g.bottom)
        assertEquals(2340 * 42 / 100, g.collapsedHeight)
    }
    @Test fun statusBarIsReserved() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, .85f, 200)!!
        assertEquals(236, g.top)
    }
    @Test fun measuredLowerSensorAllowsLowerStack() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, .86f)!!
        assertTrue(g.bottom > 2340 * 76 / 100)
        assertTrue(g.bottom <= (2340 * .86f).toInt() - 46)
    }
    @Test fun navigationInsetIsReserved() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, .90f, 0, 500)!!
        assertTrue(g.bottom <= 2340 - 500 - 36)
    }
    @Test fun liftOnlyMovesCardsAwayFromSensor() {
        val base = FloatingCardGeometry.calculate(1080, 2340, 36, .86f)!!
        val lifted = FloatingCardGeometry.calculate(1080, 2340, 36, .86f, liftPercent = 5)!!
        val negative = FloatingCardGeometry.calculate(1080, 2340, 36, .86f, liftPercent = -5)!!
        assertEquals(base.bottom - 117, lifted.bottom)
        assertEquals(base.bottom, negative.bottom)
    }
    @Test fun measuredLowSensorAllowsOriginalLowerPlacement() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, .94f)!!
        assertTrue(g.bottom > 2340 * 85 / 100)
        assertTrue(g.bottom <= (2340 * .94f).toInt() - 46)
        assertTrue(g.collapsedHeight <= g.bottom - g.top)
    }
    @Test fun knownSensorIsNeverCovered() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, .64f)!!
        assertTrue(g.bottom < (2340 * .64f).toInt())
    }
    @Test fun noSafeRoomMeansNoWindow() {
        assertNull(FloatingCardGeometry.calculate(1080, 2340, 36, .50f))
    }
}
