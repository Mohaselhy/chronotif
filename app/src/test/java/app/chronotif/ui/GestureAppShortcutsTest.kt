// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.chronotif.Prefs
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Gesture apps find Chronotif's shortcuts through ACTION_CREATE_SHORTCUT (ADR 0028). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class GestureAppShortcutsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setup() {
        Prefs.init(context)
    }

    @Test fun shortcutPickersListThePanelAndSearch() {
        val intent = Intent(Intent.ACTION_CREATE_SHORTCUT).setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.name }.toSet()
        assertEquals(setOf(CreateShortcutActivity.PANEL_ALIAS, CreateShortcutActivity.SEARCH_ALIAS), found)
    }

    private fun pick(alias: String): Intent {
        val ask = Intent(Intent.ACTION_CREATE_SHORTCUT).setComponent(ComponentName(context.packageName, alias))
        val activity = Robolectric.buildActivity(CreateShortcutActivity::class.java, ask).setup().get()
        val shadow = shadowOf(activity)
        assertEquals(Activity.RESULT_OK, shadow.resultCode)
        @Suppress("DEPRECATION")
        return shadow.resultIntent.getParcelableExtra(Intent.EXTRA_SHORTCUT_INTENT, Intent::class.java)!!
    }

    @Test fun thePanelShortcutStartsOpenPanel() {
        assertEquals(OpenPanelActivity.ACTION, pick(CreateShortcutActivity.PANEL_ALIAS).action)
    }

    @Test fun theSearchShortcutStartsSearch() {
        assertEquals(SearchActivity.ACTION, pick(CreateShortcutActivity.SEARCH_ALIAS).action)
    }
}
