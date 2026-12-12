// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeClearPillTest {
    @Test fun onlyDeliberateLeftReleaseCommits() {
        assertTrue(SwipeClearPill.shouldCommit(-40f, 4f, 56f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(-12f, 0f, 56f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(40f, 0f, 56f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(-40f, 35f, 56f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(0f, 0f, 56f, 8f))
    }
}
