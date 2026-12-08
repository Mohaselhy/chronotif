// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Application
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import app.chronotif.Prefs
import app.chronotif.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SettingsSearchTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setup() {
        context.getSharedPreferences("chronotif", Context.MODE_PRIVATE).edit().clear().commit()
        Prefs.init(context)
    }

    private fun all(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private val View.hint: CharSequence? get() = (this as? TextView)?.hint

    private fun texts(v: View) = all(v).filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }

    private class Opened(val activity: SetupActivity, val root: View, val field: EditText)

    private fun open(): Opened {
        val activity = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
        val root = activity.window.decorView
        val hint = activity.getString(R.string.settings_search_hint)
        all(root).first { it.contentDescription == hint && it.isClickable }.performClick()
        val field = all(root).filterIsInstance<EditText>().single()
        return Opened(activity, root, field)
    }

    @Test fun `results follow each letter typed`() {
        val o = open()
        o.field.setText("colo")
        val shown = texts(o.root)
        assertTrue(shown.contains(o.activity.getString(R.string.handle_colour)))
        assertTrue(shown.contains(o.activity.getString(R.string.handle_new_colour)))
        o.field.setText("colour when")
        assertTrue(texts(o.root).contains(o.activity.getString(R.string.handle_new_colour)))
        assertTrue(!texts(o.root).contains(o.activity.getString(R.string.handle_colour)))
    }

    @Test fun `a result shows where it lives and its value`() {
        val o = open()
        o.field.setText("hide in landscape")
        val shown = texts(o.root)
        assertTrue(shown.contains("Edge handle › Placement"))
        val value = if (Prefs.handleHideLandscape) R.string.value_on else R.string.value_off
        assertTrue(shown.contains(o.activity.getString(value)))
    }

    @Test fun `words people type find settings their names don't say`() {
        val o = open()
        o.field.setText("color")
        assertTrue(texts(o.root).contains(o.activity.getString(R.string.handle_colour)))
        o.field.setText("dismiss")
        assertTrue(texts(o.root).contains(o.activity.getString(R.string.swipe_to_clear)))
    }

    @Test fun `picking a result opens its page and closes search`() {
        val o = open()
        o.field.setText("clock size")
        val label = o.activity.getString(R.string.header_clock_size, Prefs.headerClockSize)
        val row = all(o.root).first { it.getTag(R.id.search_entry) != null && texts(it).isNotEmpty() }
        row.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val shown = texts(o.root)
        assertTrue(shown.contains(o.activity.getString(R.string.setup_panel)))
        assertTrue(shown.contains(label))
        assertTrue(!o.field.isShown)
        assertEquals("PANEL", Prefs.settingsSection)
    }

    @Test fun `clock position opens the lock screen page with its preview`() {
        Prefs.lockClockPosition = 40
        val o = open()
        o.field.setText("clock middle")
        all(o.root).first { it.getTag(R.id.search_entry) != null && texts(it).isNotEmpty() }.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("LOCK", Prefs.settingsSection)
        assertTrue(texts(o.root).contains(o.activity.getString(R.string.lock_clock_position, 40)))
        assertTrue(all(o.root).any { it is LockClockPreview && it.isShown && it.height > 0 })
    }

    /** What a page row is set to, read from its views: a switch's On or Off, or the picked option's name. */
    private fun shownValue(activity: SetupActivity, row: View): String? {
        val views = all(row)
        views.filterIsInstance<M3Switch>().firstOrNull()?.let {
            return activity.getString(if (it.isChecked) R.string.value_on else R.string.value_off)
        }
        val picked = views.firstOrNull { it !== row && it.isSelected } ?: return null
        return when (picked) {
            is TextView -> picked.text.toString()
            is android.widget.LinearLayout -> (picked.getChildAt(picked.childCount - 1) as? TextView)?.text?.toString()
            else -> picked.contentDescription?.toString()
        }
    }

    /** The chips of the open section's Tab row, in order. */
    private fun tabChips(root: View) = all(root).filter { it.getTag(R.id.settings_tab) != null && it.isShown }

    /**
     * Opens every page from the drawer, and each of its Tabs, and holds search's index to it: each
     * titled row, in page order, with the value the row shows. Search's checklist steps for
     * contacts, calls, currency, definitions, calendar and files aren't in it, since their switches
     * on the Finds Tab are.
     */
    private fun indexMatchesThePages() {
        val activity = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
        val root = activity.window.decorView
        val index = activity.searchIndex()
        val sections = index.map { it.section }.distinct()
        fun name(id: Int?) = id?.let { activity.resources.getResourceEntryName(it) }
        val drawerHeight = (52 * activity.resources.displayMetrics.density).toInt()
        fun drawerRows() = all(root).filter {
            it is android.widget.LinearLayout && it.minimumHeight == drawerHeight && it.hasOnClickListeners() &&
                it.getChildAt(0) is android.widget.ImageView
        }
        assertEquals("Every section has something to find", drawerRows().size, sections.size)
        sections.forEachIndexed { i, section ->
            drawerRows()[i].performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            val tabs = tabChips(root).map { it.getTag(R.id.settings_tab) as Int }.ifEmpty { listOf(0) }
            for (tab in tabs) {
                if (tab != 0) tabChips(root).first { it.getTag(R.id.settings_tab) == tab }.performClick()
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val rows = all(root).filter { it.tag is Int }.toMutableList()
                if (section == "SEARCH" && tab == R.string.settings_tab_general) {
                    for (step in listOf(R.string.search_find_contacts, R.string.search_calls, R.string.search_currency_rates, R.string.search_definitions, R.string.search_find_calendar, R.string.search_find_files)) {
                        rows.remove(rows.first { it.tag == step })
                    }
                }
                val where = "$section ${name(tab.takeIf { it != 0 })}"
                val entries = index.filter { it.section == section && (it.tab == 0 || it.tab == tab) && it.title != null }
                assertEquals("$where: the rows search finds", rows.map { name(it.tag as Int) }, entries.map { name(it.title) })
                assertEquals("$where: the values search shows", rows.map { shownValue(activity, it) }, entries.map { it.value })
            }
        }
    }

    @Test fun `the index holds every row the pages show, with its value`() {
        indexMatchesThePages()
    }

    @Test fun `the index holds the HyperOS Sidebar notice while the Panel page shows it`() {
        org.robolectric.shadows.ShadowBuild.setVersionIncremental("OS4.0.1.0.XPSIDXM")
        android.provider.Settings.Global.putInt(context.contentResolver, "global_dock_swipe_gesture_status", 1)
        val index = Robolectric.buildActivity(SetupActivity::class.java).setup().get().searchIndex()
        assertTrue(index.any { it.title == R.string.sidebar_back_title })
        indexMatchesThePages()
    }

    @Test fun `rows a page shows only sometimes are found only while it does`() {
        Prefs.usageNoticed = true
        Prefs.handleShape = Prefs.SHAPE_CIRCLE
        Prefs.lockMode = Prefs.LOCK_ALWAYS
        Prefs.headerDateBeside = true
        android.provider.Settings.System.putInt(context.contentResolver, android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED, 0)
        org.robolectric.shadows.ShadowBuild.setManufacturer("Xiaomi")
        indexMatchesThePages()
    }

    /** Settings, moved to [section]'s page from the drawer. */
    private fun openSection(section: Int): View {
        val activity = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
        val name = activity.getString(section)
        all(activity.window.decorView).filterIsInstance<TextView>()
            .first { it.text.toString() == name && (it.parent as View).isClickable }
            .let { (it.parent as View).performClick() }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        return activity.window.decorView
    }

    @Test fun `a long section shows one Tab at a time and remembers it`() {
        val root = openSection(R.string.handle_enabled)
        val chips = tabChips(root)
        assertEquals(listOf(R.string.handle_gestures, R.string.handle_look, R.string.handle_colours, R.string.handle_placement),
            chips.map { it.getTag(R.id.settings_tab) })
        assertTrue(chips[0].isSelected)
        assertTrue(all(root).any { it.tag == R.string.handle_gesture_tap && it.isShown })
        assertTrue(all(root).none { it.tag == R.string.handle_position })
        chips[3].performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(all(root).any { it.tag == R.string.handle_position && it.isShown })
        assertTrue(all(root).none { it.tag == R.string.handle_gesture_tap })
        assertTrue(tabChips(root)[3].isSelected)
        // Opened again, Settings come back to the same Tab.
        val again = openSection(R.string.handle_enabled)
        assertTrue(all(again).any { it.tag == R.string.handle_position && it.isShown })
    }

    @Test fun `App levels is a Tab of the Panel, with its list in place of the page`() {
        val root = openSection(R.string.setup_panel)
        assertEquals(listOf(R.string.settings_tab_general, R.string.header_title, R.string.app_levels),
            tabChips(root).map { it.getTag(R.id.settings_tab) })
        tabChips(root)[2].performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val list = all(root).filterIsInstance<AppLevelsView>().single()
        assertTrue(list.isShown)
        // The page's title sits above the list, and the time limit is the list's first row.
        assertTrue(texts(list).contains(context.getString(R.string.setup_panel)))
        assertTrue(all(list).any { it.tag == R.string.priority_limit && it.isShown })
        assertTrue(all(root).any { it.hint == context.getString(R.string.app_levels_search) })
        // Back on General, the page returns.
        tabChips(root)[0].performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(all(root).none { it is AppLevelsView })
        assertTrue(all(root).any { it.tag == R.string.swipe_to_clear && it.isShown })
    }

    @Test fun `searching for app levels finds its Tab`() {
        val o = open()
        o.field.setText("app levels")
        all(o.root).first { it.getTag(R.id.search_entry) != null && texts(it).isNotEmpty() }.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(all(o.root).filterIsInstance<AppLevelsView>().single().isShown)
    }

    @Test fun `a section without much in it has no Tab row`() {
        val root = openSection(R.string.setup_updates)
        assertTrue(tabChips(root).isEmpty())
    }

    @Test fun `picking a result opens the Tab it's on`() {
        val o = open()
        o.field.setText("hide in landscape")
        val shown = texts(o.root)
        all(o.root).first { it.getTag(R.id.search_entry) != null && texts(it).isNotEmpty() }.performClick()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(shown.contains("Edge handle › Placement"))
        assertTrue(all(o.root).any { it.tag == R.string.handle_landscape && it.isShown })
        assertTrue(tabChips(o.root).single { it.isSelected }.getTag(R.id.settings_tab) == R.string.handle_placement)
    }

    @Test fun `nothing found says so`() {
        val o = open()
        o.field.setText("zzzz")
        assertTrue(texts(o.root).contains(o.activity.getString(R.string.settings_search_none, "zzzz")))
    }
}
