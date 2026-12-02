// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification
import app.chronotif.core.AlertClock
import app.chronotif.core.Attention
import app.chronotif.core.Kind
import app.chronotif.core.Meta

class Entry(
    val sbn: StatusBarNotification,
    var ranking: Ranking,
    override val alertTime: Long,
) : Meta {
    val key: String get() = sbn.key
    val n: Notification get() = sbn.notification
    val pkg: String get() = sbn.packageName
    /** One app for one user. */
    val appId = "${sbn.packageName}|${sbn.user.hashCode()}"
    override val kind = Content.kind(sbn)
    val clearable: Boolean get() = sbn.isClearable
    val isSummary get() = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
    /** Includes the system's auto-grouping, so its empty summaries can be hidden too. */
    val groupId: String? get() = if (sbn.isGroup) sbn.groupKey else null
    /** A made-up notification Chronotif draws itself, as the Tutorial does: never Android's, so nothing acts on it there. */
    val isSample: Boolean get() = pkg.startsWith(SAMPLE_PREFIX)

    companion object {
        /** The package prefix of made-up notifications. */
        const val SAMPLE_PREFIX = "app.chronotif.sample."
    }
}

/**
 * In-memory mirror of the active notifications, fed by [ListenerService].
 * Everything runs on the main thread (listener callbacks are delivered there).
 * The entries live only in memory; [put] keeps when each app last notified, and reads returning
 * snoozes, through [Prefs].
 */
object NotifStore {
    private val entries = LinkedHashMap<String, Entry>()
    /** Message cards swiped away, by notification key. Android can't remove one message, so only we hide it. */
    private val hidden = HashMap<String, MutableSet<String>>()
    private val clock = AlertClock()
    private val listeners = ArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private var pending = false

    var connected = false
        private set

    fun get(key: String): Entry? = entries[key]

    fun hiddenMessages(key: String): Set<String> = hidden[key].orEmpty()

    fun hideMessage(key: String, messageId: String) {
        if (hidden.getOrPut(key) { HashSet() }.add(messageId)) changed()
    }

    /** What the UI shows: group summaries with children, suspended apps and DND-hidden ones drop out. */
    fun visible(): List<Entry> {
        val groupsWithChildren = HashSet<String>()
        for (e in entries.values) if (!e.isSummary) e.groupId?.let(groupsWithChildren::add)
        return entries.values.filter { e ->
            !DemoMode.hides(e.pkg) &&
                !e.ranking.isSuspended &&
                e.ranking.suppressedVisualEffects and
                android.app.NotificationManager.Policy.SUPPRESSED_EFFECT_NOTIFICATION_LIST == 0 &&
                !(e.isSummary && e.groupId in groupsWithChildren)
        }
    }

    /** How many notifications show something in New ([showsNew]): the edge handle's and the tile's count. */
    fun newCount(): Int {
        val lastCheck = Prefs.lastCheck
        return visible().count { showsNew(it, lastCheck) }
    }

    /**
     * Whether [e] shows something in New, as the list draws it ([Attention.showsNew]): a
     * conversation whose New messages were all swiped away doesn't, even with checked ones left.
     */
    fun showsNew(e: Entry, lastCheck: Long): Boolean {
        if (!Attention.isNew(e, lastCheck)) return false
        // Nothing swiped away: a New notification always shows its newest message in New.
        val h = hidden[e.key] ?: return true
        return Attention.showsNew(e, lastCheck, Content.incoming(e.n), time = { it.time }, hidden = { it.id in h })
    }

    /** Whether [e] shows anything at all: not a conversation whose every message was swiped away. */
    fun showsAnything(e: Entry): Boolean {
        val h = hidden[e.key] ?: return true
        val ids = Content.incomingIds(e.n)
        return ids.isEmpty() || !h.containsAll(ids)
    }

    fun connect(active: Array<StatusBarNotification>?, map: RankingMap) {
        connected = true
        entries.clear()
        hidden.keys.retainAll(active.orEmpty().map { it.key }.toSet())
        clock.clear()
        active?.sortedBy { it.postTime }?.forEach { put(it, map) }
        changed()
    }

    fun disconnect() {
        connected = false
        entries.clear()
        hidden.clear()
        clock.clear()
        changed()
    }

    fun post(sbn: StatusBarNotification, map: RankingMap) {
        put(sbn, map)
        changed()
    }

    fun remove(key: String, map: RankingMap?) {
        entries.remove(key)
        hidden.remove(key)
        clock.onRemoved(key)
        map?.let(::rerank)
        changed()
    }

    fun rank(map: RankingMap) {
        rerank(map)
        changed()
    }

    fun addListener(l: () -> Unit) {
        listeners += l
    }

    fun removeListener(l: () -> Unit) {
        listeners -= l
    }

    /** Coalesces bursts (apps often post several notifications at once) into one UI update. */
    fun changed() {
        if (pending) return
        pending = true
        main.post {
            pending = false
            listeners.toList().forEach { it() }
        }
    }

    /** Demo mode: forgets everything it hides, so nothing can draw a real notification. */
    fun dropDemoHidden() {
        entries.values.removeAll { DemoMode.hides(it.pkg) }
        changed()
    }

    private fun put(sbn: StatusBarNotification, map: RankingMap) {
        if (DemoMode.hides(sbn.packageName)) return
        val n = sbn.notification
        val live = Content.kind(sbn) != Kind.NOTIFICATION
        val quiet = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 || live
        // Back from a snooze: Android reposts it with its old post time, but it arrives now.
        val returned = Prefs.unsnooze(sbn.key)
        val postTime = if (returned) maxOf(sbn.postTime, System.currentTimeMillis()) else sbn.postTime
        val alertTime = clock.onPosted(sbn.key, postTime, Content.signature(n), quiet,
            conversation = !live && Content.isConversation(n),
            message = Content.incomingMessage(n), returned = returned)
        entries.remove(sbn.key)
        val e = Entry(sbn, rankingOf(sbn.key, map), alertTime)
        entries[sbn.key] = e
        // Search suggests the apps that notified most recently; calls, players, Running and
        // Chronotif itself aren't suggestions.
        if (e.kind == Kind.NOTIFICATION && e.pkg != BuildConfig.APPLICATION_ID) Prefs.notified(e.appId, alertTime)
    }

    private fun rerank(map: RankingMap) {
        for (e in entries.values) e.ranking = rankingOf(e.key, map)
    }

    private fun rankingOf(key: String, map: RankingMap) = Ranking().also { map.getRanking(key, it) }
}
