// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Auto-update is on unless turned off (ADR 0025), and Update available reaches every install:
 * each day on Stable, once per build on Nightly (ADR 0027).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateAvailableTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val saved get() = context.getSharedPreferences("chronotif", Context.MODE_PRIVATE)
    private val nm get() = context.getSystemService(NotificationManager::class.java)
    private val confirm = Intent("android.content.pm.action.CONFIRM_INSTALL")

    @Before
    fun setUp() {
        saved.edit().clear().commit()
        Prefs.init(context)
        nm.cancelAll()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
    }

    @Test
    fun autoUpdateIsOnForAnInstallThatNeverChoseAndItsNoticeShows() {
        assertTrue(Prefs.autoUpdate)
        assertFalse(Prefs.autoUpdateNoticed)
    }

    @Test
    fun someoneWhoTurnedAutoUpdateOffKeepsItOffAndIsNotToldAgain() {
        saved.edit().putBoolean("auto_update", false).commit()
        assertFalse(Prefs.autoUpdate)
        assertTrue(Prefs.autoUpdateNoticed)
    }

    @Test
    fun updateAvailableShowsEachTimeItIsAskedSoStableRemindsDaily() {
        // The channel defaults to Nightly in nightly builds, which CI tests.
        Prefs.nightlyUpdates = false
        Updater.offer(context, "9.0.0", confirm)
        assertEquals(1, shadowOf(nm).allNotifications.size)
        nm.cancelAll()

        Updater.offer(context, "9.0.0", confirm)
        assertEquals(1, shadowOf(nm).allNotifications.size)
        assertEquals("9.0.0", Updater.available)
        assertFalse(Updater.alreadyAsked(context, "9.0.0"))
    }

    @Test
    fun aNightlyBuildIsAskedAboutOnce() {
        Prefs.nightlyUpdates = true
        Updater.offer(context, "9.0.1-nightly.1", confirm)
        assertTrue(Updater.alreadyAsked(context, "9.0.1-nightly.1"))
        assertFalse(Updater.alreadyAsked(context, "9.0.1-nightly.2"))
    }

    @Test
    fun aNightlyThatCanInstallByItselfIsNeverHeldBack() {
        Prefs.nightlyUpdates = true
        Updater.offer(context, "9.0.1-nightly.1", confirm)
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        assertFalse(Updater.alreadyAsked(context, "9.0.1-nightly.1"))

        Prefs.autoUpdate = false
        assertTrue(Updater.alreadyAsked(context, "9.0.1-nightly.1"))
    }

    @Test
    fun blockedNotificationsDontUseUpANightlyBuildsNotice() {
        shadowOf(nm).setNotificationsEnabled(false)
        Updater.offer(context, "9.0.0", confirm)
        assertNull(Prefs.updateOffered)

        shadowOf(nm).setNotificationsEnabled(true)
        Updater.offer(context, "9.0.0", confirm)
        assertEquals(1, shadowOf(nm).allNotifications.size)
    }

    @Test
    fun aVersionNoNewerThanThisOneIsNotOffered() {
        Prefs.updateAvailable = "0.0.1"
        assertNull(Updater.available)
    }
}
