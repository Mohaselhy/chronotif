package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingRecentIconsTest {
    @Test fun smallerIconsShareCardFacingEdge() {
        assertEquals(100, FloatingRecentIcons.alignedTop(100, 56, 28, true))
        assertEquals(128, FloatingRecentIcons.alignedTop(100, 56, 28, false))
        assertEquals(-20, FloatingRecentIcons.alignedTop(-20, 56, 28, true))
    }

    @Test fun miniatureCornersKeepCardProportionsRatherThanSemicircles() {
        for (shape in 0..3) {
            val reference = FloatingCardAppearance.radius(shape, 22f, 30f, 36f, 300, 120, false)
            assertEquals(reference / 120f * 28f, FloatingRecentIcons.miniatureRadius(shape, 28f), .001f)
            org.junit.Assert.assertTrue(FloatingRecentIcons.miniatureRadius(shape, 28f) < 14f)
        }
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
