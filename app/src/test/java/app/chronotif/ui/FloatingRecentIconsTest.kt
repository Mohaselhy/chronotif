package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingRecentIconsTest {
    @Test fun smallerIconsShareMediaVerticalCenter() {
        assertEquals(114, FloatingRecentIcons.centeredTop(100, 56, 28))
        assertEquals(100, FloatingRecentIcons.centeredTop(100, 28, 28))
        assertEquals(-6, FloatingRecentIcons.centeredTop(-20, 56, 28))
    }

    @Test fun runningIconsSurviveCollapsedAndExpandedRowMembership() {
        val normal = listOf("chat", "download")
        val running = listOf("termux")
        assertEquals(setOf("chat", "download", "termux"),
            FloatingRecentIcons.representedKeys(normal, running))
        assertEquals(FloatingRecentIcons.representedKeys(normal, running),
            FloatingRecentIcons.representedKeys(normal + running, running))
    }

    @Test fun capsuleWidthMorphHasExactEndpointsAndSmoothMidpoint() {
        assertEquals(100, FloatingRecentIcons.morphWidth(100, 120, 0))
        assertEquals(110, FloatingRecentIcons.morphWidth(100, 120, 90))
        assertEquals(120, FloatingRecentIcons.morphWidth(100, 120, 180))
        assertEquals(110, FloatingRecentIcons.morphWidth(120, 100, 90))
        assertEquals(100, FloatingRecentIcons.morphWidth(120, 100, 500))
    }

    @Test fun integratedBadgeLeavesRoomForTenSmallerIcons() {
        val badgeReserve = 16 + 2
        assertEquals(10 to 16, FloatingRecentIcons.fit(208 - badgeReserve, 10, 6, 2, 16, 11))
        assertEquals(10 to 13, FloatingRecentIcons.fit(180 - badgeReserve, 10, 6, 2, 16, 11))
        assertEquals(0 to 0, FloatingRecentIcons.fit(35 - badgeReserve, 10, 6, 2, 16, 11))
    }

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
