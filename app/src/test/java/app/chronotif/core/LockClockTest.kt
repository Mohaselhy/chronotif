// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

import org.junit.Assert.assertEquals
import org.junit.Test

class LockClockTest {
    @Test
    fun positionRunsFromTheTopToTheBottom() {
        assertEquals("0 is the top, as before", 0, LockClock.wanted(0, 1800, 300, 40))
        // At 100 the clock's bottom is the clearance above the room's: 1800 - 40 - 300.
        assertEquals(1460, LockClock.wanted(100, 1800, 300, 40))
        assertEquals(730, LockClock.wanted(50, 1800, 300, 40))
        assertEquals("out of range is clamped", 1460, LockClock.wanted(250, 1800, 300, 40))
        assertEquals("a room too small keeps it at the top", 0, LockClock.wanted(100, 200, 600, 40))
    }

    @Test
    fun theClockRisesToClearWhatRestsUnderIt() {
        assertEquals("room to spare: where it wanted", 500, LockClock.rest(500, 300, below = 1400, clearance = 40))
        assertEquals("a tall Pile: just above it", 360, LockClock.rest(500, 300, below = 700, clearance = 40))
        assertEquals("never above the top", 0, LockClock.rest(500, 300, below = 200, clearance = 40))
        assertEquals("at the top it stays there", 0, LockClock.rest(0, 300, below = 1400, clearance = 40))
    }

    @Test
    fun theDefaultsAreTheLookFromBefore() {
        assertEquals(0, LockClock.POSITION_DEFAULT)
        assertEquals(76, LockClock.SIZE_DEFAULT)
    }
}
