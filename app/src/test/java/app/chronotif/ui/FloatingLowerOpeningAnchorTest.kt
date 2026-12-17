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

    @Test fun gapStaysFixedOrProgressivelyRevealsClippedBottom() {
        assertEquals(24, FloatingLowerOpeningAnchor.gap(24, 80, 180, 130))
        assertEquals(-20, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 80))
        assertEquals(-10, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 130))
        assertEquals(0, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 180))
        assertEquals(-10, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 130))
        assertEquals(-20, FloatingLowerOpeningAnchor.gap(-20, 80, 180, 80))
    }
}
