package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class CompactGeometryTest {
    @Test fun expandingAlwaysKeepsButtonFixedAndPanelAbove() {
        for (x in listOf(0, 50, 100)) for (y in listOf(25, 65, 72)) {
            val closed = CompactGeometry.calculate(1080, 2340, 144, 24, 48, x, y, 86, 42, false)
            val open = CompactGeometry.calculate(1080, 2340, 144, 24, 48, x, y, 86, 42, true)
            assertEquals(closed.left, open.left + open.buttonLeft)
            assertEquals(closed.top, open.top + open.buttonTop)
            assertTrue(open.panelHeight > 0)
            assertTrue(open.panelHeight < open.buttonTop)
            assertTrue(open.top >= 0)
            assertTrue(open.left >= 0 && open.left + open.width <= 1080)
            assertTrue(open.top + open.height <= 2340 * 3 / 4)
        }
    }
}
