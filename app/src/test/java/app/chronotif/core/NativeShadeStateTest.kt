// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test
import app.chronotif.core.NativeShadeState.Pane

class NativeShadeStateTest {
    @Test fun shadeAndQuickSettingsSuppressUntilLockReturns() {
        val s = NativeShadeState()
        assertFalse(s.open)
        s.observe(Pane.SHADE)
        assertTrue(s.open)
        s.observe(Pane.QUICK_SETTINGS)
        s.observe(Pane.SHADE, disappeared = true)
        assertTrue(s.open)
        s.observe(Pane.LOCK)
        assertFalse(s.open)
    }
    @Test fun disappearingPaneAndUnknownEvents() {
        val s = NativeShadeState()
        s.observe(Pane.QUICK_SETTINGS)
        s.observe(Pane.UNKNOWN)
        assertTrue(s.open)
        s.observe(Pane.QUICK_SETTINGS, disappeared = true)
        assertFalse(s.open)
    }
    @Test fun actionAvailabilityIsNotRequiredOnKeyguard() {
        val s = NativeShadeState()
        s.observe(Pane.SHADE)
        s.systemAction(false)
        assertTrue(s.open)
        s.reset()
        s.systemAction(true)
        assertTrue(s.open)
        s.systemAction(false)
        assertFalse(s.open)
        s.observe(Pane.SHADE)
        s.reset()
        assertFalse(s.open)
    }
    @Test fun explicitShadeAndActionSignalsAreIndependent() {
        val s = NativeShadeState()
        s.observe(NativeShadeState.explicitClass("com.android.systemui.shade.NotificationShadePanel"))
        assertTrue(s.open)
        s.systemAction(true)
        s.observe(Pane.LOCK)
        assertTrue(s.open)
        s.systemAction(false)
        assertFalse(s.open)
    }
    @Test fun genericSystemUiClassesAreNotTreatedAsOpenShade() {
        assertEquals(Pane.UNKNOWN, NativeShadeState.explicitClass("android.widget.FrameLayout"))
        assertEquals(Pane.UNKNOWN, NativeShadeState.explicitClass("com.android.systemui.shade.NotificationShadeWindowView"))
        assertEquals(Pane.QUICK_SETTINGS, NativeShadeState.explicitClass("com.android.systemui.qs.SecQSPanel"))
        assertEquals(Pane.LOCK, NativeShadeState.explicitClass("com.android.keyguard.KeyguardStatusView"))
    }
}
