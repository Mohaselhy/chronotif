// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.app.Application
import android.content.Context
import android.os.Looper
import android.view.ViewGroup
import app.chronotif.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SearchActivityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setup() {
        Prefs.init(context)
    }

    // A destroyed controller never stops its activity, so Search stays marked as shown in the
    // Tutorial, which is one object for the app.
    @org.junit.After fun forgetSearch() {
        app.chronotif.Tutorial.Surface.entries.forEach { app.chronotif.Tutorial.shown(it, false) }
        app.chronotif.Tutorial.pause()
    }

    private fun overlays(root: ViewGroup) = (0 until root.childCount).map { root.getChildAt(it) }.filterIsInstance<SearchOverlay>()

    @Test fun opensStraightIntoSearchAndFinishesWhenItCloses() {
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        val root = activity.window.decorView as ViewGroup
        val search = overlays(root).single()
        search.close()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertTrue("Closing Search closes its window", activity.isFinishing)
        controller.destroy()
    }

    // ADR 0041: Search lays the Backdrop's dim over the screen, as the Panel does.
    @Test fun theBackgroundIsTheDimSetUnderAppearance() {
        Prefs.blur = 0
        Prefs.dimBlurred = 10
        Prefs.dimPlain = 40
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            val search = overlays(controller.get().window.decorView as ViewGroup).single()
            assertEquals("With Blur at 0%, the dim kept for no blur",
                (0.4f * 255).toInt(), (search.background as android.graphics.drawable.ColorDrawable).color ushr 24)
        } finally {
            controller.destroy()
        }
    }

    @Test fun backHidesTheKeyboardBeforeItClosesSearch() {
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        val search = overlays(activity.window.decorView as ViewGroup).single()
        val ime = android.view.WindowInsets.Type.ime()
        fun keyboard(up: Boolean) = search.dispatchApplyWindowInsets(
            android.view.WindowInsets.Builder().setVisible(ime, up)
                .setInsets(ime, if (up) android.graphics.Insets.of(0, 0, 0, 800) else android.graphics.Insets.NONE).build()
        )
        keyboard(up = true)
        search.back()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertTrue("With the keyboard up, Back leaves Search open", search.isAttachedToWindow && !activity.isFinishing)
        keyboard(up = false)
        search.back()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertTrue("With the keyboard down, Back closes Search", activity.isFinishing)
        controller.destroy()
    }

    private fun texts(v: android.view.View): List<String> = when (v) {
        is android.widget.EditText -> emptyList()
        is android.widget.TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun typingShowsTheAnswerFirstAndTheWebLast() {
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val search = overlays(controller.get().window.decorView as ViewGroup).single()
        val field = generateSequence(listOf<android.view.View>(search)) { level ->
            level.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.ifEmpty { null }
        }.flatten().filterIsInstance<android.widget.EditText>().single()
        field.setText("12*7.5+3")
        idleUntil { texts(search).any { it.startsWith("Search the web for") } }
        val shown = texts(search).filter { it.isNotBlank() }
        val answer = shown.indexOf("= 93")
        val web = shown.indexOfFirst { it.startsWith("Search the web for") }
        assertTrue("The answer shows: $shown", answer >= 0)
        assertTrue("The web row is last: $shown", web > answer && web == shown.lastIndex)
        controller.destroy()
    }

    /** Types [text], then waits for its results: they're matched on a background thread, ending with the web row. */
    private fun typeInto(search: SearchOverlay, text: String) {
        generateSequence(listOf<android.view.View>(search)) { level ->
            level.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.ifEmpty { null }
        }.flatten().filterIsInstance<android.widget.EditText>().single().setText(text)
        idleUntil { texts(search).any { text.trim() in it } }
    }

    private fun idleUntil(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun shownWith(locked: Boolean, hideContent: Boolean = false): List<String> {
        Prefs.searchContacts = true
        Prefs.lockHideContent = hideContent
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        shadowOf(context.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(locked)
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val search = overlays(controller.get().window.decorView as ViewGroup).single()
        typeInto(search, "budi")
        val shown = texts(search).filter { it.isNotBlank() }
        controller.destroy()
        return shown
    }

    @Test fun contactsAndEventsShowWhileLocked() {
        val shown = shownWith(locked = true)
        assertTrue("Locked, content not hidden: nothing waits for unlock: $shown",
            shown.none { it == "Unlock to see all results" })
    }

    @Test fun contactsAndEventsWaitForUnlockWhenTheLockScreenHidesContent() {
        val shown = shownWith(locked = true, hideContent = true)
        assertTrue("Locked, content hidden: asks to unlock, before the web row: $shown",
            shown.indexOf("Unlock to see all results") == shown.lastIndex - 1)
    }

    @Test fun nothingIsHiddenOnceUnlocked() {
        assertTrue(shownWith(locked = false).none { it == "Unlock to see all results" })
    }

    @Test fun startsWithTheQueryCarriedOverFromTheLockScreen() {
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context, "12*2")).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val search = overlays(controller.get().window.decorView as ViewGroup).single()
        idleUntil { "= 24" in texts(search) }
        val shown = texts(search)
        assertTrue("$shown", "= 24" in shown)
        controller.destroy()
    }

    private fun shownFor(text: String): List<String> {
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val search = overlays(controller.get().window.decorView as ViewGroup).single()
        typeInto(search, text)
        val shown = texts(search).filter { it.isNotBlank() }
        controller.destroy()
        return shown
    }

    /**
     * In the Tutorial's Search part: types [query], taps the row showing [row] once it's there,
     * and returns what Search said instead of opening it.
     */
    private fun tapInTutorialSearch(query: String, row: String): CharSequence? {
        val run = app.chronotif.Tutorial.start(context, app.chronotif.Tutorial.Part.SEARCH)
        app.chronotif.Tutorial.shown(app.chronotif.Tutorial.Surface.SCREEN, true)
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            val search = overlays(controller.get().window.decorView as ViewGroup).single()
            typeInto(search, query)
            fun find() = generateSequence(listOf<android.view.View>(search)) { level ->
                level.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.ifEmpty { null }
            }.flatten().lastOrNull { v -> v.hasOnClickListeners() && texts(v).any { it == row } }
            // Contacts and events load on a background thread.
            var target = find()
            repeat(100) {
                if (target != null) return@repeat
                Thread.sleep(10)
                shadowOf(Looper.getMainLooper()).idle()
                target = find()
            }
            app.chronotif.Tutorial.next(context)
            target!!.performClick()
            assertNull("Nothing opens", shadowOf(context as Application).nextStartedActivity)
            assertSame("The run goes on", run, app.chronotif.Tutorial.run)
            return org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        } finally {
            controller.destroy()
            app.chronotif.Tutorial.Surface.entries.forEach { app.chronotif.Tutorial.shown(it, false) }
            app.chronotif.Tutorial.pause()
        }
    }

    @Test fun inTheTutorialsSearchPartTheWebRowSaysWhatWouldOpenInstead() {
        assertEquals("In the tutorial nothing opens. Otherwise your browser would.",
            tapInTutorialSearch("example.com", "Open example.com"))
    }

    /** One event an hour from now, as the calendar provider lists it. */
    class OneEvent : android.content.ContentProvider() {
        override fun onCreate() = true
        override fun query(
            uri: android.net.Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?,
        ): android.database.Cursor {
            val begin = System.currentTimeMillis() + 3_600_000
            return android.database.MatrixCursor(projection).apply { addRow(arrayOf<Any>(1L, "Dentist", begin, begin + 1_800_000, 0)) }
        }
        override fun getType(uri: android.net.Uri): String? = null
        override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
        override fun delete(uri: android.net.Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: android.net.Uri, values: android.content.ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    @Test fun inTheTutorialsSearchPartAnEventSaysTheCalendarWouldOpen() {
        Prefs.searchCalendar = true
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.READ_CALENDAR)
        Robolectric.setupContentProvider(OneEvent::class.java, android.provider.CalendarContract.AUTHORITY)
        assertEquals("In the tutorial nothing opens. Otherwise your calendar would.",
            tapInTutorialSearch("dentist", "Dentist"))
    }

    /** An app in the launcher, as LauncherApps lists it. */
    private fun launcherApp(label: String, pkg: String = "test.${label.lowercase().replace(' ', '.')}") {
        val user = android.os.Process.myUserHandle()
        val info = android.content.pm.ActivityInfo().apply {
            packageName = pkg
            name = "$packageName.Main"
            nonLocalizedLabel = label
            applicationInfo = android.content.pm.ApplicationInfo()
            applicationInfo.packageName = packageName
        }
        val internal = org.robolectric.util.ReflectionHelpers.callConstructor(
            Class.forName("android.content.pm.LauncherActivityInfoInternal"),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(android.content.pm.ActivityInfo::class.java, info),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Class.forName("android.content.pm.IncrementalStatesInfo"), null),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(android.os.UserHandle::class.java, user),
        )
        val launcherInfo = org.robolectric.util.ReflectionHelpers.callConstructor(
            android.content.pm.LauncherActivityInfo::class.java,
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Context::class.java, context),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Class.forName("android.content.pm.LauncherActivityInfoInternal"), internal),
        )
        shadowOf(context.getSystemService(android.content.pm.LauncherApps::class.java)).addActivity(user, launcherInfo)
    }

    /** What's on screen: the texts of views that are shown, skipping anything under a hidden one. */
    private fun shownTexts(v: android.view.View): List<String> = when {
        v.visibility != android.view.View.VISIBLE -> emptyList()
        v is android.widget.EditText -> emptyList()
        v is android.widget.TextView -> listOf(v.text.toString())
        v is ViewGroup -> (0 until v.childCount).flatMap { shownTexts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /**
     * Opens Search with an app that notified, types its name so the apps have surely loaded, then
     * clears the field and returns what shows with nothing typed.
     */
    private fun shownBeforeTyping(): List<String> {
        launcherApp("Mail")
        Prefs.notified("test.mail|${android.os.Process.myUserHandle().hashCode()}", 1000)
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            val search = overlays(controller.get().window.decorView as ViewGroup).single()
            typeInto(search, "test")
            // The apps load on a background thread; Search matches again once they're in.
            idleUntil { "test.mail" in shownTexts(search) }
            val field = generateSequence(listOf<android.view.View>(search)) { level ->
                level.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.ifEmpty { null }
            }.flatten().filterIsInstance<android.widget.EditText>().single()
            field.setText("")
            shadowOf(Looper.getMainLooper()).idle()
            return shownTexts(search)
        } finally {
            controller.destroy()
        }
    }

    // Robolectric names an app by its package.
    @Test fun suggestionsShowTheAppsThatNotifiedBeforeTyping() {
        Prefs.searchSuggestions = true
        val shown = shownBeforeTyping()
        assertTrue("The row and its app show: $shown", "Suggestions" in shown && "test.mail" in shown)
    }

    @Test fun suggestionsTurnedOffLeaveJustTheField() {
        Prefs.searchSuggestions = false
        val shown = shownBeforeTyping()
        assertTrue("Only the field shows: $shown", shown.none { it.isNotBlank() })
    }

    // Robolectric names an app by its package.
    @Test fun manyMatchingAppsShowAFewThenMoreOnRequest() {
        repeat(10) { launcherApp("Alpha $it") }
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            val search = overlays(controller.get().window.decorView as ViewGroup).single()
            typeInto(search, "alpha")
            // The apps load on a background thread too; Search matches again once they're in.
            idleUntil { texts(search).any { it.startsWith("test.alpha") } }
            val shown = texts(search)
            assertEquals("A few apps show: $shown", app.chronotif.core.AppMatch.SHOWN, shown.count { it.startsWith("test.alpha") })
            val more = context.getString(app.chronotif.R.string.search_show_more, 10 - app.chronotif.core.AppMatch.SHOWN)
            assertTrue("The rest are a tap away: $shown", more in shown)
            fun views(v: android.view.View): List<android.view.View> =
                listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
            views(search).filterIsInstance<android.widget.TextView>().first { it.text.toString() == more }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val all = texts(search)
            assertEquals("All of them after Show more: $all", 10, all.count { it.startsWith("test.alpha") })
            assertTrue(all.none { it.startsWith("Show more") })
        } finally {
            controller.destroy()
        }
    }

    @Test fun currencyOffersToTurnOnRatesFirst() {
        Prefs.currencyRates = false
        assertTrue(shownFor("100 usd to idr").contains("Convert currencies"))
    }

    @Test fun currencyConvertsWithSavedRates() {
        Prefs.currencyRates = true
        Prefs.exchangeRates = "2026-11-18;USD=1.05,IDR=17325"
        Prefs.exchangeRatesFetchedAt = System.currentTimeMillis()
        val shown = shownFor("100 usd to idr")
        assertTrue("$shown", "1,650,000 IDR" in shown)
        assertTrue("$shown", "100.00 USD =" in shown)
    }

    /** Opens Search, types [query], waits for [ready] to show, and taps the deepest clickable view showing [row]. */
    private fun tapRow(query: String, ready: String, row: String = ready): android.content.Intent? {
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            val search = overlays(controller.get().window.decorView as ViewGroup).single()
            typeInto(search, query)
            idleUntil { ready in texts(search) }
            val target = generateSequence(listOf<android.view.View>(search)) { level ->
                level.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.ifEmpty { null }
            }.flatten().last { v -> v.hasOnClickListeners() && row in texts(v) }
            target.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            return shadowOf(controller.get()).nextStartedActivity ?: shadowOf(context as Application).nextStartedActivity
        } finally {
            controller.destroy()
        }
    }

    @Test fun aTypedTimerStartsInTheClockAppWithoutOpeningIt() {
        val started = tapRow("timer 10 min", "Tap to start")!!
        assertEquals(android.provider.AlarmClock.ACTION_SET_TIMER, started.action)
        assertEquals(600, started.getIntExtra(android.provider.AlarmClock.EXTRA_LENGTH, 0))
        assertTrue(started.getBooleanExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false))
    }

    @Test fun aTypedAlarmIsSetForTheMorningUnlessItSaysPm() {
        val started = tapRow("alarm 6:30 pm", "Alarm")!!
        assertEquals(android.provider.AlarmClock.ACTION_SET_ALARM, started.action)
        assertEquals(18, started.getIntExtra(android.provider.AlarmClock.EXTRA_HOUR, -1))
        assertEquals(30, started.getIntExtra(android.provider.AlarmClock.EXTRA_MINUTES, -1))
    }

    @Test fun aNumberNoContactHasCanStillBeCalled() {
        val shown = shownFor("0812 3456 7890")
        assertTrue("$shown", "Not in your contacts" in shown)
        assertTrue("Not a sum: $shown", shown.none { it.startsWith("= ") })
        val started = tapRow("0812 3456 7890", "Not in your contacts")!!
        assertEquals("Call from Search is off: the dialer opens", android.content.Intent.ACTION_DIAL, started.action)
        assertEquals("081234567890", started.data!!.schemeSpecificPart)
    }

    @Test fun anInstalledStoreGetsARowUnderTheWeb() {
        assertTrue(shownFor("chess").none { it.startsWith("Search com.android.vending") })
        launcherApp("Play Store", pkg = "com.android.vending")
        // Robolectric names an app by its package.
        val started = tapRow("chess", "Search com.android.vending")!!
        assertEquals("com.android.vending", started.`package`)
        assertEquals("market://search?q=chess&c=apps", started.dataString)
    }

    // --- Definitions (ADR 0026) ---

    private fun withDictionary() {
        Prefs.definitions = true
        app.chronotif.DictionaryFixture.install(context)
    }

    @Test fun aBareWordsDefinitionShowsBelowTheAppsAndAboveTheWeb() {
        withDictionary()
        // Robolectric names an app by its package.
        launcherApp("Camera", pkg = "camera")
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            val search = overlays(controller.get().window.decorView as ViewGroup).single()
            typeInto(search, "camera")
            idleUntil { "camera" in texts(search) && "a device that takes photographs" in texts(search) }
            val shown = texts(search).filter { it.isNotBlank() }
            val app = shown.indexOf("camera")
            val title = shown.indexOf("Definition")
            val sense = shown.indexOf("a device that takes photographs")
            val web = shown.indexOfFirst { it.startsWith("Search the web for") }
            assertTrue("The app first, then the Definition, then the web: $shown", app in 0 until title && title < sense && sense < web)
        } finally {
            controller.destroy()
        }
    }

    @Test fun defineShowsTheDefinitionFirstWithAFewSensesThenTheRest() {
        withDictionary()
        val controller = Robolectric.buildActivity(SearchActivity::class.java, SearchActivity.intent(context)).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            val search = overlays(controller.get().window.decorView as ViewGroup).single()
            typeInto(search, "define bank")
            val shown = texts(search).filter { it.isNotBlank() }
            // The suggestions block stays laid out, hidden, above the results.
            assertEquals("The word heads the results: $shown", "bank", shown.first { it != "Suggestions" })
            assertTrue("$shown", "/bæŋk/" in shown && "noun" in shown)
            assertTrue("$shown", "“they pulled the canoe up on the bank”" in shown)
            assertTrue("Three senses at first: $shown", "a long ridge or pile" in shown && "a supply or stock held in reserve" !in shown)
            assertTrue("No verb yet: $shown", "verb" !in shown)
            fun views(v: android.view.View): List<android.view.View> =
                listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
            views(search).filterIsInstance<android.widget.TextView>().first { it.text.toString() == "Show more (2)" }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val all = texts(search)
            assertTrue("$all", "a supply or stock held in reserve" in all && "verb" in all && "do business with a bank" in all)
        } finally {
            controller.destroy()
        }
    }

    @Test fun aFormOfAWordSaysWhichWord() {
        withDictionary()
        val shown = shownFor("geese")
        assertTrue("$shown", "geese is a form of goose" in shown)
        assertTrue("$shown", "goose" in shown)
    }

    @Test fun defineWithoutTheDictionaryOffersToGetIt() {
        Prefs.definitions = false
        val shown = shownFor("define bank")
        assertTrue("$shown", "Get definitions" in shown)
        assertTrue("A bare word asks nothing without it: $shown", shownFor("bank").none { it == "Get definitions" || it == "Definition" })
    }

    @Test fun defineAWordTheDictionaryLacksSaysSo() {
        withDictionary()
        assertTrue(shownFor("define chronotif").contains("No definition"))
    }
}
