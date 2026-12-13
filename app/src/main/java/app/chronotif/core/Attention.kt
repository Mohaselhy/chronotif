// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

/**
 * The attention model, free of Android types so it can be unit-tested.
 *
 * Every notification carries an [Meta.alertTime]: when it last *arrived* (first post, or an
 * update that genuinely brought new content). A single watermark, the time of the user's last
 * meaningful check, splits notifications into NEW (arrived after it) and EARLIER (already seen).
 * A Priority app's cards and Pinned cards sit in PRIORITY, above NEW, and a Quiet app's go straight
 * to EARLIER (ADR 0031): each card's [Place] moves the watermark it is split at. An Excluded app's
 * cards are left out before they get here (ADR 0032), and would be placed like a Quiet app's. Every
 * section is in time order. In EARLIER and PRIORITY, one app's cards that sit next
 * to each other and arrived close together fold into a stack ([appStacks]). A conversation's messages
 * are split the same way as notifications ([split]).
 */
interface Meta {
    val alertTime: Long
    val kind: Kind
}

/** Only [NOTIFICATION]s take part in NEW/EARLIER; the rest are live state, never "new". */
enum class Kind {
    NOTIFICATION,
    /** Ongoing or incoming call: shown first. */
    CALL,
    /** A playing or paused media player: shown after calls. */
    MEDIA,
    /** Background work (services, connected devices, downloads, navigation): collapsed last. */
    RUNNING,
}

/** What the user made an app or one of its channels (ADR 0031). Every app is Normal until picked. */
enum class Level { PRIORITY, NORMAL, QUIET, EXCLUDED }

/**
 * An app's or channel's [level], and the time it took effect: a Priority app's cards that arrived
 * after [since] go to PRIORITY, and a Normal app's after it count as New, so cards already checked
 * never come back up.
 */
data class AppLevel(val level: Level, val since: Long = 0L) {
    companion object {
        val NORMAL = AppLevel(Level.NORMAL)
    }
}

/**
 * Where a notification is split ([since]): what arrived after it sits in PRIORITY when [priority],
 * in NEW otherwise; the rest sits in EARLIER.
 */
data class Place(val since: Long, val priority: Boolean) {
    companion object {
        val NORMAL = Place(0L, false)
    }
}

class Sections<T>(
    val calls: List<T>,
    val media: List<T>,
    /** Priority apps' cards not yet opened, and Pinned cards, above NEW. */
    val priority: List<T>,
    val fresh: List<T>,
    val earlier: List<T>,
    val running: List<T>,
) {
    /** Running work alone doesn't make the list non-empty in any way worth announcing. */
    val isEmpty get() = calls.isEmpty() && media.isEmpty() && priority.isEmpty() && fresh.isEmpty() && earlier.isEmpty()
    val earlierCount get() = earlier.size
}

object Attention {

    /**
     * Newest first everywhere, EARLIER included; [appStacks] folds EARLIER and PRIORITY only where that
     * keeps time order. [place] says where each notification splits; by default, at [lastCheck].
     */
    fun <T : Meta> sections(
        items: Collection<T>, lastCheck: Long,
        place: (T) -> Place = { Place(lastCheck, false) },
    ): Sections<T> {
        val byRecent = items.sortedByDescending { it.alertTime }
        val calls = ArrayList<T>()
        val media = ArrayList<T>()
        val running = ArrayList<T>()
        val priority = ArrayList<T>()
        val fresh = ArrayList<T>()
        val earlier = ArrayList<T>()
        for (item in byRecent) when (item.kind) {
            Kind.CALL -> calls += item
            Kind.MEDIA -> media += item
            Kind.RUNNING -> running += item
            Kind.NOTIFICATION -> {
                val p = place(item)
                when {
                    item.alertTime <= p.since -> earlier += item
                    p.priority -> priority += item
                    else -> fresh += item
                }
            }
        }
        return Sections(calls, media, priority, fresh, earlier, running)
    }

    /** How long a Priority app's card may stay in PRIORITY unopened when the user picked Never. */
    const val NO_LIMIT = Long.MAX_VALUE

