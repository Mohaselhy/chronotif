// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingSwipeDirectionTest {
    private val u = FloatingSwipeDirection.UNDECIDED
    private val h = FloatingSwipeDirection.HORIZONTAL
    private val v = FloatingSwipeDirection.VERTICAL
    @Test fun smallMovementRemainsTapCandidate() {
        assertEquals(u, FloatingSwipeDirection.choose(u, 5f, 6f, 8f))
    }
    @Test fun leftAndRightBothDismiss() {
        assertEquals(h, FloatingSwipeDirection.choose(u, -30f, 4f, 8f))
        assertEquals(h, FloatingSwipeDirection.choose(u, 30f, -4f, 8f))
    }
    @Test fun verticalAndDiagonalRemainReading() {
        assertEquals(v, FloatingSwipeDirection.choose(u, 5f, 30f, 8f))
        assertEquals(v, FloatingSwipeDirection.choose(u, 20f, 20f, 8f))
    }
    @Test fun directionCannotChangeMidGesture() {
        assertEquals(v, FloatingSwipeDirection.choose(v, 200f, 10f, 8f))
        assertEquals(h, FloatingSwipeDirection.choose(h, 10f, 200f, 8f))
    }
}
