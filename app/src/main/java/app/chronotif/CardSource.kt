// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Notification
import android.content.Context
import app.chronotif.core.AppLevel
import app.chronotif.core.Attention
import app.chronotif.core.Level
import app.chronotif.core.Place
import app.chronotif.core.Usage

/**
 * Where the Panel and the lock-screen view get the notifications they draw, the last check that
 * splits them into New and Earlier, and where what the user does with a card goes. [Real] is the
 * phone's own notifications, with every action reaching Android or the app. Another source, such
 * as the Tutorial's samples, can stand in without any of it touching Android or the real check.
 */
interface CardSource {
    /** Whether notification access is connected; when it isn't, the list says so. */
    val connected: Boolean

    /** What may be shown, as [NotifStore.visible] gives it. */
    fun visible(): List<Entry>

    fun get(key: String): Entry?

    /** Messages of [key]'s conversation hidden by swiping their card away. */
    fun hiddenMessages(key: String): Set<String>

    /** The time up to which this source's notifications have been checked. */
    val lastCheck: Long

    /** The Panel was seen up to [seenUpTo]: what arrived by then moves to Earlier. */
    fun markChecked(seenUpTo: Long)

    /** What [e] is by its app's or channel's App level (ADR 0031). */
    fun level(e: Entry): AppLevel = AppLevel.NORMAL

    /** When [e] was last opened from Chronotif: a Priority app's card stays up until it is. */
    fun openedAt(e: Entry): Long = 0L

    /** Until when [e] is pinned: 0 when it isn't, [Prefs.PIN_FOREVER] until it's unpinned. */
    fun pinnedUntil(e: Entry): Long = 0L

    /** How long a Priority app's card may stay in Priority unopened ([Attention.NO_LIMIT] for Never). */
    val priorityLimit: Long get() = Attention.NO_LIMIT

    /** Where [e] splits between Priority or New and Earlier at [now]. */
    fun place(e: Entry, now: Long): Place =
        Attention.place(level(e), lastCheck, openedAt(e), pinnedUntil(e) > now, now, priorityLimit)

    /** The level [appId] was given; Normal until picked. */
    fun appLevel(appId: String): Level = Level.NORMAL

    /** The level [channelId] of [appId] was given itself, or null while it follows its app. */
    fun channelLevel(appId: String, channelId: String): Level? = null

    /** Makes [appId] a [level] app, from a card's Preview or Settings. */
    fun setAppLevel(appId: String, level: Level) {}

    /** Gives a channel its own [level], or with null makes it follow its app again. */
    fun setChannelLevel(appId: String, channelId: String, level: Level?) {}

    /** Pins [e] until [until] ([Prefs.PIN_FOREVER] until unpinned). */
    fun pin(e: Entry, until: Long) {}

    fun unpin(e: Entry) {}

    fun addListener(l: () -> Unit)

    fun removeListener(l: () -> Unit)

    /** Opens what the notification points to. True if there was something to open. */
    fun open(context: Context, e: Entry): Boolean

    /** Runs one of [e]'s buttons. True if it's expected to bring up an activity. */
    fun action(context: Context, e: Entry, a: Notification.Action): Boolean

    fun reply(context: Context, e: Entry, a: Notification.Action, text: CharSequence): Boolean

    fun dismissAll(entries: List<Entry>)

    /** Hides one message of a conversation: Android can't drop it from the notification. */
    fun hideMessage(key: String, messageId: String)

    fun snooze(e: Entry, until: Long)

    /** Swipes a paused Media player away; false when it can't go (see [MediaDismiss]). */
    fun dismissMedia(context: Context, e: Entry): Boolean

    /** What the user did in the Panel that a stand-in source may follow, as the Tutorial does. */
    enum class Noticed { PANEL_OPENED, PANEL_CLOSED, STACK_OPENED, STACK_CLOSED, PREVIEW, SEARCH }

    fun noticed(what: Noticed) {}