    /**
     * Where a notification splits ([Place]). A [pinned] card sits whole in PRIORITY, a conversation with
     * every message. A Priority app's split moves when the notification is opened ([openedAt]) and
     * trails [now] by the Priority time limit ([limit]), not at a check. A Normal app's splits at the
     * check. A Quiet or Excluded app's cards are never New.
     */
    fun place(
        level: AppLevel, lastCheck: Long, openedAt: Long = 0L, pinned: Boolean = false,
        now: Long = 0L, limit: Long = NO_LIMIT,
    ): Place = when {
        pinned -> Place(Long.MIN_VALUE, true)
        level.level == Level.PRIORITY ->
            Place(maxOf(level.since, openedAt, if (limit == NO_LIMIT) Long.MIN_VALUE else now - limit), true)
        level.level == Level.NORMAL -> Place(maxOf(lastCheck, level.since), false)
        else -> Place(Long.MAX_VALUE, false)
    }

    /**
     * [from] made [to] at [now]. Nothing already checked comes back up: a Normal app made Priority
     * takes its New cards along, Earlier stays; leaving Priority, going Quiet or going Excluded counts
     * as a check of that app's cards. Leaving Excluded doesn't: excluding hid the cards without them
     * being seen, so what arrived since the last check, and since it was excluded, comes back up.
     */
    fun relevel(from: AppLevel, to: Level, lastCheck: Long, now: Long): AppLevel = when {
        from.level == to -> from
        from.level == Level.EXCLUDED && to != Level.QUIET -> AppLevel(to, maxOf(lastCheck, from.since))
        to == Level.PRIORITY && from.level == Level.NORMAL -> AppLevel(to, maxOf(lastCheck, from.since))
        else -> AppLevel(to, now)
    }

    /** How far behind an app stack's newest card another card from that app may be and still join it. */
    const val STACK_WINDOW = 30 * 60_000L

    /**
     * Folds EARLIER's or PRIORITY's [cards] (newest first) into app stacks (ADR 0004). A card joins the stack above it
     * only when it comes straight after it, from the same [app], within [window] of the stack's newest
     * card, so a stack never holds an old card above a newer one from another app. A null [app] stands
     * alone (a conversation that is already its own stack).
     */
    fun <T> appStacks(
        cards: List<T>, time: (T) -> Long, app: (T) -> String?, window: Long = STACK_WINDOW,
    ): List<List<T>> {
        val stacks = ArrayList<MutableList<T>>()
        for (card in cards) {
            val stack = stacks.lastOrNull()
            val a = app(card)
            if (stack != null && a != null && app(stack[0]) == a && time(stack[0]) - time(card) <= window) {
                stack += card
            } else stacks += mutableListOf(card)
        }
        return stacks
    }

    /** Stable app buckets, in newest-first order of their first member.
     * Null keys remain singletons. Callers keep attention sections separate. */
    fun <T> groupByApp(cards: List<T>, app: (T) -> String?): List<List<T>> {
        val groups = ArrayList<MutableList<T>>()
        val indexed = HashMap<String, MutableList<T>>()
        for (card in cards) {
            val key = app(card)
            if (key == null) groups += mutableListOf(card)
            else indexed.getOrPut(key) { mutableListOf<T>().also { groups.add(it) } }.add(card)
        }
        return groups
    }

    /**
     * Whether [item] arrived since the last check, for whatever announces arrivals (the lock-screen
     * view, the edge handle's count): a New card, or a Priority card that came in since. A Quiet app's
     * never did.
     */
    fun isNew(item: Meta, lastCheck: Long, level: AppLevel = AppLevel.NORMAL) = above(item, arrivedSince(level, lastCheck))

    /**
     * What [isNew] measures arrivals from: the last check, or the app's setting changing if later.
     * Never, for a Quiet or Excluded app, pinned or not.
     */
    fun arrivedSince(level: AppLevel, lastCheck: Long): Long =
        if (level.level == Level.QUIET || level.level == Level.EXCLUDED) Long.MAX_VALUE else maxOf(lastCheck, level.since)

    /**
     * How many of a New conversation's incoming messages (send times, oldest first) are New: those
     * sent after the check, and at least the latest, since its arrival is what made it New.
     */
    fun newMessages(times: List<Long>, lastCheck: Long): Int =
        times.count { it > lastCheck }.coerceIn(minOf(1, times.size), times.size)

    /** Whether [item] arrived after [since] ([Place.since]): it sits in PRIORITY or NEW, not EARLIER. */
    fun above(item: Meta, since: Long) = item.kind == Kind.NOTIFICATION && item.alertTime > since

