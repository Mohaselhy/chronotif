// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.chronotif.HyperOsSidebar
import app.chronotif.ListenerService
import app.chronotif.Prefs
import app.chronotif.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowSettings

/** HyperOS 4's Sidebar keeps Back from closing the panel over the home screen; Settings → Panel says so. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SidebarNoticeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setup() {
        context.getSharedPreferences("chronotif", Context.MODE_PRIVATE).edit().clear().commit()
        Prefs.init(context)
        // Setup done, so Settings opens on the page it was last on.
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners",
            ComponentName(context, ListenerService::class.java).flattenToString())
        ShadowSettings.setCanDrawOverlays(true)
        Prefs.settingsSection = "PANEL"
    }

    private fun sidebar(on: Boolean) =
        Settings.Global.putInt(context.contentResolver, "global_dock_swipe_gesture_status", if (on) 1 else 0)

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun SetupActivity.shownText(text: Int) =
        all(window.decorView).firstOrNull { it is TextView && it.isShown && it.text == getString(text) }

    @Test fun `HyperOS's version comes from its build number`() {
        assertEquals(4, HyperOsSidebar.hyperOsVersion("OS4.0.1.0.XPSIDXM"))
        assertEquals(3, HyperOsSidebar.hyperOsVersion("OS3.0.5.0.WNOMIXM"))
        assertEquals(0, HyperOsSidebar.hyperOsVersion("V14.0.4.0.TJGMIXM"))
        assertEquals(0, HyperOsSidebar.hyperOsVersion("eng.build.20261201"))
    }

    @Test fun `only HyperOS 4 and later with the Sidebar on blocks Back`() {
        sidebar(true)
        assertTrue(HyperOsSidebar.blocksBack(context, "OS4.0.1.0.XPSIDXM"))
        // HyperOS 3 let the swipe through to the panel with the Sidebar on.
        assertFalse(HyperOsSidebar.blocksBack(context, "OS3.0.5.0.WNOMIXM"))
        sidebar(false)
        assertFalse(HyperOsSidebar.blocksBack(context, "OS4.0.1.0.XPSIDXM"))
    }

    @Test fun `the Panel page says why Back stays and opens Side toolbox`() {
        ShadowBuild.setVersionIncremental("OS4.0.1.0.XPSIDXM")
        sidebar(true)
        val controller = Robolectric.buildActivity(SetupActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        assertTrue(activity.shownText(R.string.sidebar_back_title) != null)
        activity.shownText(R.string.sidebar_back_open)!!.performClick()
        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals("com.miui.dock.settings.DockSettingsActivity", started.component?.className)

        // Back from turning the Sidebar off, the notice is gone.
        sidebar(false)
        controller.pause().resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.shownText(R.string.sidebar_back_title) == null)
        controller.destroy()
    }

    @Test fun `with the Sidebar off the Panel page has no notice`() {
        ShadowBuild.setVersionIncremental("OS4.0.1.0.XPSIDXM")
        sidebar(false)
        val activity = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(activity.shownText(R.string.sidebar_back_title) == null)
        assertTrue(activity.shownText(R.string.swipe_to_clear) != null)
    }
}
