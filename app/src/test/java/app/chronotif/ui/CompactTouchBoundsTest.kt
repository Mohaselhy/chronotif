// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CompactTouchBoundsTest {
    @Test
    fun bottomAlignedViewportLeavesEmptyUpperSurfaceUntouchable() {
        assertEquals(Rect(0, 580, 400, 800),
            StableExpandedSurface.compactTouchBounds(400, 800, 0, 580, 400, 220))
    }

    @Test
    fun inputBoundsAreClippedToTheFixedWindow() {
        assertEquals(Rect(0, 0, 400, 800),
            StableExpandedSurface.compactTouchBounds(400, 800, -5, -20, 420, 840))
    }

    @Test
    fun missingOrDisjointGeometryRetainsDefaultTouchHandling() {
        assertNull(StableExpandedSurface.compactTouchBounds(400, 800, 0, 800, 400, 0))
        assertNull(StableExpandedSurface.compactTouchBounds(400, 800, 0, 810, 400, 220))
    }
    @Test
    fun transitionRestoresFullInputBeforeReturningToIdleViewport() {
        val compact = StableExpandedSurface.compactTouchBounds(400, 800, 0, 580, 400, 220)
        assertEquals(Rect(0, 580, 400, 800),
            StableExpandedSurface.touchBounds(400, 800, compact))
        assertEquals(Rect(0, 0, 400, 800),
            StableExpandedSurface.touchBounds(400, 800, null))
        assertEquals(Rect(0, 580, 400, 800),
            StableExpandedSurface.touchBounds(400, 800, compact))
    }

}
