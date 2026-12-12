// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SwipeClearPillTest {
    @Test fun onlyDeliberateHorizontalReleaseCommits() {
        assertEquals(1, FloatingActionPills.swipeDirection(40f, 4f, 48f, 8f))
        assertEquals(-1, FloatingActionPills.swipeDirection(-40f, 4f, 48f, 8f))
        assertEquals(0, FloatingActionPills.swipeDirection(12f, 0f, 48f, 8f))
        assertEquals(0, FloatingActionPills.swipeDirection(40f, 35f, 48f, 8f))
        assertEquals(0, FloatingActionPills.swipeDirection(0f, 0f, 48f, 8f))
        assertEquals(0, FloatingActionPills.swipeDirection(40f, 0f, 80f, 8f))
        assertEquals(1, FloatingActionPills.swipeDirection(60f, 5f, 80f, 8f))
        assertEquals(-1, FloatingActionPills.swipeDirection(-60f, 5f, 80f, 8f))
        assertEquals(.25f, FloatingActionPills.swipeProgress(36f, 144f), .001f)
        assertEquals(.5f, FloatingActionPills.swipeProgress(-72f, 144f), .001f)
        assertEquals(1f, FloatingActionPills.swipeProgress(200f, 144f), .001f)
        assertEquals(0f, FloatingActionPills.swipeProgress(0f, 144f), .001f)
    }
}
