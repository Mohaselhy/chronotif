package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingCardGeometryTest {
    @Test fun unknownSensorReservesLowerArea() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, null)!!
        assertTrue(g.bottom <= 1638)
        assertTrue(g.triggerY + g.triggerHeight <= g.bottom)
        assertTrue(g.top > 0)
    }
    @Test fun knownSensorIsNeverCovered() {
        val g = FloatingCardGeometry.calculate(1080, 2340, 36, .64f)!!
        assertTrue(g.bottom < (2340 * .64f).toInt())
    }
    @Test fun noSafeRoomMeansNoWindow() {
        assertNull(FloatingCardGeometry.calculate(1080, 2340, 36, .48f))
    }
}
