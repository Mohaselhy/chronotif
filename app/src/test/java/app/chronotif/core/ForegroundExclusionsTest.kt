// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test

class ForegroundExclusionsTest {
    private val selected = setOf("camera", "video")
    @Test fun onlySelectedActivitySuppresses() {
        val state = ForegroundExclusions()
        assertFalse(state.suppresses(true, selected))
        state.observe("camera", true)
        assertTrue(state.suppresses(true, selected))
        assertFalse(state.suppresses(false, selected))
        state.observe("launcher", true)
        assertFalse(state.suppresses(true, selected))
    }
    @Test fun transientWindowDoesNotReplaceActivity() {
        val state = ForegroundExclusions()
        state.observe("video", true)
        state.observe("keyboard", false)
        assertTrue(state.suppresses(true, selected))
        state.observe("system", false, keyguard = true)
        assertFalse(state.suppresses(true, selected))
    }
    @Test fun resetAndSelectionChangesApplyImmediately() {
        val state = ForegroundExclusions()
        state.observe("camera", true)
        assertFalse(state.suppresses(true, emptySet()))
        assertTrue(state.suppresses(true, selected))
        state.reset()
        assertFalse(state.suppresses(true, selected))
    }
}
