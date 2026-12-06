// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingCardAppearanceTest {
    private fun radius(shape: Int, height: Int, expanded: Boolean = false, width: Int = 320) =
        FloatingCardAppearance.radius(shape, 22f, 30f, 36f, width, height, expanded)

    @Test fun classicPreservesExistingRadius() { assertEquals(22f, radius(0, 100), 0f) }
    @Test fun roundedUsesSofterCorners() { assertEquals(30f, radius(1, 100), 0f) }
    @Test fun pillTracksCompactHeight() { assertEquals(40f, radius(2, 80), 0f); assertEquals(48f, radius(2, 120), 0f) }
    @Test fun tallCollapsedPillHasBoundedCorners() { assertEquals(48f, radius(2, 280), 0f) }
    @Test fun compactPillRetainsCapsuleEnds() { assertEquals(24f, radius(2, 48), 0f); assertEquals(48f, radius(2, 96), 0f) }
    @Test fun expandedPillKeepsReadableCorners() { assertEquals(36f, radius(2, 400, true), 0f) }
    @Test fun radiusNeverExceedsHalfOfSmallestDimension() { assertEquals(10f, radius(2, 200, width = 20), 0f) }
    @Test fun fontsPreserveDefaultAndClampSettings() {
        assertEquals(15f, FloatingCardAppearance.font(15f, 15), 0f)
        assertEquals(12f, FloatingCardAppearance.font(15f, 1), 0f)
        assertEquals(22f, FloatingCardAppearance.font(15f, 80), 0f)
    }
    @Test fun pillHasExtraPadding() { assertTrue(FloatingCardAppearance.padding(2) > FloatingCardAppearance.padding(0)) }
}
