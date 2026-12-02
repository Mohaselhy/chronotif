// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Notification
import android.content.Context
import app.chronotif.core.AppLevel
import app.chronotif.core.Attention
import app.chronotif.core.Level

/**
 * The Tutorial's notifications: [Samples] with a last check of their own. What the user does with
 * them changes only these samples and is reported as an [Event], so the Tutorial can tell when a
 * step is done. Nothing reaches Android, another app or the real last check.
 */
class TutorialSource(initial: List<Entry>, lastCheck: Long, internal var onEvent: (Event) -> Unit) : CardSource {

    enum class Event {
        PANEL_OPENED, PANEL_CLOSED, STACK_OPENED, STACK_CLOSED, PREVIEW, CHECKED, REPLIED, SNOOZED, CLEARED,
        /** A sample app made a Priority app or a Quiet app, or a sample pinned; the real settings never change. */
        PRIORITY_SET, QUIET_SET, PINNED,
        /** Search pulled down in the Panel, opened anywhere else, an answer shown, an app tapped. */
        SEARCH, SEARCH_ELSEWHERE, ANSWER_SHOWN, APP_TAPPED,
        /**
         * On the lock-screen stand-in: the Pile folded by Back or tapped open, an unlock asked for, a
         * double tap slept, a Lock-screen shortcut held, a mode picked.
         */
        PILE_FOLDED, PILE_TAPPED, UNLOCK_ASKED, SLEPT, SHORTCUT_HELD, LOCK_MODE_PICKED,
    }

    private val entries = initial.toMutableList()
    private val hidden = HashMap<String, MutableSet<String>>()
    private val listeners = ArrayList<() -> Unit>()
    private val levels = HashMap<String, AppLevel>()
    private val channels = HashMap<Pair<String, String>, AppLevel>()
    private val opened = HashMap<String, Long>()
    private val pins = HashMap<String, Long>()

    override var lastCheck = lastCheck
        private set

    override val connected get() = true

    /** Like [NotifStore.visible]: a conversation with every message hidden, or an Excluded sample, is gone. */
    override fun visible(): List<Entry> = entries.filter { e ->
        val ids = Content.incomingIds(e.n)
        (ids.isEmpty() || !hiddenMessages(e.key).containsAll(ids)) && level(e).level != Level.EXCLUDED
    }

    override fun get(key: String) = entries.firstOrNull { it.key == key }

    override fun hiddenMessages(key: String): Set<String> = hidden[key].orEmpty()

    override fun markChecked(seenUpTo: Long) {
        if (seenUpTo <= lastCheck) return
        lastCheck = seenUpTo
        changed()
        onEvent(Event.CHECKED)
    }

    override fun level(e: Entry): AppLevel {
        val app = levels[e.appId] ?: AppLevel.NORMAL
        if (app.level == Level.EXCLUDED) return app
        return channels[e.appId to e.channelId] ?: app
    }

    override fun openedAt(e: Entry) = opened[e.key] ?: 0L

    override fun pinnedUntil(e: Entry) = pins[e.key] ?: 0L

    override fun appLevel(appId: String) = (levels[appId] ?: AppLevel.NORMAL).level

    override fun channelLevel(appId: String, channelId: String) = channels[appId to channelId]?.level

    // The samples' levels only last as long as the Tutorial; the real settings never change.
    override fun setAppLevel(appId: String, level: Level) {
        levels[appId] = Attention.relevel(levels[appId] ?: AppLevel.NORMAL, level, lastCheck, System.currentTimeMillis())
        changed()
        if (level == Level.PRIORITY) onEvent(Event.PRIORITY_SET) else if (level == Level.QUIET) onEvent(Event.QUIET_SET)
    }

    override fun setChannelLevel(appId: String, channelId: String, level: Level?) {
        val app = levels[appId] ?: AppLevel.NORMAL
        val from = channels[appId to channelId] ?: app
        if (level == null) channels -= appId to channelId
        else channels[appId to channelId] = Attention.relevel(from, level, lastCheck, System.currentTimeMillis())
        changed()
        if (level == Level.PRIORITY) onEvent(Event.PRIORITY_SET) else if (level == Level.QUIET) onEvent(Event.QUIET_SET)
    }

    override fun pin(e: Entry, until: Long) {
        pins[e.key] = until
        changed()
        onEvent(Event.PINNED)
    }

    override fun unpin(e: Entry) {
        pins -= e.key
        changed()
    }

    override fun addListener(l: () -> Unit) {
        listeners += l
    }

    override fun removeListener(l: () -> Unit) {
        listeners -= l
    }

    /** Adds [e], or replaces the sample with its key: a new message in a conversation. */
    fun post(e: Entry) {
        entries.removeAll { it.key == e.key }
        entries += e
        changed()
    }

    // A sample has nothing to open: its card opens in place instead.
    override fun open(context: Context, e: Entry) = false

    override fun action(context: Context, e: Entry, a: Notification.Action) = false

    override fun reply(context: Context, e: Entry, a: Notification.Action, text: CharSequence): Boolean {
        opened[e.key] = System.currentTimeMillis()
        changed()
        onEvent(Event.REPLIED)
        return true
    }

    override fun dismissAll(entries: List<Entry>) {
        val gone = entries.filter { it.clearable }.map { it.key }.toSet()
        if (gone.isEmpty()) return
        this.entries.removeAll { it.key in gone }
        changed()
        onEvent(Event.CLEARED)
    }

    override fun hideMessage(key: String, messageId: String) {
        hidden.getOrPut(key) { HashSet() } += messageId
        changed()
        onEvent(Event.CLEARED)
    }

    override fun snooze(e: Entry, until: Long) {
        entries.removeAll { it.key == e.key }
        changed()
        onEvent(Event.SNOOZED)
    }

    override fun dismissMedia(context: Context, e: Entry) = false

    override fun noticed(what: CardSource.Noticed) = onEvent(Event.valueOf(what.name))

    private fun changed() = listeners.toList().forEach { it() }
}
