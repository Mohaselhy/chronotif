// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * New installs get 0.2.7's and 0.3.3's defaults, a faint edge handle among them; an install from
 * before keeps the ones it had (ADR 0015, ADR 0024).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NewInstallDefaultsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val saved get() = context.getSharedPreferences("chronotif", Context.MODE_PRIVATE)

    @Before
    fun clear() {
        saved.edit().clear().commit()
    }

    private fun updatedFromAnOlderVersion() {
        shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName).apply {
            firstInstallTime = 1_000L
            lastUpdateTime = 2_000L
        }
    }

    @Test
    fun aNewInstallKeepsTheNativeLockScreenAndConvertsCurrencies() {
        Prefs.init(context)
        assertEquals(Prefs.LOCK_OFF, Prefs.lockMode)
        assertTrue(Prefs.currencyRates)
    }

    @Test
    fun compactWindowDefaultsAndDimensionsPersist() {
        Prefs.init(context)
        assertTrue(Prefs.compactLock)
        assertEquals(48, Prefs.compactCircleSize)
        assertEquals(86, Prefs.compactWidth)
        assertEquals(35, Prefs.compactHeight)
        Prefs.compactCircleSize = 100
        Prefs.compactWidth = 10
        Prefs.compactHeight = 99
        Prefs.compactOpacity = 5
        Prefs.compactCircleColour = 2
        Prefs.compactWindowColour = 1
        Prefs.compactLock = false
        Prefs.init(context)
        assertFalse(Prefs.compactLock)
        assertEquals(72, Prefs.compactCircleSize)
        assertEquals(60, Prefs.compactWidth)
        assertEquals(42, Prefs.compactHeight)
        assertEquals(60, Prefs.compactOpacity)
        assertEquals(2, Prefs.compactCircleColour)
        assertEquals(1, Prefs.compactWindowColour)
    }

    @Test
    fun theOptionalClockDefaultsOffAndRemembersTheUsersChoice() {
        Prefs.init(context)
        assertFalse(Prefs.headerClock)
        Prefs.headerClock = true
        Prefs.init(context)
        assertTrue(Prefs.headerClock)
        Prefs.headerClock = false
        Prefs.init(context)
        assertFalse(Prefs.headerClock)
    }

    @Test
    fun aNewInstallTapsTheHandleForSearchAndHoldsItToSleep() {
        Prefs.init(context)
        assertEquals(app.chronotif.core.HandleAction.SEARCH, Prefs.handleAction(app.chronotif.core.HandleGesture.TAP))
        assertEquals(app.chronotif.core.HandleAction.SLEEP, Prefs.handleAction(app.chronotif.core.HandleGesture.HOLD))
        assertEquals(app.chronotif.core.HandleAction.PANEL, Prefs.handleAction(app.chronotif.core.HandleGesture.SWIPE_DOWN))
        assertEquals(app.chronotif.core.HandleAction.SEARCH, Prefs.handleAction(app.chronotif.core.HandleGesture.SWIPE_INWARD))
        // A second start, now with settings saved, doesn't take it for an old install.
        Prefs.init(context)
        assertEquals(app.chronotif.core.HandleAction.SEARCH, Prefs.handleAction(app.chronotif.core.HandleGesture.TAP))
        assertEquals("Native lock screen remains the default", Prefs.LOCK_OFF, Prefs.lockMode)
    }

    @Test
    fun anUpdatedInstallKeepsItsHandleGesturesExceptThoseItPicked() {
        updatedFromAnOlderVersion()
        saved.edit().putString("handle_gesture_hold", "sleep").commit()
        Prefs.init(context)
        assertEquals(app.chronotif.core.HandleAction.PANEL, Prefs.handleAction(app.chronotif.core.HandleGesture.TAP))
        assertEquals(app.chronotif.core.HandleAction.PANEL, Prefs.handleAction(app.chronotif.core.HandleGesture.SWIPE_INWARD))
        assertEquals("Its own pick stays", app.chronotif.core.HandleAction.SLEEP, Prefs.handleAction(app.chronotif.core.HandleGesture.HOLD))
    }

    @Test
    fun aNewInstallsHandleStartsFaint() {
        Prefs.init(context)
        assertEquals(25, Prefs.handleOpacity)
        Prefs.init(context)
        assertEquals("A second start doesn't take it for an old install", 25, Prefs.handleOpacity)
    }

    @Test
    fun anUpdatedInstallsHandleStaysAtFullStrengthUntilTheSliderMoves() {
        updatedFromAnOlderVersion()
        Prefs.init(context)
        assertEquals(100, Prefs.handleOpacity)
        Prefs.handleOpacity = 40
        Prefs.init(context)
        assertEquals(40, Prefs.handleOpacity)
    }

    @Test
    fun handleOpacityStaysWithinItsRange() {
        Prefs.init(context)
        Prefs.handleOpacity = 3
        assertEquals(Prefs.HANDLE_OPACITY_MIN, Prefs.handleOpacity)
        Prefs.handleOpacity = 140
        assertEquals(Prefs.HANDLE_OPACITY_MAX, Prefs.handleOpacity)
    }

    @Test
    fun anUpdatedInstallKeepsTheDefaultsItHad() {
        updatedFromAnOlderVersion()
        Prefs.init(context)
        assertEquals(Prefs.LOCK_WHEN_NEW, Prefs.lockMode)
        assertFalse("Currency rates were opt-in before", Prefs.currencyRates)
    }

    @Test
    fun anInstallWithSettingsSavedCountsAsOldEvenWithoutAnUpdate() {
        // A restored backup, say: settings exist before the first start.
        saved.edit().putLong("last_check", 5_000L).commit()
        Prefs.init(context)
        assertEquals(Prefs.LOCK_WHEN_NEW, Prefs.lockMode)
        assertFalse(Prefs.currencyRates)
    }

    @Test
    fun whatTheUserPickedIsKeptAndTheOldDefaultsAreWrittenOnlyOnce() {
        updatedFromAnOlderVersion()
        saved.edit().putInt("lock_mode", Prefs.LOCK_ALWAYS).putBoolean("currency_rates", true).commit()
        Prefs.init(context)
        assertEquals(Prefs.LOCK_ALWAYS, Prefs.lockMode)
        assertTrue(Prefs.currencyRates)

        Prefs.lockMode = Prefs.LOCK_OFF
        saved.edit().remove("currency_rates").commit()
        Prefs.init(context)
        assertEquals(Prefs.LOCK_OFF, Prefs.lockMode)
        assertTrue("Once settled, a missing value takes the new default", Prefs.currencyRates)
    }
}