    /** The phone's notifications, as Android delivers them, and the real last check. */
    object Real : CardSource {
        override val connected get() = NotifStore.connected
        override fun visible() = NotifStore.visible()
        override fun get(key: String) = NotifStore.get(key)
        override fun hiddenMessages(key: String) = NotifStore.hiddenMessages(key)
        override val lastCheck get() = Prefs.lastCheck
        override fun markChecked(seenUpTo: Long) = Prefs.markChecked(seenUpTo)
        override fun level(e: Entry) = Prefs.levelOf(e)
        override fun openedAt(e: Entry) = Prefs.openedAt(e.key)
        override fun pinnedUntil(e: Entry) = Prefs.pinnedUntil(e.key)
        override val priorityLimit get() = Prefs.priorityLimit
        override fun appLevel(appId: String) = Prefs.appLevel(appId).level
        override fun channelLevel(appId: String, channelId: String) = Prefs.channelLevel(appId, channelId)
        override fun setAppLevel(appId: String, level: Level) {
            Prefs.setAppLevel(appId, level)
            countLevel(level)
        }
        override fun setChannelLevel(appId: String, channelId: String, level: Level?) {
            Prefs.setChannelLevel(appId, channelId, level)
            level?.let(::countLevel)
        }
        private fun countLevel(level: Level) = when (level) {
            Level.PRIORITY -> count(Usage.Count.PRIORITY_SET)
            Level.QUIET -> count(Usage.Count.QUIET_SET)
            Level.EXCLUDED -> count(Usage.Count.EXCLUDED_SET)
            Level.NORMAL -> Unit
        }
        override fun pin(e: Entry, until: Long) {
            Prefs.pin(e.key, until)
            count(Usage.Count.PINNED)
        }
        override fun unpin(e: Entry) {
            Prefs.unpin(e.key)
            count(Usage.Count.UNPINNED)
        }
        override fun addListener(l: () -> Unit) = NotifStore.addListener(l)
        override fun removeListener(l: () -> Unit) = NotifStore.removeListener(l)
        // Opening a card, using one of its buttons or replying deals with it: a Priority card leaves Priority.
        override fun open(context: Context, e: Entry) = Act.open(context, e).also {
            if (it) {
                Prefs.markOpened(e.key)
                count(Usage.Count.NOTIFICATION_OPENED)
            }
        }
        // Act can't tell a sample by its button alone, so the backstop for buttons and replies is here.
        override fun action(context: Context, e: Entry, a: Notification.Action): Boolean =
            dispatchAction(context, e, a) == Act.Sent.OPENS

        /** Distinguish a successful background action from a failed delivery.
         * The floating host can offer SystemUI on failure instead of retrying the intent. */
        internal fun dispatchAction(context: Context, e: Entry, a: Notification.Action,
            showFailure: Boolean = true): Act.Sent {
            if (e.isSample) return Act.Sent.FAILED
            // On the custom build, locked actions must satisfy the narrow floating policy.
            // Recheck the live notification so an updated/removed action is not sent.
            val current = get(e.key)
            val live = current?.n?.actions?.firstOrNull {
                it.actionIntent == a.actionIntent && it.title?.toString() == a.title?.toString() &&
                    it.semanticAction == a.semanticAction
            }
            val km = context.getSystemService(android.app.KeyguardManager::class.java)
            val locked = BuildConfig.CUSTOM && (km.isKeyguardLocked || km.isDeviceLocked)
            val blocked = locked && (current == null || live == null ||
                !Act.canRunFloatingAction(context, current, live))
            val sent = when {
                live == null || blocked -> Act.Sent.FAILED
                locked && current != null -> Act.floatingAction(context, current, live)
                else -> Act.action(context, live)
            }
            if (sent != Act.Sent.FAILED) {
                Prefs.markOpened(e.key)
                count(Usage.Count.ACTION_TAPPED)
            } else if (BuildConfig.CUSTOM && showFailure) {
                val reason = when {
                    blocked -> R.string.floating_action_system_only
                    current == null -> R.string.notification_action_gone
                    live == null -> R.string.notification_action_changed
                    else -> R.string.notification_action_failed
                }
                android.widget.Toast.makeText(context, reason,
                    android.widget.Toast.LENGTH_LONG).show()
            }
            // Delivery is not proof of reading a conversation or stopping a service.
            // Let Android's notification listener report the real update/removal.
            return sent
        }
        override fun reply(context: Context, e: Entry, a: Notification.Action, text: CharSequence) =
            (!e.isSample && Act.reply(context, a, text)).also {
                if (it) {
                    Prefs.markOpened(e.key)
                    count(Usage.Count.REPLY_SENT)
                }
            }
        override fun dismissAll(entries: List<Entry>) {
            Act.dismissAll(entries)
            count(Usage.Count.CLEARED)
        }
        override fun hideMessage(key: String, messageId: String) = NotifStore.hideMessage(key, messageId)
        override fun snooze(e: Entry, until: Long) {
            Act.snooze(e, until)
            count(Usage.Count.SNOOZED)
        }
        override fun dismissMedia(context: Context, e: Entry) =
            MediaDismiss.dismiss(context, e).also { if (it) count(Usage.Count.MEDIA_DISMISSED) }

        // Only the real Panel is counted for Usage data: the Tutorial has its own source.
        override fun noticed(what: Noticed) = when (what) {
            Noticed.PANEL_OPENED -> count(Usage.Count.PANEL_OPENED)
            Noticed.PANEL_CLOSED -> UsageData.sendIfDue()
            Noticed.STACK_OPENED -> count(Usage.Count.STACK_OPENED)
            Noticed.PREVIEW -> count(Usage.Count.PREVIEW_OPENED)
            Noticed.SEARCH -> count(Usage.Count.SEARCH_OPENED)
            Noticed.STACK_CLOSED -> Unit
        }

        private fun count(c: Usage.Count) = UsageData.count(c)
    }
}
