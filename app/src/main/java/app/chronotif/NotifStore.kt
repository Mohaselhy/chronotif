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
import app.chronotif.core.FloatingChargingDismissals
import app.chronotif.core.Kind
import app.chronotif.core.Level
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
    internal val isChargingInfo: Boolean get() = !isSummary && FloatingChargingDismissals.isChargingInfo(
        kind, n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
    val isSummary get() = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
    /** Includes the system's auto-grouping, so its empty summaries can be hidden too. */
    val groupId: String? get() = if (sbn.isGroup) sbn.groupKey else null
    /** The app's channel; a conversation's own channel counts as the channel it was split from. */
    val channelId: String get() = ranking.channel?.let { it.parentChannelId ?: it.id } ?: n.channelId ?: ""
    /** Unknown for a conversation's own channel, whose name is the conversation's. */
    val channelName: String? get() = ranking.channel?.takeIf { it.parentChannelId == null }?.name?.toString()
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
 * snoozes, through [Prefs], and remembers the channels it sees in [SeenChannels].
 */
object NotifStore {
    private val entries = LinkedHashMap<String, Entry>()
    /** Message cards swiped away, by notification key. Android can't remove one message, so only we hide it. */
    private val hidden = HashMap<String, MutableSet<String>>()
    // Only the floating lock-screen presentation is affected; Android and the panel remain unchanged.
    private val floatingCharging = FloatingChargingDismissals()

    internal fun isFloatingChargingHidden(e: Entry): Boolean = floatingCharging.isHidden(e.key, e.isChargingInfo)

    internal fun hideFloatingCharging(e: Entry): Boolean {
        val live = entries[e.key] ?: return false
        if (!connected || live.appId != e.appId || !live.isChargingInfo) return false
        if (floatingCharging.hide(live.key, true)) changed()
        return true
    }
    private val clock = AlertClock()
    private val listeners = ArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private var pending = false
    // A group summary can outlive its final child for a few listener callbacks.
    // Keep this short grace window group-local; never suppress fresh child cards.
    private val emptiedGroups = HashMap<String, Long>()
    private const val SUMMARY_GRACE_MS = 1000L

    var connected = false
        private set

    fun get(key: String): Entry? = entries[key]

    fun hiddenMessages(key: String): Set<String> = hidden[key].orEmpty()

    fun hideMessage(key: String, messageId: String) {
        if (hidden.getOrPut(key) { HashSet() }.add(messageId)) changed()
    }

    /**
     * What the UI shows: group summaries with children or no meaningful content, suspended apps, DND-hidden ones and Excluded
     * apps and channels drop out (ADR 0032). [includeExcluded] is only for safety checks, such as not
     * covering an Excluded app's alarm.
     */
    fun visible(includeExcluded: Boolean = false): List<Entry> {
        val groupsWithChildren = HashSet<String>()
        for (e in entries.values) if (!e.isSummary) e.groupId?.let(groupsWithChildren::add)
        return entries.values.filter { e ->
            !DemoMode.hides(e.pkg) &&
                !e.ranking.isSuspended &&
                e.ranking.suppressedVisualEffects and
                android.app.NotificationManager.Policy.SUPPRESSED_EFFECT_NOTIFICATION_LIST == 0 &&
                !(e.isSummary && (e.groupId in groupsWithChildren || isEmptyGroupSummary(e) || isSettlingGroupSummary(e))) &&
                (includeExcluded || Prefs.levelOf(e).level != Level.EXCLUDED)
        }
    }

    /** Only ordinary clearable summaries of a recently emptied group are deferred. */
    private fun isSettlingGroupSummary(e: Entry): Boolean =
        e.isSummary && e.kind == Kind.NOTIFICATION && e.clearable &&
            (emptiedGroups[e.groupId] ?: 0L) > android.os.SystemClock.elapsedRealtime()

    private fun noteLastChildRemoved(e: Entry) {
        if (e.isSummary || e.kind != Kind.NOTIFICATION) return
        val group = e.groupId ?: return
        if (entries.values.any { !it.isSummary && it.groupId == group }) return
        val deadline = android.os.SystemClock.elapsedRealtime() + SUMMARY_GRACE_MS
        emptiedGroups[group] = deadline
        main.postDelayed({
            if (emptiedGroups[group] == deadline) {
                emptiedGroups.remove(group)
                // A real standalone summary that survives the grace period
                // becomes visible again; nothing is cancelled or deleted.
                if (entries.values.any { it.isSummary && it.groupId == group }) changed()
            }
        }, SUMMARY_GRACE_MS)
    }

    /** Android can leave a contentless group summary briefly after its last child is removed. */
    private fun isEmptyGroupSummary(e: Entry): Boolean {
        if (!e.isSummary || e.kind != Kind.NOTIFICATION || !e.clearable) return false
        val x = e.n.extras
        // A summary may be actionable or image-only even without any text.
        if (!e.n.actions.isNullOrEmpty() || e.n.getLargeIcon() != null ||
            x.containsKey(Notification.EXTRA_PICTURE) || x.containsKey("android.pictureIcon") ||
            x.containsKey(Notification.EXTRA_HISTORIC_MESSAGES)) return false
        if (e.n.contentView != null || e.n.bigContentView != null || e.n.headsUpContentView != null ||
            x.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 || x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return false
        return listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_TITLE_BIG, Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT,
        ).all { x.getCharSequence(it).isNullOrBlank() } &&
            x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty().all { it.isNullOrBlank() } &&
            !x.containsKey(Notification.EXTRA_MESSAGES)
    }

    /** How many notifications show something in New ([showsNew]): the edge handle's and the tile's count. */
    fun newCount(): Int {
        val lastCheck = Prefs.lastCheck
        return visible().count { showsNew(it, lastCheck) }
    }

    /**
     * Whether [e] shows something that arrived since the last check ([Attention.showsNew]), New or
     * Priority: a conversation whose new messages were all swiped away doesn't, even with older ones left.
     */
    fun showsNew(e: Entry, lastCheck: Long): Boolean {
        val level = Prefs.levelOf(e)
        if (!Attention.isNew(e, lastCheck, level)) return false
        // Nothing swiped away: a New notification always shows its newest message.
        val h = hidden[e.key] ?: return true
        return Attention.showsNew(e, lastCheck, Content.incoming(e.n), time = { it.time }, hidden = { it.id in h }, level = level)
    }

    /** Whether [e] shows anything at all: not a conversation whose every message was swiped away. */
    fun showsAnything(e: Entry): Boolean {
        val h = hidden[e.key] ?: return true
        val ids = Content.incomingIds(e.n)
        return ids.isEmpty() || !h.containsAll(ids)
    }

    fun connect(active: Array<StatusBarNotification>?, map: RankingMap) {
        connected = true
        emptiedGroups.clear()
        entries.clear()
        hidden.keys.retainAll(active.orEmpty().map { it.key }.toSet())
        floatingCharging.clear()
        clock.clear()
        active?.sortedBy { it.postTime }?.forEach { put(it, map) }
        Prefs.forgetOpened(entries.keys)
        Prefs.forgetPins(entries.keys)
        changed()
    }

    fun disconnect() {
        connected = false
        emptiedGroups.clear()
        entries.clear()
        hidden.clear()
        floatingCharging.clear()
        clock.clear()
        changed()
    }

    fun post(sbn: StatusBarNotification, map: RankingMap) {
        put(sbn, map)
        changed()
    }

    fun remove(key: String, map: RankingMap?) {
        entries.remove(key)?.let(::noteLastChildRemoved)
        hidden.remove(key)
        floatingCharging.remove(key)
        clock.onRemoved(key)
        if (Prefs.openedAt(key) != 0L) Prefs.forgetOpened(entries.keys)
        // A snoozed card keeps its pin for when it comes back.
        if (Prefs.pinnedUntil(key) != 0L) Prefs.forgetPins(entries.keys)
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
        entries.values.removeAll {
            if (!DemoMode.hides(it.pkg)) false else {
                floatingCharging.remove(it.key)
                true
            }
        }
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
        floatingCharging.onPosted(e.key, e.isChargingInfo)
        SeenChannels.note(e)
        // Search suggests the apps that notified most recently; calls, players, Running and
        // Chronotif itself aren't suggestions.
        if (e.kind == Kind.NOTIFICATION && e.pkg != BuildConfig.APPLICATION_ID) Prefs.notified(e.appId, alertTime)
    }

    private fun rerank(map: RankingMap) {
        for (e in entries.values) {
            e.ranking = rankingOf(e.key, map)
            SeenChannels.note(e)
        }
    }

    private fun rankingOf(key: String, map: RankingMap) = Ranking().also { map.getRanking(key, it) }
}
