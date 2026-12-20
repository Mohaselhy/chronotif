package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingRecentIconsTest {
    @Test fun tenIconsFitBesideMediaWhenSpacePermits() {
        assertEquals(10 to 18, FloatingRecentIcons.fit(240, 10, 8, 3, 18, 12))
    }

    @Test fun narrowSpaceShrinksIconsBeforeReducingCount() {
        assertEquals(10 to 13, FloatingRecentIcons.fit(175, 10, 8, 3, 18, 12))
        assertEquals(7 to 12, FloatingRecentIcons.fit(120, 10, 8, 3, 18, 12))
    }

    @Test fun neverAddsMoreThanTenOrDrawsOutsideAvailableSpace() {
        assertEquals(10 to 18, FloatingRecentIcons.fit(600, 20, 8, 3, 18, 12))
        assertEquals(0 to 0, FloatingRecentIcons.fit(20, 10, 8, 3, 18, 12))
        assertEquals(0 to 0, FloatingRecentIcons.fit(240, 0, 8, 3, 18, 12))
    }
}
