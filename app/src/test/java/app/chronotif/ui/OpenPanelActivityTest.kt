// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import android.os.Looper
import app.chronotif.AppShortcuts
import app.chronotif.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Open panel entry gesture apps bind to (ADR 0028). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class OpenPanelActivityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setup() {
        Prefs.init(context)
    }

    @Test fun gestureAppsFindItByItsAction() {
        val intent = Intent(OpenPanelActivity.ACTION).setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(intent, 0).single().activityInfo
        assertEquals(OpenPanelActivity::class.java.name, found.name)
        assertTrue("Gesture apps can only start an exported activity", found.exported)
    }

    @Test fun unlockedItOpensThePanelAndGoesAway() {
        val controller = Robolectric.buildActivity(OpenPanelActivity::class.java, OpenPanelActivity.intent(context)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.get().isFinishing)
        // Without overlay permission the Panel opens as its activity.
        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(PanelActivity::class.java.name, started.component?.className)
        controller.destroy()
    }

    @Test fun lockedItAsksToUnlockBeforeOpeningThePanel() {
        val km = shadowOf(context.getSystemService(KeyguardManager::class.java))
        km.setKeyguardLocked(true)
        val controller = Robolectric.buildActivity(OpenPanelActivity::class.java, OpenPanelActivity.intent(context)).setup()
        // The ask waits for the window's focus: asked sooner, HyperOS cancels it.
        controller.windowFocusChanged(true)
        shadowOf(Looper.getMainLooper()).idle()
        val app = shadowOf(context as Application)
        assertNull("Nothing opens before the unlock", app.nextStartedActivity)
        // Unlocking answers the pending request.
        km.setKeyguardLocked(false)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.get().isFinishing)
        assertEquals(PanelActivity::class.java.name, app.nextStartedActivity?.component?.className)
        controller.destroy()
    }

    @Test fun theAppIconOffersSearchAndOpenPanel() {
        AppShortcuts.publish(context)
        val sm = context.getSystemService(ShortcutManager::class.java)
        val deadline = System.currentTimeMillis() + 5000
        while (sm.dynamicShortcuts.size < 2 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val shortcuts = sm.dynamicShortcuts.sortedBy { it.rank }
        assertEquals(listOf(AppShortcuts.SEARCH, AppShortcuts.PANEL), shortcuts.map { it.id })
        assertEquals(OpenPanelActivity.ACTION, shortcuts[1].intent?.action)
    }
}