    /**
     * A conversation's incoming [messages] (oldest first) split at [since] (ADR 0002): the check, or
     * whatever [place] gives for it. The [hidden] ones are left out of both parts. Only a
     * conversation [above] the split has New messages, and which ones they are ([newMessages]) is
     * decided before hiding: swiping away the only New message leaves nothing New rather than moving a
     * checked message up into New.
     */
    fun <M> split(
        item: Meta, since: Long, messages: List<M>, time: (M) -> Long, hidden: (M) -> Boolean,
    ): Split<M> {
        val newCount = if (above(item, since)) newMessages(messages.map(time), since) else 0
        val cut = messages.size - newCount
        return Split(messages.subList(cut, messages.size).filterNot(hidden), messages.subList(0, cut).filterNot(hidden))
    }

    /**
     * Whether [item] shows anything that arrived since the last check: a [New][isNew] notification
     * without incoming [messages], or one with a message since then still shown ([split]). The edge
     * handle, the tile and the lock screen's wake all ask this, so they agree on what is New.
     */
    fun <M> showsNew(
        item: Meta, lastCheck: Long, messages: List<M>, time: (M) -> Long, hidden: (M) -> Boolean,
        level: AppLevel = AppLevel.NORMAL,
    ): Boolean = isNew(item, lastCheck, level) &&
        (messages.isEmpty() || split(item, arrivedSince(level, lastCheck), messages, time, hidden).new.isNotEmpty())

    /** A check never moves the watermark backwards. */
    fun advance(lastCheck: Long, seenUpTo: Long) = maxOf(lastCheck, seenUpTo)
}

/** A conversation's shown messages in New and in Earlier, both oldest first: see [Attention.split]. */
class Split<M>(val new: List<M>, val earlier: List<M>)

/** Identity of the latest incoming message; zero time means the app supplied only plain text. */
data class MessageStamp(val time: Long, val signature: Int)

/**
 * Tracks when each notification last arrived. Apps re-post the same key constantly
 * (progress, timestamps, silent refreshes). Incoming conversation messages count even when
 * silent; other content changes count only when the app didn't mark the update as quiet.
 * A notification coming back from a snooze ([returned]) arrives when it's posted (ADR 0010).
 */
class AlertClock {
    private class State(val alertTime: Long, val signature: Int, val message: MessageStamp?)

    private val states = HashMap<String, State>()

    fun onPosted(
        key: String, postTime: Long, signature: Int, quiet: Boolean,
        conversation: Boolean = false, message: MessageStamp? = null, returned: Boolean = false,
    ): Long {
        val prev = states[key]
        val incoming = message != null && (prev?.message == null ||
            message.time > prev.message.time ||
            (message.time == 0L && message != prev.message))
        val arrived = if (conversation) incoming else !quiet && signature != prev?.signature
        val alertTime = when {
            returned -> postTime
            // First sight of a chat (after a restart, or an app re-alerting old chats): it arrived with
            // its latest message, not now. The sender's clock may run a little ahead, hence min.
            prev == null && conversation && message != null && message.time > 0 -> minOf(postTime, message.time)
            prev == null || arrived -> postTime
            else -> prev.alertTime
        }
        // Keep the newest incoming marker when an app trims history or adds an outgoing reply.
        val latest = if (message != null && (prev?.message == null || message.time >= prev.message.time)) {
            message
        } else prev?.message
        states[key] = State(alertTime, signature, latest)
        return alertTime
    }

    fun onRemoved(key: String) {
        states.remove(key)
    }

    fun clear() = states.clear()
}

/** Short relative timestamps, iOS style: now, 5m, 3h, Yesterday, then a date label. */
object RelTime {
    sealed interface Label {
        data object Now : Label
        data class Minutes(val m: Int) : Label
        data class Hours(val h: Int) : Label
        data object Yesterday : Label
        data object Older : Label
    }

    fun of(now: Long, t: Long, startOfToday: Long): Label {
        val d = (now - t).coerceAtLeast(0)
        return when {
            d < 60_000 -> Label.Now
            d < 3_600_000 -> Label.Minutes((d / 60_000).toInt())
            t >= startOfToday || d < 6 * 3_600_000 -> Label.Hours((d / 3_600_000).toInt())
            t >= startOfToday - 86_400_000 -> Label.Yesterday
            else -> Label.Older
        }
    }
}
