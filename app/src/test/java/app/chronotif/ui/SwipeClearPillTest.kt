// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeClearPillTest {
    @Test fun onlyDeliberateRightReleaseCommits() {
        assertTrue(SwipeClearPill.shouldCommit(70f, 4f, 128f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(12f, 0f, 128f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(-70f, 0f, 128f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(70f, 60f, 128f, 8f))
        assertFalse(SwipeClearPill.shouldCommit(0f, 0f, 56f, 8f))
    }
}
