// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.Person
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import app.chronotif.core.Attention
import app.chronotif.core.Kind
import app.chronotif.core.LockClock
import app.chronotif.ui.LockActivity
import app.chronotif.ui.MediaPlayerView
import app.chronotif.ui.dp
import app.chronotif.ui.NotifList
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowKeyguardManager
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationBehaviorTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var ranking: RankingMap
    private val sender = Person.Builder().setName("Sender").setKey("sender").build()
    private val me = Person.Builder().setName("Me").setKey("me").build()

    @Before
    fun setup() {
        context.getSharedPreferences("chronotif", Context.MODE_PRIVATE).edit().clear().commit()
        Prefs.init(context)
        context.getSharedPreferences("seen_channels", Context.MODE_PRIVATE).edit().clear().commit()
        SeenChannels.init(context)
        // What's new keeps the notes and install time it read for the process; each test installs afresh.
        app.chronotif.ui.WhatsNewSheet.forget()
        LockSession.reset()
        ranking = ReflectionHelpers.callConstructor(RankingMap::class.java,
            ReflectionHelpers.ClassParameter.from(Array<Ranking>::class.java, emptyArray<Ranking>()))
        NotifStore.connect(emptyArray(), ranking)
        DemoMode.set(context, false)
    }

    @After
    fun cleanup() {
        NotifStore.disconnect()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun notification(vararg texts: String): Notification =
        notification(texts.mapIndexed { i, text -> text to 100L + i })

    private fun notification(messages: List<Pair<String, Long>>): Notification =
        Notification.Builder(context, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setOnlyAlertOnce(true)
            .setStyle(Notification.MessagingStyle(me).also { style ->
                messages.forEach { (text, time) -> style.addMessage(text, time, sender) }
            })
            .build()

    private fun <T> withLockList(block: (NotifList, LinearLayout) -> T): T {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val container = LinearLayout(activity)
            val list = NotifList(object : NotifList.Host {
                override val context: Context = activity
                override fun launched() {}
                override fun guarded(action: () -> Unit) = action()
            }, container, onLock = true)
            return block(list, container)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Suppress("DEPRECATION")
    private fun post(n: Notification, time: Long = 1000, id: Int = 1, pkg: String = "example.chat"): Entry {
        val sbn = StatusBarNotification(pkg, pkg, id, null, 1000, 0, 0,
            n, Process.myUserHandle(), time)
        NotifStore.post(sbn, ranking)
        return NotifStore.get(sbn.key)!!
    }

    @Test
    fun appSearchSuggestsAppsThatNotifiedButNotRunningWork() {
        val chat = post(notification(listOf("hi" to 1000L)), time = 1000, id = 1, pkg = "example.chat")
        val mail = post(notification(listOf("hello again" to 3000L)), time = 3000, id = 2, pkg = "example.mail")
        val steps = Notification.Builder(context, "steps")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("1,204 steps")
            .setOngoing(true)
            .build()
        val running = post(steps, time = 5000, id = 3, pkg = "example.steps")
        assertEquals(Kind.RUNNING, running.kind)
        val last = Prefs.lastNotified
        assertEquals(setOf(chat.appId, mail.appId), last.keys)
        assertTrue("The app that notified later is newer", last.getValue(mail.appId) > last.getValue(chat.appId))
    }

    @Test
    fun chronotifsOwnUpdateNoticeShowsInNewButIsNoSearchSuggestion() {
        val update = plain("Chronotif 0.3.3 is available", 1000, 1, BuildConfig.APPLICATION_ID)
        assertTrue("The update notice is listed", NotifStore.visible().contains(update))
        assertEquals("and counts as New", 1, NotifStore.newCount())
        assertFalse("Search doesn't suggest Chronotif", Prefs.lastNotified.containsKey(update.appId))
    }

    @Test
    fun whenAppsNotifiedIsWrittenOnceABurstSettlesAndKeptAcrossARestart() {
        val saved = context.getSharedPreferences("chronotif", Context.MODE_PRIVATE)
        val chat = plain("hi", 1000, 1, "example.chat")
        val mail = plain("hello", 2000, 2, "example.mail")
        assertEquals("Search sees each arrival at once", setOf(chat.appId, mail.appId), Prefs.lastNotified.keys)
        assertNull("but the file isn't rewritten per arrival", saved.getString("last_notified", null))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
        assertNotNull("It's written once the burst settles", saved.getString("last_notified", null))

        val shop = plain("parcel", 3000, 3, "example.shop")
        Prefs.flushNotified()
        Prefs.init(context)
        assertEquals("A restart reads back what was flushed", setOf(chat.appId, mail.appId, shop.appId), Prefs.lastNotified.keys)
    }

    @Test
    fun demoModeShowsOnlyTheMadeUpDemoAppsAndStaysOnAfterARestart() {
        val real = post(notification("real chat"), time = 1000, id = 1, pkg = "example.chat")
        post(notification("demo chat"), time = 2000, id = 2, pkg = DemoMode.PREFIX + "chat")
        DemoMode.set(context, true)
        DemoMode.init(context)
        assertNull("Real notifications aren't even kept", NotifStore.get(real.key))
        @Suppress("DEPRECATION")
        val arriving = StatusBarNotification("example.mail", "example.mail", 3, null, 1000, 0, 0,
            notification("another real one"), Process.myUserHandle(), 3000)
        NotifStore.post(arriving, ranking)
        assertNull("One arriving in demo mode isn't kept either", NotifStore.get(arriving.key))
        withLockList { list, container ->
            list.render()
            val shown = shownTexts(container)
            assertTrue(shown.contains("demo chat"))
            assertFalse("A real notification must never reach a recording", shown.contains("real chat"))
        }
        assertEquals(1, NotifStore.newCount())
        DemoMode.set(context, false)
    }

    @Test
    fun silentIncomingMessageReturnsToNewWhileTheCheckedOneStaysEarlier() {
        post(notification("first"))
        Prefs.markChecked(1000)
        post(notification("first", "second"), 2000)
        assertEquals("The new message must not remain trapped in Earlier", 1, NotifStore.newCount())

        withLockList { list, container ->
            list.render()
            val shown = shownTexts(container)
            assertTrue(shown.contains("second"))
            assertTrue("The checked message moved to Earlier",
                shown.indexOf("second") < shown.indexOf("EARLIER") && shown.indexOf("EARLIER") < shown.indexOf("first"))
        }
    }

    /** [pkg]'s [Entry.appId] in this profile. */
    private fun appId(pkg: String) = "$pkg|${Process.myUserHandle().hashCode()}"

    private fun plain(title: String, time: Long, id: Int, pkg: String) = post(
        Notification.Builder(context, "updates").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText("$title text").build(), time, id, pkg)

    private fun <T> withLockView(block: (LockActivity) -> T): T {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val controller = Robolectric.buildActivity(LockActivity::class.java).setup()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            return block(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    /** Text the lock-screen view shows: visible, not faded out, and with every parent the same. */
    private fun seen(view: View): List<String> = when {
        view.visibility != View.VISIBLE || view.alpha == 0f -> emptyList()
        view is TextView -> listOf(view.text.toString())
        view is ViewGroup -> (0 until view.childCount).flatMap { seen(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun LockActivity.scroll() = views(window.decorView).filterIsInstance<android.widget.ScrollView>().single()

    @Test
    fun theLockScreenViewRestsWithNewAsAPileThatUnfoldsAsItScrolls() {
        plain("Old news", 500, 1, "example.news")
        Prefs.markChecked(1000)
        plain("Parcel", 2000, 2, "example.shop")
        plain("Meeting", 3000, 3, "example.calendar")
        plain("Lunch?", 4000, 4, "example.chat")
        withLockView { activity ->
            var shown = seen(activity.window.decorView)
            assertTrue("The newest New card shows whole", shown.contains("Lunch?"))
            assertFalse("The rest of New is folded under it", shown.contains("Meeting") || shown.contains("Parcel"))
            assertTrue("with a count of what's folded", shown.contains("2 more"))
            assertFalse("Earlier stays folded too", shown.contains("Old news"))

            val scroll = activity.scroll()
            scroll.scrollTo(0, 10_000)
            shadowOf(Looper.getMainLooper()).idle()
            shown = seen(activity.window.decorView)
            assertEquals("Unfolded in the same order, then Earlier",
                listOf("Lunch?", "Meeting", "Parcel", "Old news"),
                shown.filter { it in setOf("Lunch?", "Meeting", "Parcel", "Old news") })
            assertFalse(shown.contains("2 more"))
        }
    }

    @Test
    fun aLongListStaysFoldedUnderThePileUntilItUnfoldsAndFoldsAgain() {
        val older = (1..40).map { "Earlier $it" }
        older.forEachIndexed { i, title -> plain(title, 500L - i, 100 + i, "example.app$i") }
        Prefs.markChecked(1000)
        plain("Lunch?", 4000, 1, "example.chat")
        withLockView { activity ->
            var shown = seen(activity.window.decorView)
            assertTrue(shown.contains("Lunch?"))
            assertTrue("Nothing in Earlier shows at rest, on screen or off", older.none { it in shown })

            val scroll = activity.scroll()
            scroll.scrollTo(0, 100_000)
            shadowOf(Looper.getMainLooper()).idle()
            shown = seen(activity.window.decorView)
            assertEquals("Unfolded, every card shows, newest first", listOf("Lunch?") + older, shown.filter { it == "Lunch?" || it in older })

            scroll.scrollTo(0, 0)
            shadowOf(Looper.getMainLooper()).idle()
            shown = seen(activity.window.decorView)
            assertTrue(shown.contains("Lunch?"))
            assertTrue("Back at rest, it all folds again", older.none { it in shown })
        }
    }

    @Test
    fun aPriorityAppsCardSitsAboveNewUntilOpenedAndAQuietAppsIsNeverNew() {
        // These cards are dated near 1970, so the Priority time limit is off.
        Prefs.priorityLimitHours = 0
        CardSource.Real.setAppLevel(appId("example.bank"), app.chronotif.core.Level.PRIORITY)
        CardSource.Real.setAppLevel(appId("example.promo"), app.chronotif.core.Level.QUIET)
        plain("Old news", 500, 1, "example.news")
        Prefs.markChecked(1000)
        plain("Your code is 4821", 2000, 2, "example.bank")
        plain("Lunch?", 3000, 3, "example.chat")
        plain("50% off", 4000, 4, "example.promo")
        assertEquals("The bank's card and the chat are announced, the promo isn't", 2, NotifStore.newCount())

        fun order() = withLockList { list, container ->
            list.render()
            shownTexts(container).filter {
                it.startsWith("PRIORITY") || it.startsWith("NEW") || it == "EARLIER" ||
                    it in setOf("Your code is 4821", "Lunch?", "50% off", "Old news")
            }
        }
        assertEquals("Priority above New, though older; the Quiet card in Earlier at its own time",
            listOf("PRIORITY  1", "Your code is 4821", "NEW  1", "Lunch?", "EARLIER", "50% off", "Old news"), order())

        // A check moves New to Earlier, but the Priority card stays up, without being announced again.
        Prefs.markChecked(5000)
        assertEquals(listOf("PRIORITY  1", "Your code is 4821", "EARLIER", "50% off", "Lunch?", "Old news"), order())
        assertEquals(0, NotifStore.newCount())

        // Opening it deals with it.
        Prefs.markOpened(NotifStore.visible().first { it.pkg == "example.bank" }.key, at = 6000)
        assertEquals(listOf("EARLIER", "50% off", "Lunch?", "Your code is 4821", "Old news"), order())
    }

    @Test
    fun anAppNoLongerPriorityTakesItsCardsToEarlierAndNothingCheckedComesBackUp() {
        // These cards are dated near 1970, so the Priority time limit is off.
        Prefs.priorityLimitHours = 0
        plain("Old bank news", 500, 1, "example.bank")
        Prefs.markChecked(1000)
        plain("Your code is 4821", 2000, 2, "example.bank")
        CardSource.Real.setAppLevel(appId("example.bank"), app.chronotif.core.Level.PRIORITY)
        fun priority() = withLockList { list, container ->
            list.render()
            val shown = shownTexts(container)
            shown.takeWhile { it != "EARLIER" }.filter { it == "Old bank news" || it == "Your code is 4821" }
        }
        assertEquals("The New card went along; the checked one stayed in Earlier", listOf("Your code is 4821"), priority())
        CardSource.Real.setAppLevel(appId("example.bank"), app.chronotif.core.Level.NORMAL)
        assertEquals(emptyList<String>(), priority())
        assertEquals("Leaving Priority counts as a check", 0, NotifStore.newCount())
    }

    @Test
    fun anExcludedAppLeavesChronotifAndComesBackNewOnlyForWhatArrivedSinceTheCheck() {
        plain("Old sale", 500, 1, "example.shop")
        Prefs.markChecked(1000)
        val now = System.currentTimeMillis()
        CardSource.Real.setAppLevel(appId("example.shop"), app.chronotif.core.Level.EXCLUDED)
        val sale = plain("Sale today", now + 1000, 2, "example.shop")
        assertFalse("Chronotif leaves it out", NotifStore.visible().contains(sale))
        assertEquals(0, NotifStore.newCount())
        assertNotNull("Android's notification is untouched", NotifStore.get(sale.key))
        withLockList { list, container ->
            list.render()
            assertFalse(shownTexts(container).contains("Sale today"))
        }
        CardSource.Real.setAppLevel(appId("example.shop"), app.chronotif.core.Level.NORMAL)
        assertEquals("What arrived while Excluded comes back New; the checked card stays Earlier", 1, NotifStore.newCount())
    }

    @Test
    fun aChannelWithItsOwnLevelLeavesTheAppsOtherChannelsAlone() {
        fun on(channel: String, title: String, time: Long, id: Int) = post(
            Notification.Builder(context, channel).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).build(), time, id, "example.shop")
        val promo = on("promos", "50% off", 2000, 1)
        val order = on("orders", "Your parcel", 3000, 2)
        assertEquals(listOf("orders", "promos"), SeenChannels.channels(appId("example.shop")).map { it.id }.sorted())
        CardSource.Real.setChannelLevel(appId("example.shop"), "promos", app.chronotif.core.Level.EXCLUDED)
        assertEquals(listOf(order.key), NotifStore.visible().map { it.key })
        // Excluding the whole app leaves the channel out too; bringing it back keeps the channel's own level.
        CardSource.Real.setAppLevel(appId("example.shop"), app.chronotif.core.Level.EXCLUDED)
        assertTrue(NotifStore.visible().isEmpty())
        CardSource.Real.setAppLevel(appId("example.shop"), app.chronotif.core.Level.NORMAL)
        assertFalse(NotifStore.visible().contains(promo))
        CardSource.Real.setChannelLevel(appId("example.shop"), "promos", null)
        assertTrue("Following its app again, it's back", NotifStore.visible().any { it.key == promo.key })
    }

    @Test
    fun excludingAnAppIsACheckOfAChannelWithItsOwnLevelToo() {
        val now = System.currentTimeMillis()
        val code = post(Notification.Builder(context, "codes").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Your code is 4821").build(), now - 1000, 1, "example.bank")
        CardSource.Real.setChannelLevel(appId("example.bank"), "codes", app.chronotif.core.Level.PRIORITY)
        assertTrue(CardSource.Real.place(code, now).priority && code.alertTime > CardSource.Real.place(code, now).since)
        CardSource.Real.setAppLevel(appId("example.bank"), app.chronotif.core.Level.EXCLUDED)
        CardSource.Real.setAppLevel(appId("example.bank"), app.chronotif.core.Level.NORMAL)
        val back = CardSource.Real.place(code, System.currentTimeMillis())
        assertTrue("The channel keeps its own level", back.priority)
        assertTrue("but what it showed before the exclusion counts as checked", code.alertTime <= back.since)
    }

    @Test
    fun aPinnedCardSitsInPriorityThroughChecksAndOpensUntilUnpinned() {
        plain("Boarding pass", 500, 1, "example.air")
        Prefs.markChecked(1000)
        plain("Lunch?", 3000, 2, "example.chat")
        val pass = NotifStore.visible().first { it.pkg == "example.air" }
        CardSource.Real.pin(pass, Prefs.PIN_FOREVER)
        fun order() = withLockList { list, container ->
            list.render()
            shownTexts(container).filter {
                it.startsWith("PRIORITY") || it.startsWith("NEW") || it == "EARLIER" || it in setOf("Boarding pass", "Lunch?")
            }
        }
        assertEquals("Pinned, a checked card sits in Priority",
            listOf("PRIORITY  1", "Boarding pass", "NEW  1", "Lunch?"), order())
        Prefs.markChecked(5000)
        Prefs.markOpened(pass.key, at = 6000)
        assertEquals("Neither a check nor opening it unpins it", listOf("PRIORITY  1", "Boarding pass", "EARLIER", "Lunch?"), order())
        CardSource.Real.unpin(pass)
        assertEquals(listOf("EARLIER", "Lunch?", "Boarding pass"), order())
        // A pin that has ended is as good as none.
        CardSource.Real.pin(pass, System.currentTimeMillis() - 1)
        assertEquals(listOf("EARLIER", "Lunch?", "Boarding pass"), order())
    }

    @Test
    fun aPinGoesWithItsNotificationButNotWithASnooze() {
        val pass = plain("Boarding pass", 500, 1, "example.air")
        CardSource.Real.pin(pass, Prefs.PIN_FOREVER)
        Prefs.snoozed(pass.key, System.currentTimeMillis() + 60_000)
        NotifStore.remove(pass.key, ranking)
        assertEquals("Snoozed, it keeps its pin", Prefs.PIN_FOREVER, Prefs.pinnedUntil(pass.key))
        plain("Boarding pass", 500, 1, "example.air")
        NotifStore.remove(pass.key, ranking)
        assertEquals("Gone for good, the pin goes too", 0L, Prefs.pinnedUntil(pass.key))
    }

    @Test
    fun onTheLockScreenAPriorityCardTopsThePileAboveNewerNewOnes() {
        // These cards are dated near 1970, so the Priority time limit is off.
        Prefs.priorityLimitHours = 0
        CardSource.Real.setAppLevel(appId("example.bank"), app.chronotif.core.Level.PRIORITY)
        Prefs.markChecked(1000)
        plain("Your code is 4821", 2000, 1, "example.bank")
        plain("Lunch?", 3000, 2, "example.chat")
        withLockView { activity ->
            val shown = seen(activity.window.decorView)
            assertTrue("The Priority card rests whole", shown.contains("Your code is 4821"))
            assertFalse("New folds under it", shown.contains("Lunch?"))
            assertTrue(shown.contains("1 more"))
        }
    }

    @Test
    fun aCardShowsWhatItsNotificationSaysNowAfterARepostOrWhenTheLockScreenHidesIt() {
        Prefs.markChecked(1000)
        plain("Parcel", 2000, 1, "example.shop")
        withLockList { list, container ->
            list.render()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(shownTexts(container).contains("Parcel"))
            plain("Parcel delivered", 3000, 1, "example.shop")
            list.render()
            shadowOf(Looper.getMainLooper()).idle()
            var shown = shownTexts(container)
            assertTrue("A repost shows its new text", shown.contains("Parcel delivered") && !shown.contains("Parcel"))
            Prefs.lockHideContent = true
            list.render()
            shadowOf(Looper.getMainLooper()).idle()
            shown = shownTexts(container)
            assertFalse("Hidden on the lock screen, its text goes", shown.contains("Parcel delivered"))
        }
    }

    @Test
    fun aPriorityAppStackOnTopOfThePileOpensInPlace() {
        // These cards are dated near 1970, so the Priority time limit is off.
        Prefs.priorityLimitHours = 0
        CardSource.Real.setAppLevel(appId("example.bank"), app.chronotif.core.Level.PRIORITY)
        Prefs.markChecked(1000)
        plain("Payment sent", 2000, 1, "example.bank")
        plain("Your code is 4821", 3000, 2, "example.bank")
        plain("Lunch?", 4000, 3, "example.chat")
        withLockList { list, container ->
            list.render()
            assertEquals("The bank's stack, then Lunch?", 2, list.pilePieces)
            assertFalse(shownTexts(container).contains("Payment sent"))
            assertTrue(list.openPileCard())
            assertTrue(list.pileOpened)
            assertTrue("Both of the stack's cards show", shownTexts(container).containsAll(listOf("Your code is 4821", "Payment sent")))
            list.closePileCard()
            assertFalse(list.pileOpened)
        }
    }

    @Test
    fun withNothingNewTheLockScreenViewRestsAsTheClockAndAnEarlierLine() {
        plain("Old news", 500, 1, "example.news")
        plain("Older news", 400, 2, "example.mail")
        Prefs.markChecked(1000)
        withLockView { activity ->
            val shown = seen(activity.window.decorView)
            assertTrue(shown.contains("2 earlier"))
            assertFalse(shown.contains("Old news"))
        }
    }

    @Test
    fun backFoldsTheOpenListIntoThePileThenLeavesTheLockScreenView() {
        plain("Lunch?", 4000, 1, "example.chat")
        plain("Meeting", 3000, 2, "example.calendar")
        withLockView { activity ->
            val scroll = activity.scroll()
            scroll.scrollTo(0, 10_000)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(seen(activity.window.decorView).contains("Meeting"))
            activity.back()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertFalse(activity.isFinishing)
            assertEquals(0, scroll.scrollY)
            assertFalse(seen(activity.window.decorView).contains("Meeting"))
            activity.back()
            assertTrue(activity.isFinishing)
        }
    }

    /** A conversation of [texts], sent in order from [from], with a Mark as read button. */
    private fun chat(vararg texts: String, from: Long, id: Int = 5): Entry {
        val pending = android.app.PendingIntent.getBroadcast(context, id, Intent("test.read"),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(context, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setStyle(Notification.MessagingStyle(me).also { style ->
                texts.forEachIndexed { i, text -> style.addMessage(text, from + i, sender) }
            })
            .addAction(Notification.Action.Builder(null, "Mark as read", pending).build())
            .build()
        return post(n, from + texts.size - 1, id, "example.chat")
    }

    private fun LockActivity.tapOn(text: String) {
        val v = views(window.decorView).filterIsInstance<TextView>().first { it.isShown && it.text.toString() == text }
        val at = IntArray(2).also { v.getLocationInWindow(it) }
        tapAt(at[0] + v.width / 2f, at[1] + v.height / 2f)
    }

    private fun LockActivity.bigClock() = views(window.decorView).filterIsInstance<TextClock>().maxBy { it.textSize }

    private fun LockActivity.clockAlpha(): Float = bigClock().let { c ->
        generateSequence(c as View) { it.parent as? View }.fold(1f) { a, v -> a * v.alpha }
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun tappingThePilesConversationStackOpensJustThatStackInPlace() {
        plain("Old news", 500, 1, "example.news")
        Prefs.markChecked(1000)
        plain("Meeting", 1500, 2, "example.calendar")
        chat("on my way", "see you at 5", from = 2000)
        withLockView { activity ->
            assertFalse("Folded, the stack shows only its latest", seen(activity.window.decorView).contains("on my way"))
            activity.tapOn("see you at 5")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            val shown = seen(activity.window.decorView)
            assertTrue("The stack opens into its messages", shown.contains("on my way") && shown.contains("see you at 5"))
            assertTrue("with the newest one's buttons", shown.contains("Mark as read"))
            assertFalse("The rest of New stays folded", shown.contains("Meeting"))
            assertTrue("under its count", shown.contains("1 more"))
            assertFalse("and Earlier stays folded", shown.contains("Old news") || shown.contains("EARLIER"))
            assertEquals("The clock stays", 1f, activity.clockAlpha())
            assertFalse("Opening the card asks for no unlock", unlockAsked)

            activity.back()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertFalse("Back closes the card first", seen(activity.window.decorView).contains("on my way"))
            assertFalse(activity.isFinishing)
            activity.back()
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun tappingThePilesCountUnfoldsTheWholeList() {
        plain("Old news", 500, 1, "example.news")
        Prefs.markChecked(1000)
        plain("Meeting", 1500, 2, "example.calendar")
        chat("on my way", "see you at 5", from = 2000)
        withLockView { activity ->
            activity.tapOn("1 more")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            val shown = seen(activity.window.decorView)
            assertTrue("New unfolds, then Earlier", shown.contains("Meeting") && shown.contains("Old news"))
            assertFalse("The stack itself stays as it was", shown.contains("on my way"))
        }
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun aPileStackTooTallForTheRoomPushesTheClockUp() {
        Prefs.markChecked(1000)
        plain("Meeting", 1500, 2, "example.calendar")
        chat(*Array(10) { "message $it" }, from = 2000)
        withLockView { activity ->
            activity.tapOn("message 9")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            val shown = seen(activity.window.decorView)
            assertTrue("The stack is open", shown.contains("message 0"))
            assertFalse("The rest stays folded", shown.contains("Meeting"))
            assertTrue("The clock gives way", activity.clockAlpha() < 1f)
            assertTrue("The stack rests scrolled", activity.scroll().scrollY > 0)
        }
    }

    /** Where the big clock's top and bottom are on screen, after any move. */
    private fun LockActivity.clockSpan(): Pair<Int, Int> {
        val c = bigClock()
        val at = IntArray(2).also { c.getLocationOnScreen(it) }
        return at[1] to at[1] + c.height
    }

    private fun LockActivity.onScreenTop(text: String): Int {
        val v = views(window.decorView).filterIsInstance<TextView>().first { it.isShown && it.text.toString() == text }
        return IntArray(2).also { v.getLocationOnScreen(it) }[1]
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun clockPositionAndSizeMoveAndGrowTheClockWhichRisesToClearThePile() {
        Prefs.markChecked(1000)
        plain("Meeting", 1500, 2, "example.calendar")
        chat(*Array(10) { "message $it" }, from = 2000)
        val (topAtTop, _) = withLockView { it.clockSpan() }
        Prefs.lockClockPosition = 100
        Prefs.lockClockSize = LockClock.SIZE_MAX
        withLockView { activity ->
            assertEquals("Clock size sets the clock's size in sp", activity.resources.displayMetrics.scaledDensity * LockClock.SIZE_MAX,
                activity.bigClock().textSize, 0.5f)
            val (top, bottom) = activity.clockSpan()
            assertTrue("Clock position rests it lower", top > topAtTop + activity.dp(200))
            assertTrue("and clear of the Pile", bottom < activity.onScreenTop("message 9"))
            assertEquals(1f, activity.clockAlpha())

            activity.tapOn("message 9")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            assertTrue("An opened stack too tall for the room still pushes it up", activity.clockAlpha() < 1f)
        }
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun withNothingNewALoweredClockRestsJustAboveTheEarlierLine() {
        plain("Old news", 500, 1, "example.news")
        Prefs.markChecked(1000)
        Prefs.lockClockPosition = 100
        withLockView { activity ->
            val (_, bottom) = activity.clockSpan()
            val line = activity.onScreenTop("1 earlier")
            assertTrue("It goes all the way down", bottom > line - activity.dp(80))
            assertTrue("and stays clear of the line", bottom <= line - activity.dp(LockClock.CLEARANCE_DP) + 1)
        }
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun aLoweredClockGoesToTheTopWhileArtworkShows() {
        Prefs.markChecked(1000)
        plain("Lunch?", 4000, 2, "example.chat")
        val (topAtTop, _) = withLockView { it.clockSpan() }
        Prefs.lockClockPosition = 100
        song("Garden", playing = false)
        withLockView { activity ->
            assertNotNull(activity.bigArtwork())
            assertEquals("The artwork keeps its room", topAtTop, activity.clockSpan().first)
        }
    }

    private fun song(title: String, playing: Boolean, id: Int = 9): Entry {
        val art = android.graphics.Bitmap.createBitmap(300, 300, android.graphics.Bitmap.Config.ARGB_8888)
            .apply { eraseColor(0xFF2E7D32.toInt()) }
        val n = Notification.Builder(context, "media").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title).setContentText("Artist").setLargeIcon(art)
            .setStyle(Notification.MediaStyle()).setOngoing(playing).build()
        return post(n, 2500, id, "example.music")
    }

    /** The large artwork the lock-screen view draws over the list, if it shows. */
    private fun LockActivity.bigArtwork(): android.widget.ImageView? {
        val player = views(window.decorView).filterIsInstance<MediaPlayerView>().first()
        val art = player.artwork ?: return null
        return views(window.decorView).filterIsInstance<android.widget.ImageView>()
            .firstOrNull { it !== player.thumb && it.drawable === art && it.isShownInTree() }
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun aMediaPlayersArtworkRestsLargeAboveThePileAndShrinksIntoThePlayerAsItScrolls() {
        plain("Old news", 500, 1, "example.news")
        Prefs.markChecked(1000)
        plain("Lunch?", 4000, 2, "example.chat")
        song("Garden", playing = false)
        withLockView { activity ->
            val big = activity.bigArtwork()
            assertNotNull("The artwork rests large", big)
            assertTrue("bigger than the thumbnail", big!!.width > activity.dp(64) * 2)
            val shown = seen(activity.window.decorView)
            assertTrue("The player shows under it", shown.contains("Garden"))
            assertTrue("and New's Pile under the player", shown.contains("Lunch?"))
            assertFalse("Earlier stays folded", shown.contains("Old news"))
            val backdrop = views(activity.window.decorView).filterIsInstance<android.widget.ImageView>()
                .first { it.layoutParams.width == -1 && it.layoutParams.height == -1 }
            assertEquals("A blurred copy stands in for the wallpaper", View.VISIBLE, backdrop.visibility)

            activity.scroll().scrollTo(0, 10_000)
            shadowOf(Looper.getMainLooper()).idle()
            assertNull("Scrolled open, the artwork is back in the player", activity.bigArtwork())
            assertEquals("The backdrop stays", View.VISIBLE, backdrop.visibility)
            assertTrue(seen(activity.window.decorView).contains("Old news"))

            activity.back()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertNotNull("Back brings it back", activity.bigArtwork())
        }
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp")
    fun aPrivateLockScreenShowsNoLargeArtwork() {
        Prefs.lockHideContent = true
        plain("Lunch?", 4000, 2, "example.chat")
        song("Garden", playing = true)
        withLockView { activity ->
            assertNull(activity.bigArtwork())
            assertFalse(seen(activity.window.decorView).contains("Garden"))
        }
    }

    @Test
    fun playingMediaBringsUpTheLockScreenViewButPausedMediaDoesNot() {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        Prefs.lockMode = Prefs.LOCK_WHEN_NEW
        song("Garden", playing = false)
        assertFalse(LockPolicy.shouldShow(context))
        song("Garden", playing = true)
        assertTrue(LockPolicy.shouldShow(context))
    }

    @Test
    fun newMessagesStackInNewAndOpenIntoOneCardEach() {
        post(notification(listOf("seen" to 900L)), 900)
        Prefs.markChecked(1000)
        post(notification(listOf("seen" to 900L, "Jiah" to 1100L, "Gawd damn" to 1200L)), 1200)
        withLockList { _, container ->
            NotifList(object : NotifList.Host {
                override val context: Context = container.context
                override fun launched() {}
                override fun guarded(action: () -> Unit) = action()
            }, container, onLock = false).render()
            var shown = shownTexts(container)
            assertTrue("Collapsed to the latest, with a count", shown.containsAll(listOf("Gawd damn", "2")))
            assertFalse(shown.contains("Jiah"))

            views(container).filterIsInstance<app.chronotif.ui.StackView>().single { it.isShown || it.visibility == View.VISIBLE }
                .card.performClick()
            shown = shownTexts(container)
            assertTrue(shown.containsAll(listOf("Jiah", "Gawd damn", "Show less")))
            assertTrue("Newest first", shown.indexOf("Gawd damn") < shown.indexOf("Jiah"))
            assertTrue("The checked message sits in its own Earlier stack", shown.contains("seen"))
            assertTrue(shown.indexOf("Jiah") < shown.indexOf("seen"))
        }
    }

    @Test
    fun tappingAnOpenStacksNameClosesIt() {
        post(notification(listOf("Jiah" to 1100L, "Gawd damn" to 1200L)), 1200)
        withPanelList { list, container ->
            list.render()
            views(container).filterIsInstance<app.chronotif.ui.StackView>().single().card.performClick()
            val showLess = views(container).filterIsInstance<TextView>().single { it.text == "Show less" }
            val header = showLess.parent as ViewGroup
            assertFalse("Touches on the name fall through to the header", header.getChildAt(0).isClickable)
            header.performClick()
            val shown = shownTexts(container)
            assertFalse(shown.contains("Show less"))
            assertFalse("Collapsed again", shown.contains("Jiah"))
            assertTrue(shown.contains("Gawd damn"))
        }
    }

    @Test
    fun floatingCardShortTapsToggleAndLongPressOpensOriginalNotification() {
        val pi = android.app.PendingIntent.getActivity(context, 42,
            Intent(context, Activity::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        val e = post(Notification.Builder(context, "updates")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Test card")
            .setContentText("Test body")
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(context, android.R.drawable.ic_dialog_info),
                "Test action", pi).build())
            .build(), pkg = Entry.SAMPLE_PREFIX + "taptest")
        val c = Content.of(context, e, false)
        withPanelList { _, container ->
            var toggles = 0
            var opens = 0
            var genericTaps = 0
            var actions = 0
            val callbacks = object : app.chronotif.ui.CardCallbacks {
                override fun onTap(e: Entry, c: Content) { genericTaps++ }
                override fun onFloatingLongPress(e: Entry) { opens++ }
                override fun onToggleExpand(e: Entry, id: String) { toggles++ }
                override fun onAction(e: Entry, id: String, index: Int) { actions++ }
                override fun onSendReply(e: Entry, id: String, index: Int, text: CharSequence) {}
                override fun onDismiss(e: Entry) {}
                override fun onViewImages(anchor: View, e: Entry, items: List<Viewable>, start: Int) {}
                override fun onPreview(anchor: View, e: Entry, c: Content, at: Long) {}
            }
            val card = app.chronotif.ui.CardView(container.context, callbacks, inlineLockDetails = true,
                allowHeightMorph = { false })
            (container.context as Activity).setContentView(container)
            container.addView(card)
            fun bind(expanded: Boolean, content: Content = c) {
                try {
                    card.bind(e, content, app.chronotif.ui.CardView.Style.FULL,
                        expanded, -1, app.chronotif.ui.Ui.Today())
                } catch (failure: Exception) {
                    // Keep the source frame in the test failure even when CI truncates stacks.
                    throw AssertionError("Floating card bind(expanded=$expanded): ${failure.stackTraceToString()}", failure)
                }
            }
            bind(false)
            card.performClick()
            assertEquals(1, toggles)
            assertEquals(0, opens)
            bind(true)
            card.performClick()
            assertEquals(2, toggles)
            views(card).filterIsInstance<TextView>().first { it.text == "Test card" }.performClick()
            assertEquals(3, toggles)
            assertEquals(0, opens)
            views(card).filterIsInstance<TextView>().first { it.text == "Test action" }.performClick()
            assertEquals(1, actions)
            assertEquals(0, opens)
            card.performLongClick()
            assertEquals(1, opens)
            var group = 0
            card.tapOverride = { group++ }
            card.performClick()
            assertEquals(1, group)
            assertEquals(3, toggles)
            card.performLongClick()
            assertEquals(2, opens)
            card.tapOverride = null
            bind(false, Content.of(context, e, true))
            card.performClick()
            assertEquals(3, toggles)
            assertEquals(2, opens)
            // No floating card interaction may use the ordinary launch callback.
            assertEquals(0, genericTaps)
        }
    }

    @Test
    fun withSwipeToClearOffASwipeLeavesTheCardInPlace() {
        val n = Notification.Builder(context, "updates")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentText("Your order shipped")
            .build()
        post(n, pkg = "example.shop")
        fun swipe(card: app.chronotif.ui.CardView): Boolean {
            measure(card, 1000)
            fun ev(action: Int, x: Float) = android.view.MotionEvent.obtain(0, 0, action, x, 50f, 0)
            card.swipe.onTouch(card, ev(android.view.MotionEvent.ACTION_DOWN, 100f))
            card.swipe.onTouch(card, ev(android.view.MotionEvent.ACTION_MOVE, 400f))
            card.swipe.onTouch(card, ev(android.view.MotionEvent.ACTION_MOVE, 800f))
            assertTrue("A sideways drag is taken, so it never ends as a tap",
                card.swipe.onTouch(card, ev(android.view.MotionEvent.ACTION_UP, 800f)))
            return card.swipe.dismissing
        }
        withPanelList { list, container ->
            Prefs.swipeToClear = false
            list.render()
            val card = views(container).filterIsInstance<app.chronotif.ui.CardView>().single()
            assertFalse(swipe(card))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            assertEquals("It springs back", 0f, card.translationX)
            Prefs.swipeToClear = true
            assertTrue("Turning it back on needs no rebuild", swipe(card))
        }
    }

    @Test
    fun aSnoozedNotificationComesBackAsNew() {
        val e = post(notification(listOf("see you at 8" to 900L)), 1000)
        Prefs.markChecked(5000)
        assertEquals(0, NotifStore.newCount())
        Prefs.snoozed(e.key, until = 6000)
        NotifStore.remove(e.key, ranking)
        // Android posts it again unchanged, with its old post time.
        val back = post(notification(listOf("see you at 8" to 900L)), 1000)
        assertTrue(back.alertTime > 5000)
        assertEquals(1, NotifStore.newCount())
        // Only once: a later quiet update is an update, not another return.
        NotifStore.remove(e.key, ranking)
        assertTrue(post(notification(listOf("see you at 8" to 900L)), 1000).alertTime < 5000)
    }

    @Test
    fun thePreviewOffersSnoozeAndClearAndClearHidesThatMessage() {
        val e = post(notification(listOf("one" to 1100L, "two" to 1200L)), 1200)
        withPanelList { list, container ->
            (container.context as Activity).setContentView(container)
            list.render()
            views(container).filterIsInstance<app.chronotif.ui.StackView>().single().card.performClick()
            val card = views(container).filterIsInstance<app.chronotif.ui.CardView>()
                .first { "one" in texts(it) && "two" !in texts(it) }
            card.performLongClick()
            val root = container.rootView as ViewGroup
            fun button(label: String) = views(root).filterIsInstance<TextView>().single { it.text == label && it.isShownInTree() }
            button("Snooze").performClick()
            assertTrue(shownTexts(root).containsAll(listOf("15 minutes", "1 hour", "3 hours", "Tomorrow morning", "Pick a time…")))
            button("Pick a time…").performClick()
            assertTrue("A time picker, and a button saying when",
                views(root).any { it is android.widget.TimePicker && it.isShownInTree() } &&
                    shownTexts(root).any { it.startsWith("Snooze until") })
            assertFalse("The choices replace the buttons", shownTexts(root).contains("Clear"))
            app.chronotif.ui.Overlay.dismissTop(root)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            card.performLongClick()
            button("Clear").performClick()
            val one = Content.of(context, e, false).messages.first { it.line.endsWith("one") }.id
            assertEquals(setOf(one), NotifStore.hiddenMessages(e.key))
            assertNotNull("The rest of the conversation stays", NotifStore.get(e.key))
        }
    }

    @Test
    fun swipingAwayEveryMessageCardClearsTheConversationInAndroid() {
        val e = post(notification(listOf("one" to 1100L, "two" to 1200L)), 1200)
        withClearingPanelList { list, container, dismissed ->
            (container.context as Activity).setContentView(container)
            list.render()
            views(container).filterIsInstance<app.chronotif.ui.StackView>().single().card.performClick()
            fun messageCard(text: String) = views(container).filterIsInstance<app.chronotif.ui.CardView>()
                .first { card -> texts(card).any { it.endsWith(text) } && texts(card).none { it.endsWith(if (text == "one") "two" else "one") } }
            messageCard("one").onSwiped()
            assertTrue("One message left: the chat stays in the system shade", dismissed.isEmpty())
            list.render()
            messageCard("two").onSwiped()
            assertEquals("Nothing left in Chronotif: the chat is cleared in Android too", listOf(e.key), dismissed)
        }
    }

    @Test
    fun swipingAMessageCardHidesOnlyThatMessage() {
        val e = post(notification(listOf("one" to 1100L, "two" to 1200L)), 1200)
        val c = Content.of(context, e, false)
        NotifStore.hideMessage(e.key, c.messages.first().id)
        shadowOf(Looper.getMainLooper()).idle()
        withLockList { list, container ->
            list.render()
            val shown = shownTexts(container)
            assertTrue(shown.contains("two"))
            assertFalse(shown.contains("one"))
            assertFalse("A single remaining message is a plain card", shown.contains("2"))
        }
        assertNotNull("The notification itself stays", NotifStore.get(e.key))
    }

    @Test
    fun aTitledOneToOneChatDoesNotPrefixItsMessagesWithTheSender() {
        // X titles one-to-one chats but marks them as not a group.
        val n = notification("damn")
        n.extras.putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, "natan")
        n.extras.putBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        assertEquals(listOf("damn"), Content.of(context, post(n), false).lines.map { it.toString() })
    }

    @Test
    fun aDmNamedOnlyByItsShortcutTakesTheShortcutLabelAndShowsItsSenderLine() {
        // As TikTok sends it: every name field reads "sent you a message", the text is empty,
        // and only the conversation shortcut knows who it's from.
        val them = Person.Builder().setName("sent you a message").setKey("them").build()
        val n = Notification.Builder(context, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("sent you a message")
            .setStyle(Notification.MessagingStyle(Person.Builder().setName("sent you a message").build())
                .addMessage("", 100, them))
            .build()
        @Suppress("DEPRECATION")
        val sbn = StatusBarNotification("example.chat", "example.chat", 7, null, 1000, 0, 0,
            n, Process.myUserHandle(), 1000)
        val shortcut = android.content.pm.ShortcutInfo.Builder(context, "dm")
            .setShortLabel("[samuel irvan] caramel").build()
        val ranking = object : Ranking() {
            override fun getConversationShortcutInfo() = shortcut
        }
        val c = Content.of(context, Entry(sbn, ranking, 1000), false)
        assertEquals("[samuel irvan] caramel", c.title.toString())
        assertEquals(listOf("sent you a message"), c.lines.map { it.toString() })
    }

    @Test
    fun aKeptPanelRetitlesAMessageCardWhenOnlyItsShortcutChanges() {
        fun named(label: String): Ranking {
            val shortcut = android.content.pm.ShortcutInfo.Builder(context, "chat").setShortLabel(label).build()
            return object : Ranking() {
                override fun getConversationShortcutInfo() = shortcut
            }
        }
        val e = post(notification("hi"))
        e.ranking = named("Old name")
        withPanelList { list, container ->
            list.render()
            assertTrue(shownTexts(container).contains("Old name"))
            // A ranking update changes the entry in place; the notification itself is the same.
            e.ranking = named("New name")
            list.render()
            val shown = shownTexts(container)
            assertTrue(shown.contains("New name"))
            assertFalse(shown.contains("Old name"))
        }
    }

    @Test
    fun expansionRetainsAllSuppliedMessages() {
        val messages = (1..9).map { "message $it" }
        val entry = post(notification(*messages.toTypedArray()))
        assertEquals(messages, Content.of(context, entry, false).lines.map { it.toString() })
    }

    @Test
    fun historicMessagesAreDisplayedWithoutBecomingNewArrivals() {
        val style = Notification.MessagingStyle(me)
            .addHistoricMessage(Notification.MessagingStyle.Message("old", 10, sender))
            .addMessage("latest", 100, sender)
        val n = Notification.Builder(context, "messages").setStyle(style).setOnlyAlertOnce(true).build()
        val entry = post(n)
        Prefs.markChecked(1000)
        style.addHistoricMessage(Notification.MessagingStyle.Message("older", 5, sender))
        val refreshed = post(Notification.Builder(context, "messages").setStyle(style).setOnlyAlertOnce(true).build(), 2000)
        assertEquals(listOf("older", "old", "latest"), Content.of(context, refreshed, false).lines.map { it.toString() })
        assertEquals(0, NotifStore.newCount())
        assertEquals(entry.alertTime, refreshed.alertTime)
    }

    @Test
    fun outgoingReplyAndRepostDoNotReturnAConversationToNew() {
        post(notification("incoming"))
        Prefs.markChecked(1000)
        val reply = Notification.MessagingStyle(me)
            .addMessage("incoming", 100, sender)
            .addMessage("my reply", 200, null as Person?)
        // Even an audible repost is not a new incoming message.
        val n = Notification.Builder(context, "messages").setStyle(reply).build()
        post(n, 2000)
        assertEquals(0, NotifStore.newCount())
        post(notification("incoming"), 3000)
        assertEquals(0, NotifStore.newCount())
    }

    @Test
    fun plainMessageUpdatesReturnToNewButTimestampRefreshesDoNot() {
        fun plain(text: String, time: Long) = Notification.Builder(context, "messages")
            .setCategory(Notification.CATEGORY_MESSAGE).setOnlyAlertOnce(true)
            .setContentTitle("Sender").setContentText(text).setWhen(time).build()
        post(plain("first", 1000))
        Prefs.markChecked(1000)
        post(plain("first", 2000), 2000)
        assertEquals(0, NotifStore.newCount())
        post(plain("second", 3000), 3000)
        assertEquals(1, NotifStore.newCount())
    }

    @Test
    fun quietProgressUpdateRemainsInEarlierAndRedactionHidesHistory() {
        val n = Notification.Builder(context, "work").setContentText("Downloading")
            .setOnlyAlertOnce(true).setProgress(100, 10, false).build()
        post(n)
        Prefs.markChecked(1000)
        post(Notification.Builder(context, "work").setContentText("Almost done")
            .setOnlyAlertOnce(true).setProgress(100, 90, false).build(), 2000)
        assertEquals(0, NotifStore.newCount())
        val private = post(notification("private one", "private two"), 3000)
        val content = Content.of(context, private, true)
        assertTrue(content.lines.isEmpty())
        assertFalse(content.expandable)
        assertFalse(content.text.toString().contains("private"))
    }

    @Test
    fun lockViewUsesTheKeyguardTimeoutAndStaysUntilScreenOff() {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val controller = Robolectric.buildActivity(LockActivity::class.java).setup()
        try {
            val timeout = WindowManager.LayoutParams::class.java.getField("userActivityTimeout")
                .getLong(controller.get().window.attributes)
            assertEquals("The display must sleep on the short keyguard timeout, not the normal one", 10_000L, timeout)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(11))
            assertFalse("Idle must not expose another stock lock-screen interval", controller.get().isFinishing)
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(controller.get().isFinishing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    // --- Double-tap to sleep (ADR 0014)

    private fun LockActivity.tapAt(x: Float, y: Float) {
        val looper = shadowOf(Looper.getMainLooper())
        val down = SystemClock.uptimeMillis()
        dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        looper.idleFor(Duration.ofMillis(40))
        dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0))
        looper.idle()
    }

    private fun LockActivity.doubleTapAt(x: Float, y: Float) {
        tapAt(x, y)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        tapAt(x, y)
    }

    /** Above the date, beside nothing: empty space on the lock-screen view. */
    private fun LockActivity.emptySpot() = dp(4).toFloat()

    private fun LockActivity.clockSpot(): Pair<Float, Float> {
        val clock = views(window.decorView).filterIsInstance<TextClock>().maxBy { it.textSize }
        val at = IntArray(2).also { clock.getLocationInWindow(it) }
        return at[0] + clock.width / 2f to at[1] + clock.height / 2f
    }

    private val unlockAsked: Boolean
        get() = ReflectionHelpers.getStaticField<KeyguardManager.KeyguardDismissCallback?>(
            ShadowKeyguardManager::class.java, "callback") != null

    private fun LockActivity.isDark() =
        window.attributes.screenBrightness == WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF

    private fun LockActivity.screenTimeout() =
        WindowManager.LayoutParams::class.java.getField("userActivityTimeout").getLong(window.attributes)

    @Test
    fun doubleTappingEmptySpaceTurnsTheScreenBlackAndLetsAndroidSleep() {
        plain("Lunch?", 4000, 1, "example.chat")
        withLockView { activity ->
            val spot = activity.emptySpot()
            activity.doubleTapAt(spot, spot)
            assertTrue("The screen goes black at once", activity.isDark())
            assertEquals("and asks for the shortest timeout, which Android raises to its minimum", 1L, activity.screenTimeout())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertFalse("A double tap never asks to unlock", unlockAsked)
            activity.back()
            assertFalse("Back doesn't reveal the stock lock screen while dark", activity.isFinishing)
            assertEquals("It isn't a check", 1, NotifStore.newCount())
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun onTheBlackScreenOnlyADoubleTapBringsTheViewBack() {
        plain("Lunch?", 4000, 1, "example.chat")
        withLockView { activity ->
            val spot = activity.emptySpot()
            activity.doubleTapAt(spot, spot)
            activity.tapAt(spot, spot)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertTrue("A single tap does nothing", activity.isDark())
            activity.doubleTapAt(spot, spot)
            assertFalse(activity.isDark())
            assertEquals("Back on the keyguard's own timeout", 10_000L, activity.screenTimeout())
            assertFalse(unlockAsked)
        }
    }

    @Test
    fun oneTapOnEmptySpaceWaitsForASecondBeforeAskingToUnlock() {
        plain("Lunch?", 4000, 1, "example.chat")
        withLockView { activity ->
            val spot = activity.emptySpot()
            activity.tapAt(spot, spot)
            assertFalse(unlockAsked)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
            assertTrue(unlockAsked)
            assertFalse(activity.isDark())
        }
    }

    @Test
    fun theClockIsntEmptySpace() {
        plain("Lunch?", 4000, 1, "example.chat")
        withLockView { activity ->
            val (x, y) = activity.clockSpot()
            activity.tapAt(x, y)
            assertTrue("A tap on the clock asks to unlock without waiting", unlockAsked)
            activity.tapAt(x, y)
            assertFalse(activity.isDark())
        }
    }

    private fun unlockSucceeds() {
        ReflectionHelpers.getStaticField<KeyguardManager.KeyguardDismissCallback>(
            ShadowKeyguardManager::class.java, "callback").onDismissSucceeded()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun onTheLockScreenTheClockOpensAlarmsAndTheDateTheCalendarAfterTheUnlock() {
        plain("Lunch?", 4000, 1, "example.chat")
        withLockView { activity ->
            val clock = views(activity.window.decorView).filterIsInstance<TextClock>().maxBy { it.textSize }
            assertTrue(clock.performClick())
            assertNull("Nothing opens before the unlock", shadowOf(activity).nextStartedActivity)
            unlockSucceeds()
            assertEquals(android.provider.AlarmClock.ACTION_SHOW_ALARMS, shadowOf(activity).nextStartedActivity.action)
            assertTrue(activity.isFinishing)
            assertEquals("The unlock checks New", 0, NotifStore.newCount())
        }
        ShadowKeyguardManager.reset()
        plain("Meeting", 5000, 2, "example.calendar")
        withLockView { activity ->
            val date = views(activity.window.decorView).filterIsInstance<TextClock>().minBy { it.textSize }
            assertTrue(date.performClick())
            unlockSucceeds()
            val opened = shadowOf(activity).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, opened.action)
            assertTrue(opened.data.toString(), opened.data.toString().startsWith("content://com.android.calendar/time/"))
        }
    }

    @Test
    fun withDoubleTapToSleepOffATapOnEmptySpaceAsksToUnlockAtOnce() {
        Prefs.lockDoubleTapSleep = false
        plain("Lunch?", 4000, 1, "example.chat")
        withLockView { activity ->
            val spot = activity.emptySpot()
            activity.tapAt(spot, spot)
            assertTrue(unlockAsked)
            activity.tapAt(spot, spot)
            assertFalse(activity.isDark())
        }
    }

    @Test
    fun runningWorkStaysCollapsedBelowEverythingUntilTapped() {
        post(Notification.Builder(context, "service").setContentTitle("Sync is running")
            .setOngoing(true).build(), id = 1)
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val container = LinearLayout(activity)
            val list = NotifList(object : NotifList.Host {
                override val context: Context = activity
                override fun launched() {}
                override fun guarded(action: () -> Unit) = action()
            }, container, onLock = false)
            list.render()
            val shown = texts(container)
            assertTrue(shown.contains("1 running"))
            assertFalse("Running alone isn't announced as empty", shown.contains("No notifications"))
            assertFalse(shown.contains("Sync is running"))
            views(container).first { it is TextView && it.text.toString() == "1 running" }.performClick()
            assertTrue(texts(container).contains("Sync is running"))
            assertEquals(0, NotifStore.newCount())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun pausedMediaStaysAMediaPlayerInsteadOfFallingIntoEarlier() {
        // Players drop the ongoing flag when paused.
        val paused = post(Notification.Builder(context, "media").setContentTitle("Song")
            .setStyle(Notification.MediaStyle()).build(), 2000)
        assertEquals(Kind.MEDIA, paused.kind)
        val s = Attention.sections(NotifStore.visible(), lastCheck = 0)
        assertEquals(listOf(paused.key), s.media.map { it.key })
        assertTrue(s.earlier.isEmpty() && s.fresh.isEmpty())
    }

    @Test
    fun inactiveMediaCanUseRealSystemOrAppDismissalButActiveMediaCannot() {
        fun playback(state: Int) = PlaybackState.Builder()
            .setState(state, 0L, 1f).build()
        val paused = playback(PlaybackState.STATE_PAUSED)
        val stopped = playback(PlaybackState.STATE_STOPPED)
        val playing = playback(PlaybackState.STATE_PLAYING)
        val buffering = playback(PlaybackState.STATE_BUFFERING)

        val clearable = post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Paused track")
            .setStyle(Notification.MediaStyle())
            .build(), 2000, id = 12)
        assertEquals(Kind.MEDIA, clearable.kind)
        assertTrue(clearable.clearable)
        assertTrue(MediaDismiss.canSwipe(clearable, paused))
        assertTrue(MediaDismiss.canSwipe(clearable, stopped))
        assertFalse(MediaDismiss.canSwipe(clearable, playing))
        assertFalse(MediaDismiss.canSwipe(clearable, buffering))
        // Preserve the upstream clearable-media behaviour even without a session.
        assertTrue(MediaDismiss.canSwipe(clearable, null))

        val ongoing = post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Ongoing track")
            .setStyle(Notification.MediaStyle())
            .setOngoing(true)
            .build(), 2000, id = 13)
        assertFalse(ongoing.clearable)
        assertFalse("No deleteIntent: never pretend an ongoing media card is dismissible",
            MediaDismiss.canSwipe(ongoing, paused))
        assertFalse(MediaDismiss.canSwipe(ongoing, stopped))

        val noClear = Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Protected track")
            .setStyle(Notification.MediaStyle())
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }
        val protectedEntry = post(noClear, 2000, id = 14)
        assertFalse(protectedEntry.clearable)
        assertFalse(MediaDismiss.canSwipe(protectedEntry, paused))

        // Media3 apps including Apple Music may expose a deleteIntent despite
        // setting NO_CLEAR: the app itself can process an explicit user dismissal.
        val pendingDelete = android.app.PendingIntent.getBroadcast(
            context, 404, Intent("app.chronotif.test.EXPLICIT_MEDIA_DISMISS"),
            android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val protectedWithDelete = post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Protected but app-dismissable")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pendingDelete)
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 15)
        assertFalse(protectedWithDelete.clearable)
        assertTrue(MediaDismiss.canSwipe(protectedWithDelete, paused))
        assertTrue(MediaDismiss.canSwipe(protectedWithDelete, stopped))
        assertFalse(MediaDismiss.canSwipe(protectedWithDelete, playing))
        assertFalse(MediaDismiss.canSwipe(protectedWithDelete, buffering))
        assertFalse(MediaDismiss.canSwipe(protectedWithDelete, null))

        // Apple Music leaves a Play action on a stale NO_CLEAR media notification
        // even when a MediaSession controller is no longer available.
        val play = Notification.Action.Builder(null, "Play", pendingDelete).build()
        val pause = Notification.Action.Builder(null, "Pause", pendingDelete).build()
        val stalePaused = post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Paused Apple Music")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pendingDelete)
            .addAction(play)
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 16)
        assertTrue(MediaDismiss.canSwipe(stalePaused, null))
        assertFalse(MediaDismiss.canSwipe(stalePaused, playing))
        val playingActions = post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle("Playing Apple Music")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pendingDelete)
            .addAction(pause)
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 17)
        assertFalse(MediaDismiss.canSwipe(playingActions, null))
        // Only the Play action is accepted as a fallback: both Play and Pause
        // indicate ambiguous state, which must not permit dismissal.
        val ambiguousActions = post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Ambiguous media")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pendingDelete)
            .addAction(play)
            .addAction(pause)
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 19)
        assertFalse(MediaDismiss.canSwipe(ambiguousActions, null))
    }

    @Test
    fun inactiveMediaCanInterceptSwipeStartingOnItsChildren() {
        val pending = android.app.PendingIntent.getBroadcast(
            context, 408, Intent("app.chronotif.test.MEDIA_DISMISS"),
            android.app.PendingIntent.FLAG_IMMUTABLE
        )
        post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Paused player")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pending)
            .addAction(Notification.Action.Builder(null, "Play", pending).build())
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 18)

        withPanelList { list, container ->
            list.render()
            val card = views(container).filterIsInstance<MediaPlayerView>().single()
            val width = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
            val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            card.measure(width, height)
            card.layout(0, 0, 400, card.measuredHeight)
            fun event(action: Int, x: Float, y: Float) =
                android.view.MotionEvent.obtain(0, 25, action, x, y, 0)
            val down = event(android.view.MotionEvent.ACTION_DOWN, 40f, 32f)
            val move = event(android.view.MotionEvent.ACTION_MOVE, 180f, 34f)
            try {
                assertFalse(card.onInterceptTouchEvent(down))
                assertTrue("Horizontal gesture over media content must be intercepted",
                    card.onInterceptTouchEvent(move))
            } finally {
                down.recycle()
                move.recycle()
            }
        }
    }

    @Test
    fun mediaSwipeLeavesVerticalScrollingAndPlayingControlsUnintercepted() {
        val pending = android.app.PendingIntent.getBroadcast(
            context, 409, Intent("app.chronotif.test.MEDIA_VERTICAL"),
            android.app.PendingIntent.FLAG_IMMUTABLE
        )
        post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Paused player")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pending)
            .addAction(Notification.Action.Builder(null, "Play", pending).build())
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 20)

        withPanelList { list, container ->
            list.render()
            val card = views(container).filterIsInstance<MediaPlayerView>().single()
            val width = View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
            val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            card.measure(width, height)
            card.layout(0, 0, 400, card.measuredHeight)
            fun event(action: Int, x: Float, y: Float) =
                android.view.MotionEvent.obtain(0, 25, action, x, y, 0)
            val down = event(android.view.MotionEvent.ACTION_DOWN, 40f, 32f)
            val move = event(android.view.MotionEvent.ACTION_MOVE, 44f, 172f)
            try {
                assertFalse(card.onInterceptTouchEvent(down))
                assertFalse("Vertical scrolling must not become media dismissal",
                    card.onInterceptTouchEvent(move))
            } finally {
                down.recycle()
                move.recycle()
            }
        }
    }


    @Test
    fun mediaButtonTapAndSwipeFromButtonUseFullDispatchedGestures() {
        val pending = android.app.PendingIntent.getBroadcast(
            context, 415, Intent("app.chronotif.test.MEDIA_BUTTON"),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Inactive player")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pending)
            .addAction(Notification.Action.Builder(null, "Play", pending).build())
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 45)

        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val container = LinearLayout(activity)
            activity.setContentView(container)
            val list = NotifList(object : NotifList.Host {
                override val context: Context = activity
                override fun launched() {}
                override fun guarded(action: () -> Unit) = action()
            }, container, onLock = false)
            list.render()
            val card = views(container).filterIsInstance<MediaPlayerView>().single()
            card.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            card.layout(0, 0, 400, card.measuredHeight)
            val button = views(card).filterIsInstance<android.widget.ImageView>()
                .first { it.contentDescription == "Play" }
            fun center(child: View): Pair<Float, Float> {
                var x = child.width / 2f
                var y = child.height / 2f
                var v = child
                while (v !== card) {
                    x += v.left
                    y += v.top
                    v = v.parent as View
                }
                return x to y
            }
            fun dispatch(action: Int, x: Float, y: Float, time: Long) {
                val e = android.view.MotionEvent.obtain(0, time, action, x, y, 0)
                try { card.dispatchTouchEvent(e) } finally { e.recycle() }
            }
            val (x, y) = center(button)
            val count = shadowOf(context as Application).broadcastIntents.size
            dispatch(android.view.MotionEvent.ACTION_DOWN, x, y, 50)
            dispatch(android.view.MotionEvent.ACTION_UP, x, y, 75)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("A tap on the media action must still send it",
                count + 1, shadowOf(context as Application).broadcastIntents.size)
            assertFalse(card.swipe.dismissing)

            dispatch(android.view.MotionEvent.ACTION_DOWN, x, y, 100)
            dispatch(android.view.MotionEvent.ACTION_MOVE, x + 100, y, 125)
            dispatch(android.view.MotionEvent.ACTION_MOVE, x + 270, y, 145)
            dispatch(android.view.MotionEvent.ACTION_UP, x + 270, y, 165)
            assertTrue("Horizontal swipe beginning on a media action must dismiss",
                card.swipe.dismissing)
            assertEquals("Swipe must not click the control again",
                count + 1, shadowOf(context as Application).broadcastIntents.size)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun seekBarDragViaDispatchTouchEventDoesNotDismissTheMediaPlayer() {
        val pending = android.app.PendingIntent.getBroadcast(
            context, 416, Intent("app.chronotif.test.MEDIA_SEEK"),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Paused player")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pending)
            .addAction(Notification.Action.Builder(null, "Play", pending).build())
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 46)

        withPanelList { list, container ->
            list.render()
            val card = views(container).filterIsInstance<MediaPlayerView>().single()
            // No session in this test, so expose a seekable UI to exercise the
            // actual nested touch routing without relying on Robolectric media.
            val row: LinearLayout = ReflectionHelpers.getField(card, "seekRow")
            val seek: android.widget.SeekBar = ReflectionHelpers.getField(card, "seek")
            row.visibility = View.VISIBLE
            seek.visibility = View.VISIBLE
            seek.isEnabled = true
            seek.max = 1000
            card.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            card.layout(0, 0, 400, card.measuredHeight)

            var x = seek.left.toFloat()
            var y = seek.height / 2f
            var parent = seek.parent as View
            while (parent !== card) {
                x += parent.left
                y += parent.top
                parent = parent.parent as View
            }
            fun dispatch(action: Int, px: Float, time: Long) {
                val e = android.view.MotionEvent.obtain(0, time, action, px, y, 0)
                try { card.dispatchTouchEvent(e) } finally { e.recycle() }
            }
            val start = x + seek.width * 0.2f
            val finish = x + seek.width * 0.8f
            val before = seek.progress
            dispatch(android.view.MotionEvent.ACTION_DOWN, start, 200)
            dispatch(android.view.MotionEvent.ACTION_MOVE, finish, 225)
            dispatch(android.view.MotionEvent.ACTION_UP, finish, 250)
            assertTrue("SeekBar must receive the drag", seek.progress > before)
            assertFalse("Seeking must not trigger media dismissal", card.swipe.dismissing)
        }
    }

    @Test
    fun successfulSendWithoutNotificationRemovalRestoresCardAfterTimeout() {
        val pending = android.app.PendingIntent.getBroadcast(
            context, 417, Intent("app.chronotif.test.MEDIA_NO_REMOVAL"),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val entry = post(Notification.Builder(context, "media")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Persistent player")
            .setStyle(Notification.MediaStyle())
            .setDeleteIntent(pending)
            .addAction(Notification.Action.Builder(null, "Play", pending).build())
            .build().apply { flags = flags or Notification.FLAG_NO_CLEAR }, 2000, id = 47)

        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val container = LinearLayout(activity)
            activity.setContentView(container)
            var dispatched = 0
            val gateway = object : MediaDismiss.Gateway {
                override fun current(key: String) = NotifStore.get(key)
                override fun playbackState(
                    context: Context, token: android.media.session.MediaSession.Token,
                ): Int? = null
                override fun listenerConnected() = true
                override fun cancel(entry: Entry) = fail("Protected media must not use listener cancel")
                override fun send(intent: android.app.PendingIntent) {
                    intent.send() // Real successful PendingIntent, no Android removal callback.
                    dispatched++
                }
            }
            val list = NotifList(object : NotifList.Host {
                override val context: Context = activity
                override fun launched() {}
                override fun guarded(action: () -> Unit) = action()
            }, container, onLock = false, mediaDismiss = { ctx, e ->
                MediaDismiss.dismiss(ctx, e, gateway)
            })
            list.render()
            val card = views(container).filterIsInstance<MediaPlayerView>().single()
            ReflectionHelpers.setField(card.swipe, "dismissing", true)
            card.translationX = 300f
            card.alpha = 0f
            list.onDismiss(entry)
            assertEquals(1, dispatched)
            assertNotNull(NotifStore.get(entry.key))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(950))
            assertSame(card, views(container).filterIsInstance<MediaPlayerView>().single())
            assertEquals(0f, card.translationX, 0.01f)
            assertEquals(1f, card.alpha, 0.01f)
            assertFalse(card.swipe.dismissing)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun mediaPlayerShowsAtTopAndKeepsTitlesOffAPrivateLockScreen() {
        post(notification("hello"), id = 1)
        post(Notification.Builder(context, "media").setContentTitle("Secret song").setContentText("Artist")
            .setStyle(Notification.MediaStyle()).build(), 2000, id = 2)
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            fun list(onLock: Boolean) = LinearLayout(activity).also { container ->
                NotifList(object : NotifList.Host {
                    override val context: Context = activity
                    override fun launched() {}
                    override fun guarded(action: () -> Unit) = action()
                }, container, onLock).render()
            }
            val panel = list(onLock = false)
            assertTrue(panel.getChildAt(0) is MediaPlayerView)
            assertTrue(texts(panel).containsAll(listOf("Secret song", "Artist")))

            Prefs.lockHideContent = true
            val lock = list(onLock = true)
            assertTrue(lock.getChildAt(0) is MediaPlayerView)
            assertFalse(texts(lock).any { it.contains("Secret song") || it == "Artist" })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun views(view: View): List<View> =
        if (view is ViewGroup) listOf(view) + (0 until view.childCount).flatMap { views(view.getChildAt(it)) }
        else listOf(view)

    private fun replyable(messages: List<Pair<String, Long>>): Notification {
        val input = android.app.RemoteInput.Builder("reply").setLabel("Reply").build()
        val pi = android.app.PendingIntent.getBroadcast(context, 0, Intent("reply"), android.app.PendingIntent.FLAG_MUTABLE)
        return Notification.Builder(context, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setStyle(Notification.MessagingStyle(me).also { style ->
                messages.forEach { (text, time) -> style.addMessage(text, time, sender) }
            })
            .addAction(Notification.Action.Builder(null, "Reply", pi).addRemoteInput(input).build())
            .build()
    }

    private fun <T> withPanelList(block: (NotifList, LinearLayout) -> T): T = withLockList { _, container ->
        val list = NotifList(object : NotifList.Host {
            override val context: Context = container.context
            override fun launched() {}
            override fun guarded(action: () -> Unit) = action()
        }, container, onLock = false)
        block(list, container)
    }

    private fun replyBoxShown(container: View) =
        views(container).any { it is android.widget.EditText && it.isShownInTree() }

    private fun View.isShownInTree(): Boolean {
        var v: View? = this
        while (v != null) {
            if (v.visibility != View.VISIBLE) return false
            v = v.parent as? View
        }
        return true
    }

    /** A lock-screen list that records what had to wait for an unlock. */
    private fun <T> withRecordingLockList(block: (NotifList, LinearLayout, MutableList<String>) -> T): T {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val container = LinearLayout(activity)
            val unlocks = ArrayList<String>()
            val list = NotifList(object : NotifList.Host {
                override val context: Context = activity
                override fun launched() {}
                override fun guarded(action: () -> Unit) { unlocks += "unlock" }
            }, container, onLock = true)
            return block(list, container, unlocks)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun aReplyTypesRightOnTheLockScreen() {
        val e = post(replyable(listOf("one" to 1100L)), 1100)
        withRecordingLockList { list, container, unlocks ->
            list.render()
            val id = "${e.key}#${Content.of(context, e, false).messages.single().id}"
            list.onAction(e, id, 0)
            assertTrue("The reply box opens on the lock screen", replyBoxShown(container))
            assertTrue("Replying doesn't ask to unlock: $unlocks", unlocks.isEmpty())
        }
    }

    @Test
    fun aReplyTheAppWantsUnlockedWaitsForAnUnlock() {
        val input = android.app.RemoteInput.Builder("reply").setLabel("Reply").build()
        val pi = android.app.PendingIntent.getBroadcast(context, 0, Intent("reply"), android.app.PendingIntent.FLAG_MUTABLE)
        val n = Notification.Builder(context, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setStyle(Notification.MessagingStyle(me).also { it.addMessage("one", 1100L, sender) })
            .addAction(Notification.Action.Builder(null, "Reply", pi).addRemoteInput(input)
                .setAuthenticationRequired(true).build())
            .build()
        val e = post(n, 1100)
        withRecordingLockList { list, container, unlocks ->
            list.render()
            val id = "${e.key}#${Content.of(context, e, false).messages.single().id}"
            list.onAction(e, id, 0)
            assertFalse(replyBoxShown(container))
            assertEquals(listOf("unlock"), unlocks)
        }
    }

    @Test
    fun runningShowsOnTheLockScreenBehindItsPill() {
        post(notification(listOf("hi" to 1100L)), 1100, id = 1)
        post(Notification.Builder(context, "service").setContentTitle("Sync is running")
            .setOngoing(true).build(), id = 2, pkg = "example.sync")
        withLockList { list, container ->
            list.render()
            assertTrue(texts(container).contains("1 running"))
            views(container).first { it is TextView && it.text.toString() == "1 running" }.performClick()
            assertTrue(texts(container).contains("Sync is running"))
        }
    }

    @Test
    fun aDraftReplySurvivesAnotherMessageArriving() {
        val e = post(replyable(listOf("one" to 1100L)), 1100)
        withPanelList { list, container ->
            list.render()
            val id = "${e.key}#${Content.of(context, e, false).messages.single().id}"
            list.onAction(e, id, 0)
            assertTrue(replyBoxShown(container))
            post(replyable(listOf("one" to 1100L, "two" to 1200L)), 1200)
            list.render()
            assertTrue("The card being replied to stays open with its editor", replyBoxShown(container))
            assertTrue(shownTexts(container).containsAll(listOf("one", "two")))
        }
    }

    @Test
    fun aReplyHandoffFindsTheNewestMessageStillShown() {
        val e = post(replyable(listOf("older" to 1100L, "newer" to 1200L)), 1200)
        NotifStore.hideMessage(e.key, Content.of(context, e, false).messages.last().id)
        withPanelList { list, container ->
            list.focus(e.key, 0)
            list.render()
            assertTrue(shownTexts(container).contains("older"))
            assertTrue("The reply editor opens on the newest message left", replyBoxShown(container))
        }
    }

    @Test
    fun aQuietlyRepostedChatSortsByItsMessagesNotItsRepost() {
        // WhatsApp reposts yesterday's chat; a mail arrived in between. The list follows the times its cards show.
        post(notification(listOf("old chat" to 1000L)), time = 5000, id = 1)
        val mail = Notification.Builder(context, "mail")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Mail").setContentText("newer mail")
            .build()
        post(mail, time = 3000, id = 2, pkg = "example.mail")
        Prefs.markChecked(10_000)
        withPanelList { list, container ->
            list.render()
            val shown = shownTexts(container)
            assertTrue(shown.toString(), shown.indexOf("newer mail") in 0 until shown.indexOf("old chat"))
        }
    }

    @Test
    fun earlierKeepsOneAppsNotificationsInTimeOrderAroundAnotherApps() {
        // Two mails from one app with another app's chat between them: the old mail stays below the chat.
        fun mail(text: String) = Notification.Builder(context, "mail")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Mail").setContentText(text)
            .build()
        post(mail("old mail"), time = 1000, id = 1, pkg = "example.mail")
        post(notification(listOf("chat" to 3000L)), time = 3000, id = 2)
        post(mail("new mail"), time = 4000, id = 3, pkg = "example.mail")
        Prefs.markChecked(10_000)
        withPanelList { list, container ->
            list.render()
            val shown = shownTexts(container)
            val order = listOf("new mail", "chat", "old mail").map { shown.indexOf(it) }
            assertTrue(shown.toString(), order.all { it >= 0 } && order == order.sorted())
            assertTrue(views(container).none { it is app.chronotif.ui.StackView && it.visibility == View.VISIBLE })
        }
    }

    @Test
    fun earlierStacksAnAppsNeighbouringCardsOnlyWhenTheyArrivedCloseTogether() {
        fun task(text: String) = Notification.Builder(context, "tasks")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Task").setContentText(text)
            .build()
        val hour = 3_600_000L
        val base = 10 * hour
        post(task("old task"), time = base - 4 * hour, id = 1, pkg = "example.tasks")
        post(task("older task"), time = base - 4 * hour - 60_000, id = 2, pkg = "example.tasks")
        post(task("recent task"), time = base - 120_000, id = 3, pkg = "example.tasks")
        post(task("newest task"), time = base, id = 4, pkg = "example.tasks")
        // Single-message chats from one app stack like any other card.
        post(notification(listOf("sticker" to base - hour)), time = base - hour, id = 5)
        post(notification(listOf("hi" to base - hour - 1000)), time = base - hour - 1000, id = 6)
        Prefs.markChecked(base + 1)
        withPanelList { list, container ->
            list.render()
            val stacks = views(container).filterIsInstance<app.chronotif.ui.StackView>().filter { it.isShownInTree() }
            assertEquals(3, stacks.size)
            val shown = shownTexts(container)
            // Collapsed: each stack shows only its newest card, in time order.
            val order = listOf("newest task", "sticker", "old task").map { shown.indexOf(it) }
            assertTrue(shown.toString(), order.all { it >= 0 } && order == order.sorted())
            assertTrue(shown.toString(), listOf("recent task", "hi", "older task").none { it in shown })

            // Opening the recent stack shows its cards in place, still above the chats.
            stacks[0].card.performClick()
            val opened = shownTexts(container)
            val inPlace = listOf("newest task", "recent task", "sticker", "old task").map { opened.indexOf(it) }
            assertTrue(opened.toString(), inPlace.all { it >= 0 } && inPlace == inPlace.sorted())
            assertTrue(opened.toString(), "older task" !in opened)
        }
    }

    @Test
    fun aConversationWithEveryMessageHiddenIsNotNew() {
        val e = post(notification(listOf("one" to 1100L, "two" to 1200L)), 1200)
        assertEquals(1, NotifStore.newCount())
        Content.of(context, e, false).messages.forEach { NotifStore.hideMessage(e.key, it.id) }
        assertEquals(0, NotifStore.newCount())
    }

    /** A Panel list over the real notifications that records what Clear would cancel in Android. */
    private fun <T> withClearingPanelList(block: (NotifList, LinearLayout, MutableList<String>) -> T): T =
        withLockList { _, container ->
            val dismissed = ArrayList<String>()
            val source = object : CardSource by CardSource.Real {
                override fun dismissAll(entries: List<Entry>) {
                    dismissed += entries.map { it.key }
                }
            }
            val list = NotifList(object : NotifList.Host {
                override val context: Context = container.context
                override fun launched() {}
                override fun guarded(action: () -> Unit) = action()
            }, container, onLock = false, source = source)
            block(list, container, dismissed)
        }

    private fun idOf(e: Entry, text: String) = Content.of(context, e, false).messages.single { it.line.toString() == text }.id

    @Test
    fun swipingAConversationsOnlyNewMessageLeavesNothingNewThoughCheckedOnesRemain() {
        post(notification(listOf("seen" to 900L)), 900)
        Prefs.markChecked(1000)
        val e = post(notification(listOf("seen" to 900L, "new" to 1200L)), 1200)
        assertEquals(1, NotifStore.newCount())
        NotifStore.hideMessage(e.key, idOf(e, "new"))
        assertEquals("The edge handle and tile go unlit", 0, NotifStore.newCount())
        assertFalse("Nothing New wakes the lock screen", NotifStore.showsNew(e, Prefs.lastCheck))
        assertTrue(NotifStore.showsAnything(e))
        withLockList { list, container ->
            list.render()
            val shown = shownTexts(container)
            assertTrue(shown.contains("seen"))
            assertFalse(shown.contains("new"))
            assertEquals("The Pile is empty", 0, list.pilePieces)
            assertEquals(1, list.earlierPieces)
        }
    }

    @Test
    fun clearingEarlierHidesASplitConversationsCheckedMessagesAndKeepsItsNewOnes() {
        post(notification(listOf("seen" to 900L)), 900)
        Prefs.markChecked(1000)
        val chat = post(notification(listOf("seen" to 900L, "new" to 1200L)), 1200)
        withClearingPanelList { list, container, dismissed ->
            list.render()
            fun clearChip() = views(container).filterIsInstance<TextView>().singleOrNull { it.text == "Clear" && it.isShownInTree() }
            val clear = clearChip()
            assertNotNull("Earlier offers Clear when it holds only a split conversation's messages", clear)
            clear!!.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(setOf(idOf(chat, "seen")), NotifStore.hiddenMessages(chat.key))
            assertTrue("The notification isn't cancelled: its New message still shows", dismissed.isEmpty())
            list.render()
            val shown = shownTexts(container)
            assertTrue(shown.contains("new"))
            assertFalse(shown.contains("seen"))
            assertNull("Earlier is gone", clearChip())
        }
        // With a checked notification beside it, Clear cancels that one and still only hides the chat's checked message.
        val mail = plain("Checked mail", 800, 2, "example.mail")
        NotifStore.remove(chat.key, ranking)
        val again = post(notification(listOf("seen" to 900L, "new" to 1200L)), 1200)
        withClearingPanelList { list, container, dismissed ->
            list.render()
            views(container).filterIsInstance<TextView>().single { it.text == "Clear" && it.isShownInTree() }.performClick()
            assertEquals(listOf(mail.key), dismissed)
            assertEquals(setOf(idOf(again, "seen")), NotifStore.hiddenMessages(again.key))
        }
    }

    @Test
    fun clearingAnEarlierStackLeavesTheConversationsNewMessages() {
        post(notification(listOf("one" to 800L, "two" to 900L)), 900)
        Prefs.markChecked(1000)
        val chat = post(notification(listOf("one" to 800L, "two" to 900L, "three" to 1200L)), 1200)
        withClearingPanelList { list, container, dismissed ->
            list.render()
            fun stacks() = views(container).filterIsInstance<app.chronotif.ui.StackView>().filter { it.isShownInTree() }
            // Earlier holds a collapsed Conversation stack of the two checked messages.
            val earlierStack = stacks().single()
            assertTrue(earlierStack.card.swipeAllowed())
            earlierStack.card.onSwiped()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(setOf(idOf(chat, "one"), idOf(chat, "two")), NotifStore.hiddenMessages(chat.key))
            assertTrue(dismissed.isEmpty())
            list.render()
            assertTrue(shownTexts(container).contains("three"))
            assertEquals(1, list.pilePieces)
        }
        // Once its New message is swiped away too, what Earlier shows is all of it, and clearing cancels it.
        NotifStore.remove(chat.key, ranking)
        val next = post(notification(listOf("one" to 800L, "two" to 900L, "three" to 1200L)), 1200)
        NotifStore.hideMessage(next.key, idOf(next, "three"))
        withClearingPanelList { list, container, dismissed ->
            list.render()
            views(container).filterIsInstance<app.chronotif.ui.StackView>().single { it.isShownInTree() }.card.onSwiped()
            assertEquals(listOf(next.key), dismissed)
        }
    }

    @Test
    fun clearingAnEarlierAppStackHidesASplitConversationsMessageAndCancelsTheRest() {
        // One app's single-message chats, checked close together, fold into an App stack (ADR 0004).
        post(notification(listOf("earlier half" to 900L)), 900, id = 1)
        val other = post(notification(listOf("other chat" to 950L)), 950, id = 2)
        Prefs.markChecked(1000)
        val chat = post(notification(listOf("earlier half" to 900L, "new half" to 1200L)), 1200, id = 1)
        withClearingPanelList { list, container, dismissed ->
            list.render()
            val stack = views(container).filterIsInstance<app.chronotif.ui.StackView>().single { it.isShownInTree() }
            stack.card.onSwiped()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(other.key), dismissed)
            assertEquals(setOf(idOf(chat, "earlier half")), NotifStore.hiddenMessages(chat.key))
            list.render()
            assertTrue("The New half stays", shownTexts(container).contains("new half"))
        }
    }

    @Test
    fun twoPhotosSentTogetherStayTwoMessages() {
        fun photo(n: Int) = Notification.MessagingStyle.Message("", 100, sender)
            .setData("image/jpeg", android.net.Uri.parse("content://example.chat/photo/$n"))
        val style = Notification.MessagingStyle(me).addMessage(photo(1)).addMessage(photo(2))
        // Apps repeat active messages in the historic list; that overlap still shows once.
        style.addHistoricMessage(photo(1))
        val e = post(Notification.Builder(context, "messages").setStyle(style).setOnlyAlertOnce(true).build())
        val msgs = Content.of(context, e, false).messages
        assertEquals(2, msgs.size)
        assertEquals(listOf("content://example.chat/photo/1", "content://example.chat/photo/2"),
            msgs.map { it.attachment?.uri.toString() })
        assertEquals("Each has its own id", 2, msgs.map { it.id }.toSet().size)
        assertEquals(msgs.map { it.id }, Content.incomingIds(e.n))
        // The same text sent twice at once is two messages too, each with its own id.
        val twice = Notification.MessagingStyle(me).addMessage("ok", 100, sender).addMessage("ok", 100, sender)
        val t = post(Notification.Builder(context, "messages").setStyle(twice).build(), id = 2)
        assertEquals(2, Content.incomingIds(t.n).toSet().size)
    }

    /** Text a user could see: skips views that are gone. */
    private fun shownTexts(view: View): List<String> = when {
        view.visibility != View.VISIBLE -> emptyList()
        view is TextView -> listOf(view.text.toString())
        view is ViewGroup -> (0 until view.childCount).flatMap { shownTexts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun texts(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun anAppsNameLoadsInTheBackgroundSoTheListNeverWaitsForIt() {
        val n = Notification.Builder(context, "updates")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentText("Your parcel is on its way")
            .build()
        post(n, pkg = "example.parcels")
        withPanelList { list, container ->
            list.render()
            assertTrue(texts(container).toString(), texts(container).any { "parcel is on its way" in it })
            assertFalse("The name isn't read while drawing", texts(container).any { "example.parcels" in it })
            Apps.loopers.forEach { shadowOf(it).idle() }
            shadowOf(Looper.getMainLooper()).idle()
            list.render()
            // An app the package manager doesn't know is named by its package.
            assertTrue(texts(container).toString(), texts(container).any { "example.parcels" in it })
        }
    }

    private fun <T> withPanelView(block: (app.chronotif.ui.PanelView) -> T): T {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val panel = app.chronotif.ui.PanelView(activity, object : NotifList.Host {
                override val context: Context = activity
                override fun launched() {}
                override fun guarded(action: () -> Unit) = action()
            }, blur = true, windowDims = true) {}
            activity.setContentView(panel)
            shadowOf(Looper.getMainLooper()).idle()
            return block(panel)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun aStatusBarPullThatSlidesBackIsNoCheck() {
        post(notification("hi"), time = 1000)
        val before = Prefs.lastCheck
        withPanelView { panel ->
            panel.shown(pulling = true)
            panel.pull(0.3f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            panel.dismissed()
        }
        assertEquals("Peeking leaves New alone", before, Prefs.lastCheck)
    }

    @Test
    fun aPullThatOpensCountsFromWhenItsCardsFirstShowed() {
        post(notification("hi"), time = 1000)
        val before = Prefs.lastCheck
        withPanelView { panel ->
            panel.shown(pulling = true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
            assertTrue("The cards come in during the pull", texts(panel).any { "hi" in it })
            panel.settle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            panel.dismissed()
            assertEquals("A glance shorter than a moment", before, Prefs.lastCheck)
            // Pulled for a second before letting go: that second counts.
            panel.shown(pulling = true)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            panel.settle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
            panel.dismissed()
        }
        assertNotEquals("On screen for a moment, and opened", before, Prefs.lastCheck)
    }

    /**
     * The installed app looks updated rather than newly installed, from a version that had seen
     * none of the bundled notes, so What's new has something to show even while the version being
     * built has no notes of its own yet (just after a release).
     */
    private fun pretendUpdated() {
        val info = shadowOf(context.packageManager).getInternalMutablePackageInfo(context.packageName)
        info.firstInstallTime = 1
        info.lastUpdateTime = 2
        Prefs.whatsNewSeen = emptySet()
        app.chronotif.ui.WhatsNewSheet.forget()
    }

    private fun gotIt(root: View): View? {
        val label = context.getString(R.string.whats_new_done)
        fun find(v: View): View? {
            if (v is TextView && v.text.toString() == label && v.isShown) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        return find(root)
    }

    /** Idles the main thread until [done], while work handed to a background thread finishes. */
    private fun idleUntil(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun whatsNewOverTheCardsIsNoCheck() {
        post(notification("hi"), time = 1000)
        pretendUpdated()
        val before = Prefs.lastCheck
        withPanelView { panel ->
            panel.shown()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            // The notes are read on a background thread.
            idleUntil { gotIt(panel.rootView) != null }
            assertNotNull("The first open after an update shows What's new", gotIt(panel.rootView))
            panel.dismissed()
        }
        assertEquals("Closed while What's new covered the cards", before, Prefs.lastCheck)
        var again: List<app.chronotif.core.WhatsNew.Release>? = emptyList()
        app.chronotif.ui.WhatsNewSheet.pending(context) { again = it }
        idleUntil { again == null }
        assertNull("It shows once", again)
    }

    @Test
    fun theCheckCountsFromWhenWhatsNewCloses() {
        post(notification("hi"), time = 1000)
        pretendUpdated()
        val before = Prefs.lastCheck
        withPanelView { panel ->
            panel.shown()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            idleUntil { gotIt(panel.rootView) != null }
            gotIt(panel.rootView)!!.performClick()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            panel.dismissed()
            assertEquals("Half a second of cards after the sheet", before, Prefs.lastCheck)
            panel.reset()
            panel.shown()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            assertNull("Not again on the next open", gotIt(panel.rootView))
            panel.dismissed()
        }
        assertNotEquals("Cards on screen for a moment", before, Prefs.lastCheck)
    }

    // --- Panel header ---

    /** Runs [block] with the header's clock-and-date block, the start of its row; the gear is at the end. */
    private fun <T> withPanelHeader(block: (app.chronotif.ui.PanelActivity, LinearLayout) -> T): T {
        val controller = Robolectric.buildActivity(app.chronotif.ui.PanelActivity::class.java).create()
        try {
            val root = controller.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
            val scroll = (0 until root.childCount).map { root.getChildAt(it) }
                .filterIsInstance<android.widget.ScrollView>().single()
            val header = (scroll.getChildAt(0) as ViewGroup).getChildAt(0) as LinearLayout
            val row = header.getChildAt(0) as LinearLayout
            return block(controller.get(), row.getChildAt(0) as LinearLayout)
        } finally {
            controller.destroy()
        }
    }

    private fun measure(v: View, width: Int) {
        v.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, width, v.measuredHeight)
    }

    @Test
    fun thePanelHeaderShowsAClockWithTheDateUnderItInsteadOfTheTitle() = withPanelHeader { _, header ->
        assertFalse(texts(header).toString(), texts(header).contains(context.getString(R.string.tile_label)))
        val row = header.getChildAt(0) as app.chronotif.ui.ClockDateRow
        val clock = row.getChildAt(0) as android.widget.TextClock
        assertEquals("h:mm", clock.format12Hour)
        assertEquals("H:mm", clock.format24Hour)
        val sp48 = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 48f, context.resources.displayMetrics)
        assertEquals(sp48, clock.textSize, 0.01f)
        measure(header, 1080)
        assertFalse(row.beside)
        val date = row.getChildAt(1)
        assertTrue("The date sits under the clock", date.top >= clock.bottom)
    }

    @Test
    fun withTheClockOffThePanelHeaderShowsOnlyTheDate() {
        Prefs.headerClock = false
        Prefs.headerWeekday = false
        withPanelHeader { _, header ->
            assertEquals(1, header.childCount)
            val date = header.getChildAt(0) as android.widget.TextClock
            assertEquals(app.chronotif.ui.PanelHeader.datePattern(), date.format24Hour.toString())
            assertFalse("No weekday", date.format24Hour.contains("E"))
        }
    }

    @Test
    fun aDateBesideTheClockMovesUnderItWhenItDoesNotFit() {
        Prefs.headerDateBeside = true
        Prefs.headerDateAlign = Prefs.DATE_ALIGN_BOTTOM
        withPanelHeader { _, header ->
            val row = header.getChildAt(0) as app.chronotif.ui.ClockDateRow
            val clock = row.getChildAt(0)
            val date = row.getChildAt(1)
            measure(header, 4000)
            assertTrue(row.beside)
            assertTrue("Beside the clock", date.left >= clock.right)
            assertEquals("Bottom lines up with the clock's baseline",
                clock.top + clock.baseline, date.top + date.baseline)
            measure(header, clock.measuredWidth + 8)
            assertFalse(row.beside)
            assertTrue("Under the clock, not cut off", date.top >= clock.bottom)
        }
    }

    @Test
    fun theHeaderDateFollowsTheLocalesOrder() {
        Prefs.headerYear = true
        assertEquals("EEEE, MMMM d, y", app.chronotif.ui.PanelHeader.datePattern(java.util.Locale.US))
        assertEquals("EEEE, d. MMMM y", app.chronotif.ui.PanelHeader.datePattern(java.util.Locale.GERMANY))
    }

    @Test
    fun tappingTheClockOpensAlarmsAndTheDateOpensTheCalendarThenThePanelCloses() {
        withPanelHeader { activity, header ->
            val row = header.getChildAt(0) as ViewGroup
            assertTrue(row.getChildAt(0).performClick())
            assertEquals(android.provider.AlarmClock.ACTION_SHOW_ALARMS,
                shadowOf(activity).nextStartedActivity.action)
            assertTrue(activity.isFinishing)
        }
        withPanelHeader { activity, header ->
            val row = header.getChildAt(0) as ViewGroup
            row.getChildAt(1).performClick()
            val opened = shadowOf(activity).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, opened.action)
            assertTrue(opened.data.toString(), opened.data.toString().startsWith("content://com.android.calendar/time/"))
            assertTrue(activity.isFinishing)
        }
    }

    @Test
    fun aClockAppThatRefusesItsAlarmsScreenIsOpenedPlainInstead() {
        val pm = shadowOf(context.packageManager)
        val alarms = android.content.ComponentName("com.example.clock", "com.example.clock.Alarms")
        val main = android.content.ComponentName("com.example.clock", "com.example.clock.Main")
        pm.addActivityIfNotPresent(alarms)
        pm.addIntentFilterForActivity(alarms, android.content.IntentFilter(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
            .apply { addCategory(Intent.CATEGORY_DEFAULT) })
        pm.addActivityIfNotPresent(main)
        pm.addIntentFilterForActivity(main, android.content.IntentFilter(Intent.ACTION_MAIN)
            .apply { addCategory(Intent.CATEGORY_LAUNCHER) })

        val intents = app.chronotif.ui.PanelHeader.alarmsIntents(context)
        assertEquals(android.provider.AlarmClock.ACTION_SHOW_ALARMS, intents[0].action)
        assertEquals("com.example.clock", intents[1].`package` ?: intents[1].component?.packageName)
        assertTrue(intents[1].hasCategory(Intent.CATEGORY_LAUNCHER))
    }

    @Test
    fun tappingTheClockWithNoClockAppDoesNothing() {
        withPanelHeader { activity, header ->
            shadowOf(activity.application).checkActivities(true)
            val row = header.getChildAt(0) as ViewGroup
            row.getChildAt(0).performClick()
            assertFalse("The panel stays open", activity.isFinishing)
        }
    }

    @Test
    fun theHeaderClockAndDateReadAsButtonsToTalkBack() = withPanelHeader { _, header ->
        val row = header.getChildAt(0) as ViewGroup
        listOf(0 to R.string.header_open_alarms, 1 to R.string.header_open_calendar).forEach { (i, label) ->
            val info = android.view.accessibility.AccessibilityNodeInfo.obtain()
            row.getChildAt(i).onInitializeAccessibilityNodeInfo(info)
            assertEquals(android.widget.Button::class.java.name, info.className)
            assertTrue(info.actionList.any { it.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK &&
                it.label == context.getString(label) })
        }
    }

    private fun gear(start: LinearLayout): View? = (start.parent as ViewGroup).let { row ->
        (0 until row.childCount).map { row.getChildAt(it) }.filterIsInstance<android.widget.ImageView>().singleOrNull()
    }

    @Test
    fun tappingTheGearOpensAndroidSettingsThenThePanelCloses() = withPanelHeader { activity, start ->
        val gear = gear(start)!!
        assertTrue(gear.performClick())
        assertEquals(android.provider.Settings.ACTION_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        assertTrue(activity.isFinishing)
        val info = android.view.accessibility.AccessibilityNodeInfo.obtain()
        gear.onInitializeAccessibilityNodeInfo(info)
        assertEquals(android.widget.Button::class.java.name, info.className)
        assertEquals(context.getString(R.string.header_open_settings), gear.contentDescription)
    }

    @Test
    fun theGearSitsAtTheHeadersEndAndCanBeTurnedOff() {
        withPanelHeader { _, start ->
            val row = start.parent as ViewGroup
            measure(row, 1080)
            assertEquals("At the end", 1080, gear(start)!!.right)
            assertTrue("After the clock and date", gear(start)!!.left >= start.right)
        }
        Prefs.headerSettings = false
        withPanelHeader { _, start -> assertNull(gear(start)) }
    }

    @Test
    fun onAPhoneWithAnInScreenFingerprintSensorTapToUnlocksIconSitsOnIt() {
        plain("Lunch?", System.currentTimeMillis(), 1, "example.chat")
        fun icon(activity: LockActivity): Pair<Int, Int> {
            val hint = views(activity.window.decorView).filterIsInstance<TextView>()
                .first { it.text.toString() == activity.getString(R.string.tap_to_unlock) }.parent as ViewGroup
            val at = IntArray(2).also { hint.getChildAt(0).getLocationOnScreen(it) }
            // Tap to unlock sits in a row with the Lock-screen shortcuts, which rises as one.
            return at[1] + hint.getChildAt(0).height / 2 to (hint.parent as ViewGroup).paddingBottom
        }
        val usual = withLockView { icon(it).second }

        // HyperOS: a sensor under the screen, fitted to a touch.
        android.provider.Settings.System.putString(context.contentResolver, "fod_animation_type", "14")
        Prefs.fingerprintTop = 0.6f
        withLockView { activity ->
            val (centre, padding) = icon(activity)
            val density = activity.resources.displayMetrics.density
            val screen = app.chronotif.FingerprintSensor.screenHeight(activity)
            val sensor = (0.6f * screen).toInt() + ((app.chronotif.core.FingerprintSpot.HALF_DP - 4) * density).toInt()
            assertTrue("Tap to unlock was raised", padding > usual)
            assertTrue("its icon sits on the sensor ($centre vs $sensor)", kotlin.math.abs(centre - sensor) <= 2)
            assertTrue("The Pile's card is above the sensor", seen(activity.window.decorView).contains("Lunch?"))
        }
    }

    // --- Lock-screen shortcuts

    private fun LockActivity.shortcut(label: Int): android.widget.ImageView? =
        views(window.decorView).filterIsInstance<android.widget.ImageView>()
            .firstOrNull { it.contentDescription == getString(label) && it.visibility == View.VISIBLE }

    @Test
    fun theLockScreenHasTheFlashlightAndTheCameraInItsCornersAndATapOnlySaysToHold() {
        withLockView { activity ->
            val flashlight = activity.shortcut(R.string.lock_shortcut_flashlight)!!
            val camera = activity.shortcut(R.string.lock_shortcut_camera)!!
            val at = { v: View -> IntArray(2).also { v.getLocationOnScreen(it) }[0] }
            assertTrue("Flashlight on the left, camera on the right", at(flashlight) < at(camera))

            camera.performClick()
            assertEquals(context.getString(R.string.lock_shortcut_hold), org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
            assertNull("A tap opens nothing", shadowOf(activity).nextStartedActivity)
            assertNull("and asks for no unlock", ReflectionHelpers.getStaticField<Any?>(ShadowKeyguardManager::class.java, "callback"))

            camera.performLongClick()
            assertEquals("Holding it opens the camera over the lock screen",
                android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE, shadowOf(activity).nextStartedActivity.action)
        }
    }

    @Test
    fun aShortcutSetToNoneLeavesItsCornerEmpty() {
        Prefs.lockShortcutLeft = app.chronotif.core.LockShortcut.NONE
        Prefs.lockShortcutRight = app.chronotif.core.LockShortcut.DO_NOT_DISTURB
        withLockView { activity ->
            assertNull(activity.shortcut(R.string.lock_shortcut_flashlight))
            assertNull(activity.shortcut(R.string.lock_shortcut_camera))
            assertNotNull(activity.shortcut(R.string.lock_shortcut_dnd))
        }
    }

    @Test
    fun withoutGoogleLensTheQrScannerSaysItIsNotAvailable() {
        Prefs.lockShortcutRight = app.chronotif.core.LockShortcut.QR_SCANNER
        withLockView { activity ->
            activity.shortcut(R.string.qr_scanner)!!.performLongClick()
            val dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertEquals(context.getString(R.string.qr_needs_lens), shadowOf(dialog).message.toString())
            assertNull("Nothing opens", shadowOf(activity).nextStartedActivity)
        }
    }

    @Test
    @Config(sdk = [35], application = Application::class, shadows = [QuietModeTest.ScheduleKeepsItOn::class])
    fun holdingDoNotDisturbWhileAnotherOwnersModeIsOnSendsTheUserToSettings() {
        Prefs.lockShortcutRight = app.chronotif.core.LockShortcut.DO_NOT_DISTURB
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        shadowOf(nm).setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
        try {
            withLockView { activity ->
                val button = activity.shortcut(R.string.lock_shortcut_dnd)!!
                button.performLongClick()
                assertTrue("Chronotif's own turns on and lights the button", button.isActivated)
                button.performLongClick()
                assertFalse(button.isActivated)

                QuietModeTest.ScheduleKeepsItOn.on = true
                button.performLongClick()
                assertTrue("A schedule's mode still lights it", button.isActivated)
                assertEquals(context.getString(R.string.lock_shortcut_dnd_not_ours),
                    org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
                assertNull("Settings wait for the unlock", shadowOf(activity).nextStartedActivity)
                shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(android.provider.Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS,
                    shadowOf(activity).nextStartedActivity?.action)
            }
        } finally {
            QuietModeTest.ScheduleKeepsItOn.on = false
        }
    }

    // --- Seen on the lock screen ---

    @Test
    fun aCardThatArrivesWhileTheLockScreenViewIsUpIsCheckedByAnyUnlock() {
        // An update another test left queued on its own looper would hold back every later one.
        ReflectionHelpers.setStaticField(NotifStore::class.java, "pending", false)
        plain("Parcel", 2000, 1, "example.shop")
        val km = shadowOf(context.getSystemService(KeyguardManager::class.java))
        km.setKeyguardLocked(true)
        val controller = Robolectric.buildActivity(LockActivity::class.java).setup()
        try {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            plain("Lunch?", 5000, 2, "example.chat")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
            plain("Just now", 7000, 3, "example.mail")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            // A fingerprint on the stock lock screen: Chronotif only sees itself paused, unlocked.
            km.setKeyguardLocked(false)
            controller.pause()
            assertEquals("On screen for a moment before the unlock", 5000, Prefs.lastCheck)
        } finally {
            controller.stop().destroy()
        }
    }

    // --- Image viewer ---

    private fun picture() = Viewable(null, android.graphics.drawable.BitmapDrawable(context.resources,
        android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)))

    /** Runs the main looper until [done], while the export's own thread works. */
    private fun waitFor(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5000
        while (!done() && System.currentTimeMillis() < until) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun withViewer(share: (start: (finished: (Boolean) -> Unit) -> Unit) -> Unit, block: (Activity, app.chronotif.ui.ImageViewer) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val viewer = app.chronotif.ui.ImageViewer.show(activity.window.decorView, listOf(picture()), 0,
                object : app.chronotif.ui.ImageViewer.Actions {
                    override fun share(start: (finished: (launched: Boolean) -> Unit) -> Unit) = share(start)
                    override fun openInApp() {}
                })!!
            shadowOf(Looper.getMainLooper()).idle()
            block(activity, viewer)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun button(root: View, label: Int) =
        views(root).filterIsInstance<TextView>().first { it.text.toString() == context.getString(label) }

    @Test
    fun shareFromTheImageViewerOpensTheShareSheetOnceTheCopyIsReady() {
        val results = mutableListOf<Boolean>()
        withViewer({ start -> start { results += it } }) { activity, viewer ->
            button(viewer, R.string.share).performClick()
            waitFor { results.isNotEmpty() }
            assertEquals(listOf(true), results)
            assertEquals(Intent.ACTION_CHOOSER, shadowOf(activity).nextStartedActivity?.action)
        }
    }

    @Test
    fun closingTheImageViewerCancelsAShareStillCopying() {
        val results = mutableListOf<Boolean>()
        withViewer({ start -> start { results += it } }) { activity, viewer ->
            button(viewer, R.string.share).performClick()
            viewer.close()
            assertEquals("Told at once that no share sheet comes", listOf(false), results)
            Thread.sleep(300)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertEquals(listOf(false), results)
            assertNull("Nothing pops up over what came next", shadowOf(activity).nextStartedActivity)
        }
    }

    @Test
    fun hiddenImageViewerButtonsTakeNoTaps() {
        withViewer({}) { _, viewer ->
            val save = button(viewer, R.string.save)
            ReflectionHelpers.callInstanceMethod<Unit>(viewer, "toggleChrome")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            assertFalse("Hidden, not just transparent", save.isShown)
            ReflectionHelpers.callInstanceMethod<Unit>(viewer, "toggleChrome")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            assertTrue(save.isShown)
        }
    }

    @Test
    fun unlockingToShareKeepsTheLockScreenViewUpUntilTheShareSheet() {
        withLockView { activity ->
            var finished: ((Boolean) -> Unit)? = null
            activity.guardedUntil { finished = it }
            assertNull("Waits for the unlock", finished)
            shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(finished)
            assertFalse("Still up for the share sheet to start from", activity.isFinishing)
            finished!!(true)
            assertTrue(activity.isFinishing)
        }
    }

    // --- Calls on the lock screen ---

    private fun ongoingCall(): Entry = post(
        Notification.Builder(context, "calls").setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle("Maya").setContentText("Ongoing voice call")
            .setCategory(Notification.CATEGORY_CALL).setOngoing(true)
            .setContentIntent(android.app.PendingIntent.getActivity(context, 0,
                Intent("example.CALL_SCREEN").setPackage(context.packageName), android.app.PendingIntent.FLAG_IMMUTABLE))
            .build(),
        time = System.currentTimeMillis() - 120_000, id = 7, pkg = "example.voip")

    @Test
    fun aCallInProgressDoesNotKeepTheLockScreenViewAwayButARingingOneDoes() {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        Prefs.lockMode = Prefs.LOCK_WHEN_NEW
        plain("Lunch?", 4000, 2, "example.chat")
        assertEquals(Kind.CALL, ongoingCall().kind)
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        // A VoIP call holds this mode for as long as it lasts; on 2026-11-30 a WhatsApp call kept the view away for hours.
        audio.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
        assertTrue(LockPolicy.shouldShow(context))
        audio.mode = android.media.AudioManager.MODE_IN_CALL
        assertTrue(LockPolicy.shouldShow(context))
        audio.mode = android.media.AudioManager.MODE_RINGTONE
        assertFalse("Never over a call ringing in", LockPolicy.shouldShow(context))
        audio.mode = android.media.AudioManager.MODE_NORMAL
    }

    @Test
    fun tappingTheCallCardOnTheLockScreenGoesBackToTheCallWithoutUnlocking() {
        ongoingCall()
        withLockView { activity ->
            val title = views(activity.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == "Maya" }
            generateSequence(title as View) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Still locked", context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
            assertEquals("example.CALL_SCREEN", shadowOf(context as Application).nextStartedActivity?.action)
            assertTrue("Out of the call screen's way", activity.isFinishing)
        }
    }

    // --- Search over the lock screen ---

    @Test
    fun searchOverTheLockScreenTakesTheDimKeptForNoBlur() {
        // The lock-screen view keeps the wallpaper sharp, so a blur's light dim would leave it busy (ADR 0041).
        Prefs.blur = 100
        Prefs.dimBlurred = 10
        Prefs.dimPlain = 60
        withLockView { activity ->
            val search = app.chronotif.ui.SearchOverlay.show(activity.window.decorView, activity)!!
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals((0.6f * 255).toInt(), (search.background as android.graphics.drawable.ColorDrawable).color ushr 24)
        }
    }

    @Test
    fun currencyRatesWaitForAnUnlockOnTheLockScreen() {
        Prefs.currencyRates = false
        withLockView { activity ->
            val search = app.chronotif.ui.SearchOverlay.show(activity.window.decorView, activity, "100 usd to eur")!!
            shadowOf(Looper.getMainLooper()).idle()
            val offer = views(search).filterIsInstance<TextView>()
                .first { it.text.toString() == context.getString(R.string.search_currency_off_title) }
            (offer.parent as View).performClick()
            assertFalse("Not turned on while locked", Prefs.currencyRates)
            shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(Prefs.currencyRates)
            assertEquals("Search reopens unlocked with the same question",
                "app.chronotif.ui.SearchActivity", shadowOf(activity).nextStartedActivity?.component?.className)
        }
    }

    @Test
    fun definitionsShowOnTheLockScreenEvenWhenItHidesContent() {
        Prefs.definitions = true
        Prefs.lockHideContent = true
        DictionaryFixture.install(context)
        withLockView { activity ->
            val search = app.chronotif.ui.SearchOverlay.show(activity.window.decorView, activity, "define serendipity")!!
            val meaning = "the luck that comes from finding valuable things not sought for"
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                if (views(search).filterIsInstance<TextView>().any { it.text.toString() == meaning }) return@withLockView
                Thread.sleep(10)
            }
            fail("No Definition on the lock screen")
        }
    }

    @Test
    fun turningOnDefinitionsWaitsForAnUnlockOnTheLockScreen() {
        Prefs.definitions = false
        // A file URL isn't HTTP, so the download fails at once instead of reaching the network.
        Dictionary.source = "file:///nowhere"
        withLockView { activity ->
            val search = app.chronotif.ui.SearchOverlay.show(activity.window.decorView, activity, "define bank")!!
            var offer: TextView? = null
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle()
                offer = views(search).filterIsInstance<TextView>()
                    .firstOrNull { it.text.toString() == context.getString(R.string.search_definitions_off_title) }
                if (offer != null) return@repeat
                Thread.sleep(10)
            }
            (offer!!.parent as View).performClick()
            assertFalse("Not turned on while locked", Prefs.definitions)
            shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(Prefs.definitions)
            assertEquals("Search reopens unlocked with the same question",
                "app.chronotif.ui.SearchActivity", shadowOf(activity).nextStartedActivity?.component?.className)
        }
    }

    // --- What's new ---

    /** Back as Android 16 sends it to an app targeting it: to callbacks, not as a key. */
    private fun <T> withPredictiveBack(block: () -> T): T {
        val shadow = org.robolectric.shadows.ShadowWindowOnBackInvokedDispatcher::class.java
        ReflectionHelpers.callStaticMethod<Unit>(shadow, "setEnablePredictiveBack",
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        ReflectionHelpers.callInstanceMethod<Unit>(context.applicationInfo, "setEnableOnBackInvokedCallback",
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        try {
            return block()
        } finally {
            ReflectionHelpers.callInstanceMethod<Unit>(context.applicationInfo, "setEnableOnBackInvokedCallback",
                ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false))
            org.robolectric.shadows.ShadowWindowOnBackInvokedDispatcher.reset()
        }
    }

    @Test
    fun backClosesWhatsNewBeforeThePanel() = withPredictiveBack {
        post(notification("hi"), time = 1000)
        pretendUpdated()
        var panelClosed = false
        withPanelView { panel ->
            val activity = panel.context as Activity
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { panelClosed = true }
            panel.shown()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            assertNotNull(gotIt(panel.rootView))
            val dispatcher = ReflectionHelpers.callInstanceMethod<Any>(
                ReflectionHelpers.callInstanceMethod<Any>(activity.window.decorView, "getViewRootImpl"),
                "getOnBackInvokedDispatcher")
            val top = ReflectionHelpers.callInstanceMethod<android.window.OnBackInvokedCallback>(dispatcher, "getTopCallback")
            top.onBackInvoked()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            assertNull("The sheet closed", gotIt(panel.rootView))
            assertFalse("The Panel stayed", panelClosed)
            panel.dismissed()
        }
    }
}
