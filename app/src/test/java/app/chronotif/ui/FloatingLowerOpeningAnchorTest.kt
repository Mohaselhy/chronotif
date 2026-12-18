// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingLowerOpeningAnchorTest {
    @Test fun upperAndFittingCardsKeepExistingOpening() {
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 600, 500, 650))
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 130, 100, 650))
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 80, 10, 650))
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 180, 100, 650))
    }

    @Test fun lowerOverflowingCardsUseBottomAnchor() {
        assertTrue(FloatingLowerOpeningAnchor.needsAnchor(80, 200, 25, 650))
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 200, 26, 650))
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 600, 200, 650))
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 600, 100, 650))
        assertTrue(FloatingLowerOpeningAnchor.needsAnchor(80, 180, 0, 650))
        assertTrue(FloatingLowerOpeningAnchor.needsAnchor(80, 180, -20, 650))
        assertFalse(FloatingLowerOpeningAnchor.needsAnchor(80, 180, -80, 650))
    }

    @Test fun fittingCardDoesNotRepositionWhenItAlreadyFits() {
        assertNull(FloatingLowerOpeningAnchor.visibleGap(80, 200, 300, 650, 650, 200, false))
        // Bottom-gravity wrapping already makes enough room in a short list.
        assertNull(FloatingLowerOpeningAnchor.visibleGap(80, 200, 20, 350, 650, 200, false))
    }

    @Test fun fittingOverflowMovesSmoothlyIntoViewAndReverses() {
        assertEquals(30, FloatingLowerOpeningAnchor.visibleGap(80, 300, 30, 650, 650, 80, false))
        assertEquals(15, FloatingLowerOpeningAnchor.visibleGap(80, 300, 30, 650, 650, 190, false))
        assertEquals(0, FloatingLowerOpeningAnchor.visibleGap(80, 300, 30, 650, 650, 300, false))
        assertEquals(15, FloatingLowerOpeningAnchor.visibleGap(80, 300, 30, 650, 650, 190, false))
        assertEquals(30, FloatingLowerOpeningAnchor.visibleGap(80, 300, 30, 650, 650, 80, false))
    }

    @Test fun topClippedCardBecomesFullyVisible() {
        assertEquals(600, FloatingLowerOpeningAnchor.visibleGap(80, 200, 600, 650, 650, 80, false))
        assertEquals(525, FloatingLowerOpeningAnchor.visibleGap(80, 200, 600, 650, 650, 140, false))
        assertEquals(450, FloatingLowerOpeningAnchor.visibleGap(80, 200, 600, 650, 650, 200, false))
    }

    @Test fun oversizedCardKeepsTopVisibleAndOverflowsBelow() {
        assertEquals(-250, FloatingLowerOpeningAnchor.visibleGap(80, 900, 25, 650, 650, 900, false))
        assertEquals(-250, FloatingLowerOpeningAnchor.visibleGap(80, 900, 25, 650, 650, 900, true))
        assertNull(FloatingLowerOpeningAnchor.visibleGap(80, 900, 570, 650, 650, 900, false))
    }

    @Test fun bottomTenthStillUsesFixedBottomWhenFeasible() {
        assertEquals(25, FloatingLowerOpeningAnchor.visibleGap(80, 200, 25, 650, 650, 140, true))
        assertEquals(25, FloatingLowerOpeningAnchor.visibleGap(80, 200, 25, 650, 650, 200, true))
        assertEquals(0, FloatingLowerOpeningAnchor.visibleGap(80, 200, 25, 650, 650, 200, false))
        assertEquals(0, FloatingLowerOpeningAnchor.visibleGap(80, 640, 25, 650, 650, 640, false))
        assertEquals(10, FloatingLowerOpeningAnchor.visibleGap(80, 640, 25, 650, 650, 640, true))
    }

    @Test fun gapStaysFixedOrProgressivelyRevealsClippedBottom() {
        assertEquals(24, FloatingLowerOpeningAnchor.gap(24, 80, 180, 130))
        assertEquals(-20, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 80))
        assertEquals(-10, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 130))
        assertEquals(0, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 180))
        assertEquals(-10, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 130))
        assertEquals(-20, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 80))
    }
}
