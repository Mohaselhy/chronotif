// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BrowserTabsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val pm get() = shadowOf(context.packageManager)

    private fun activity(pkg: String, cls: String, vararg filters: IntentFilter) {
        pm.addOrUpdateActivity(ActivityInfo().apply {
            packageName = pkg
            name = cls
            exported = true
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = pkg }
        })
        filters.forEach { pm.addIntentFilterForActivity(ComponentName(pkg, cls), it) }
    }

    private fun web() = IntentFilter(Intent.ACTION_VIEW).apply {
        addCategory(Intent.CATEGORY_DEFAULT)
        addCategory(Intent.CATEGORY_BROWSABLE)
        addDataScheme("https")
    }

    private fun chromium(pkg: String, incognitoOn: Boolean = true) {
        activity(pkg, "com.google.android.apps.chrome.IntentDispatcher", web())
        if (incognitoOn) activity(pkg, "org.chromium.chrome.browser.incognito.IncognitoTabLauncher",
            IntentFilter(BrowserTabs.CHROMIUM_PRIVATE).apply { addCategory(Intent.CATEGORY_DEFAULT) })
    }

    private fun started() = shadowOf(context as Application).nextStartedActivity

    @Test fun firefoxSearchesInAPrivateTab() {
        activity("org.mozilla.firefox", "org.mozilla.fenix.IntentReceiverActivity", web())
        val tab = BrowserTabs.private(context)!!
        assertTrue(tab.carriesQuery)
        tab.open(context, "https://www.google.com/search?q=newjeans")
        val i = started()
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertEquals("https://www.google.com/search?q=newjeans", i.dataString)
        assertEquals(ComponentName("org.mozilla.firefox", "org.mozilla.fenix.IntentReceiverActivity"), i.component)
        assertTrue(i.getBooleanExtra("private_browsing_mode", false))
    }

    @Test fun chromeOpensAnEmptyIncognitoTab() {
        chromium("com.android.chrome")
        val tab = BrowserTabs.private(context)!!
        assertFalse(tab.carriesQuery)
        assertTrue(tab.incognito)
        tab.open(context, "https://www.google.com/search?q=newjeans")
        val i = started()
        assertEquals(BrowserTabs.CHROMIUM_PRIVATE, i.action)
        assertEquals("com.android.chrome", i.`package`)
        assertNull("The launcher's filter has no data, so an address would stop it matching", i.data)
    }

    @Test fun braveIsPrivateNotIncognito() {
        chromium("com.brave.browser")
        assertFalse(BrowserTabs.private(context)!!.incognito)
    }

    @Test fun incognitoTurnedOffOrAnotherBrowserMeansNoRow() {
        chromium("com.android.chrome", incognitoOn = false)
        assertNull(BrowserTabs.private(context))
    }

    @Test fun aBrowserWithNoWayInMeansNoRow() {
        activity("company.thebrowser.arc", "company.thebrowser.arc.Main", web())
        assertNull(BrowserTabs.private(context))
    }
}
