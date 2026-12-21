// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test

class CredentialWindowGuardTest {
    private val system = "com.android.systemui"

    @Test fun nativeCredentialClassesSuppress() {
        for (name in listOf("KeyguardPINView", "KeyguardSecPINView",
            "KeyguardPasswordView", "KeyguardSecPasswordView",
            "KeyguardPatternView", "KeyguardSecPatternView", "KeyguardBouncer")) {
            val guard = CredentialWindowGuard()
            assertTrue(name, guard.observe(system, "com.android.keyguard.$name", true))
            assertTrue(name, guard.active)
        }
    }

    @Test fun genericWindowsCannotClearCredentialGuard() {
        val guard = CredentialWindowGuard()
        guard.observe(system, "com.android.keyguard.KeyguardSecPINView", true)
        for (name in listOf("KeyguardHostView", "KeyguardRootView", "KeyguardStatusBarView",
            "android.widget.FrameLayout", "NotificationShadeWindowView")) {
            assertFalse(guard.observe(system, name, true))
            assertTrue(guard.active)
        }
        assertFalse(guard.observe("other.app", "KeyguardClockSwitch", true))
        assertTrue(guard.active)
    }

    @Test fun explicitLockReturnOrUnlockClearsGuard() {
        val guard = CredentialWindowGuard()
        guard.observe(system, "KeyguardSecPINView", true)
        assertTrue(guard.observe(system, "KeyguardClockSwitch", true))
        assertFalse(guard.active)
        guard.observe(system, "KeyguardPasswordView", true)
        assertTrue(guard.observe("other.app", "MainActivity", false))
        assertFalse(guard.active)
    }

    @Test fun onlyExplicitPinAllowsIconMode() {
        val guard = CredentialWindowGuard()
        assertTrue(guard.observe(system, "KeyguardSecPINView", true))
        assertTrue(guard.confirmedPin)
        assertTrue(guard.observe(system, "KeyguardPasswordView", true))
        assertTrue(guard.active)
        assertFalse(guard.confirmedPin)
        assertTrue(guard.observe(system, "KeyguardPINViewController", true))
        assertTrue(guard.confirmedPin)
        assertTrue(guard.observe(system, "KeyguardPINView", true, disappeared = true))
        assertTrue(guard.active)
        assertFalse(guard.confirmedPin)
    }

    @Test fun uncertainPaneYieldsWithoutClaimingPinOrRestoringEarly() {
        val guard = CredentialWindowGuard()
        assertFalse(guard.observe("other.app", "FrameLayout", true, uncertainPane = true))
        assertTrue(guard.observe(system, "FrameLayout", true, uncertainPane = true))
        assertTrue(guard.active)
        assertFalse(guard.confirmedPin)
        assertFalse(guard.observe(system, "KeyguardClockSwitch", true, disappeared = true))
        assertTrue(guard.active)
        assertTrue(guard.observe(system, "KeyguardClockSwitch", true))
        assertFalse(guard.active)
    }

    @Test fun passwordMetadataNeverEnablesPinIcons() {
        val guard = CredentialWindowGuard()
        assertTrue(guard.observe(system, "FrameLayout", true, passwordWindow = true))
        assertTrue(guard.active)
        assertFalse(guard.confirmedPin)
        assertTrue(guard.observe(system, "FrameLayout", false))
        assertFalse(guard.active)
    }

    @Test fun normalLockScreenAndOtherPackagesRemainUnaffected() {
        val guard = CredentialWindowGuard()
        assertFalse(guard.observe(system, "KeyguardStatusView", true))
        assertFalse(guard.observe("other.app", "KeyguardPINView", true))
        assertFalse(guard.active)
        guard.observe(system, "KeyguardSecPINView", true)
        guard.reset()
        assertFalse(guard.active)
    }
}
