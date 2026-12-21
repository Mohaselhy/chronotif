// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.animation.LayoutTransition
import android.animation.ValueAnimator
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.view.animation.DecelerateInterpolator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.SystemClock
import android.service.notification.NotificationListenerService.Ranking
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.chronotif.Act
import app.chronotif.CardSource
import app.chronotif.Apps
import app.chronotif.Content
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.NotifStore
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.SeenChannels
import app.chronotif.Viewable
import app.chronotif.core.Attention
import app.chronotif.core.Kind
import app.chronotif.core.Level

/**
 * Renders calls, media, PRIORITY / NEW / EARLIER and the collapsed Running group into a [LinearLayout], shared by the panel and the
 * lock-screen view. Rows are keyed and views reused, so live updates animate in place
 * instead of rebuilding the list.
 */
class NotifList(
    private val host: Host,
    private val container: LinearLayout,
    private val onLock: Boolean,
    /** Whose notifications these are, and where what the user does with them goes. */
    val source: CardSource = CardSource.Real,
    private val mediaDismiss: (Context, Entry) -> Boolean = source::dismissMedia,
    private val floatingLock: Boolean = false,
    private val expandedCardMaxHeight: Int = 0,
    private val floatingMediaViewportHeight: Int = 0,
    private val requestFloatingMediaRoom: (MediaPlayerView) -> Boolean = { false },
    private val openSeparateFloatingMedia: ((MediaPlayerView) -> Boolean)? = null,
) : CardCallbacks {

    interface Host {
        /** Starts what the user opens; the panel and lock screen may be windows, not activities. */
        val context: Context
        /** Something was launched; get out of the way. */
        fun launched()
        /** The last content-free removal gap has finished on this exact list. */
        fun floatingRemovalFinished(rows: LinearLayout) {}
        /** Run [action] now, or after the user unlocks (lock screen). */
        fun guarded(action: () -> Unit)
        /** Request native authentication for an explicit notification action, or hand off to SystemUI. */
        fun requestActionUnlock(e: Entry, action: android.app.Notification.Action, index: Int) = guarded { }
        fun requestNotificationUnlock(e: Entry) = guarded { }
        fun animateStackChange(change: () -> Unit) = change()
        /** Explicit tap on a live substack front; the floating host can use
         * its existing interactive group convergence without a touch drag. */
        fun animateTappedGroupClose(id: String, anchor: CardView): Boolean = false
        fun animateTappedGroupOpen(id: String, anchor: CardView, detailId: String?): Boolean = false
        /**
         * As [guarded], for an [action] that finishes later, such as a copy before a share sheet:
         * the host stays up until the action says it's finished, and closes if it launched something.
         */
        fun guardedUntil(action: (finished: (launched: Boolean) -> Unit) -> Unit) =
            guarded { action { opened -> if (opened) launched() } }
        /** Still showing once [guarded] has unlocked, so Search can stay open rather than reopen. */
        val keepsSearchAfterUnlock: Boolean get() = false
        /** Lock screen only: a reply the app wants unlocked first continues in the panel. */
        fun replyElsewhere(e: Entry, actionIndex: Int) {}
    }

    /**
     * One row of the list. Most rows are bound again on every render. A card is [drawn] from its
     * look alone, and drawn again only when the look changes, so reopening a kept panel updates
     * just the cards that changed.
     */
    private class Row private constructor(
        val id: String, val make: () -> View, val look: (() -> Any)?, val draw: (View, Any?) -> Unit,
    ) {
        // One-shot handoff belongs to this render's row only, not a global
        // animation queue. Deferred row placement consumes it once as well.
        var tappedRevealHeight = 0
        var tappedRevealIconTop: CardView.FacePositions? = null
        var tappedRevealShapeRadius: Float? = null
        // Compact swipe prediction only; never changes dismissal semantics.
        var revealKeys: Set<String> = emptySet()
        var revealCount = 0
        var revealSafe = false

        companion object {
            operator fun invoke(id: String, make: () -> View, bind: (View) -> Unit) = Row(id, make, null) { v, _ -> bind(v) }

            /**
             * [draw] gets the look that decided the redraw, and the draw functions sit in the
             * companion, where the list's state (what's expanded, being replied to, dismissed) is
             * out of reach. What a card shows from elsewhere, such as the entry's ranking, still
             * has to be put in its look by hand: see [CardLook].
             */
            fun <L : Any> drawn(id: String, make: () -> View, look: () -> L, draw: (View, L) -> Unit) =
                Row(id, make, look) { v, l ->
                    @Suppress("UNCHECKED_CAST")
                    draw(v, l as L)
                }
        }
    }

    private val ctx = container.context
    private val pal = Palette(ctx)
    private val views = HashMap<String, View>()
    /** The look each card was last drawn with: see [Row.drawn]. */
    private val bound = HashMap<String, Any?>()
    private var compactRevealId: String? = null
    private var compactRevealView: View? = null
    private var compactRevealLook: Any? = null

    private fun updateCompactReveal(front: Row?, notifications: List<Row>, count: Int) {
        val pile = container as? FloatingPileRows ?: return
        val next = if (front != null && front.revealSafe && front.revealKeys.isNotEmpty() &&
            notifications.none { it !== front && it.revealKeys.any(front.revealKeys::contains) }) {
            val rest = notifications.filter { it !== front }
            (rest.firstOrNull { it.id in pileIds } ?: rest.firstOrNull())
                ?.takeIf { it.revealKeys.isNotEmpty() && it.id != "m:access" }
        } else null
        // Ambiguous overlapping conversation sections or partial group
        // dismissal keep the established behavior, rather than showing a
        // notification that the existing dismissal action may also remove.
        if (next == null || front == null || front.id == "m:access") {
            clearCompactReveal()
            return
        }
        val same = compactRevealId == next.id
        val v = compactRevealView?.takeIf { same } ?: next.make()
        val look = next.look?.invoke()
        if (!same || look == null || compactRevealLook != look) {
            next.draw(v, look)
            compactRevealLook = look
        }
        compactRevealId = next.id
        compactRevealView = v
        val face = when (v) {
            is CardView -> v
            is StackView -> v.card
            else -> null
        }
        face?.applyGroupColourSlot(null)
        pile.setCompactReveal(face, (count - front.revealCount).coerceAtLeast(1), next.id)
    }

    private fun clearCompactReveal() {
        compactRevealId = null
        compactRevealView = null
        compactRevealLook = null
        (container as? FloatingPileRows)?.setCompactReveal(null, 0)
    }
    private val expanded = HashSet<String>()
    private data class TapReveal(val group: String, val height: Int, val iconTop: CardView.FacePositions?, val shapeRadius: Float?)
    private var tapReveal: TapReveal? = null

    private fun renderTappedGroup(group: String, compactHeight: Int, iconTop: CardView.FacePositions?, shapeRadius: Float?) {
        val previous = tapReveal
        tapReveal = if (floatingLock && !floatingCollapsed && compactHeight > 0)
            TapReveal(group, compactHeight, iconTop, shapeRadius) else null
        try {
            render()
        } finally {
            tapReveal = previous
        }
    }

    private fun seedTappedGroup(group: String, rows: List<Row>) {
        val reveal = tapReveal?.takeIf { it.group == group } ?: return
        rows.firstOrNull { it.id.startsWith("c:") || it.id.startsWith("m:") }?.let {
            it.tappedRevealHeight = reveal.height
            it.tappedRevealIconTop = reveal.iconTop
            it.tappedRevealShapeRadius = reveal.shapeRadius
        }
    }

    private val openStacks = HashSet<String>()
    private var fingerGroup: String? = null
    private var fingerGroupClosing = false
    private var fingerGroupAddedDetail: String? = null
    private var fingerGroupIds: List<String> = emptyList()
    private val openGroupRows = HashMap<String, List<String>>()
    private val topGroupIds = HashMap<String, String>()
    private val swipeGroupClosers = HashMap<String, () -> Unit>()
    private val colourGroupIds = HashMap<String, String>()
    private val colourSlots = LinkedHashMap<String, Int>()

    private fun registerGroupColour(ids: List<String>, group: String) {
        if (!floatingLock) return
        for (row in FloatingGroupDisclosure.swipeMembers(ids)) colourGroupIds.putIfAbsent(row, group)
    }

    private fun registerGroupSwipe(ids: List<String>, group: String, close: () -> Unit) {
        for (row in FloatingGroupDisclosure.swipeMembers(ids)) {
            // Nested conversations own their own swipe when open. An app
            // group owns remaining cards, including a folded conversation.
            topGroupIds.putIfAbsent(row, group)
            swipeGroupClosers.putIfAbsent(row, close)
        }
    }

    // Rendered open app/conversation groups only; a standalone card is not a substack.
    internal fun hasOpenFloatingSubstack(): Boolean =
        openGroupRows.isNotEmpty() || fingerGroup != null || replying != null

    internal fun beginFloatingGroupDrag(id: String, closing: Boolean = false, detailId: String? = null): Boolean {
        val pile = container as? FloatingPileRows ?: return false
        if (!floatingLock || floatingCollapsed || floatingMotionSuspended || fingerGroup != null ||
            pile.removalReflowHeld || pile.atomicRemovalPending) return false
        if (closing) {
            if (id !in openStacks || openGroupRows[id].isNullOrEmpty() ||
                views["sh:$id"]?.parent !== container) return false
        } else {
            if (id in openStacks ||
                (views["as:$id"]?.parent !== container && views["cs:$id"]?.parent !== container)) return false
        }
        suspendFloatingMotion(true)
        fingerGroup = id
        fingerGroupClosing = closing
        fingerGroupAddedDetail = null
        if (closing) {
            // Closing uses the existing live rows; do not resize on claim.
            fingerGroupIds = openGroupRows[id].orEmpty()
        } else {
            openStacks += id
            if (detailId != null && expanded.add(detailId)) fingerGroupAddedDetail = detailId
            render()
        }
        if (fingerGroupIds.isEmpty()) {
            finishFloatingGroupDrag(id, false)
            return false
        }
        return true
    }

    internal fun floatingGroupDragRows(id: String): List<View> =
        if (fingerGroup == id) fingerGroupIds.mapNotNull { views[it]?.takeIf { row -> row.parent === container } }
        else emptyList()

    private var atomicInnerClose = false

    internal fun finishFloatingGroupDrag(id: String, commit: Boolean) {
        if (fingerGroup != id) return
        val closing = fingerGroupClosing
        val addedDetail = fingerGroupAddedDetail
        fingerGroupAddedDetail = null
        fingerGroup = null
        fingerGroupClosing = false
        fingerGroupIds = emptyList()
        if (FloatingInnerGroupTiming.keepOpen(closing, commit)) {
            // Already open: completed opening or cancelled closing.
        } else {
            openStacks -= id
            if (!closing) addedDetail?.let { expanded.remove(it) }
            // Complete the folded-list handoff in this UI pass, rather than
            // displaying a partially reconciled set of rows on the next frame.
            atomicInnerClose = closing && commit
            try {
                render()
            } finally {
                atomicInnerClose = false
            }
        }
        suspendFloatingMotion(false)
        if (commit) source.noticed(if (closing) CardSource.Noticed.STACK_CLOSED
            else CardSource.Noticed.STACK_OPENED)
    }

    private val topGroupClosers = HashMap<String, () -> Unit>()

    private fun closeTappedGroup(id: String, rowId: String, fallback: () -> Unit) {
        val anchor = views[rowId] as? CardView
        if (anchor == null || anchor.parent !== container ||
            !host.animateTappedGroupClose(id, anchor)) fallback()
    }
    /** Header/Show less and the release-only fallback use the same existing
     * group convergence as a front-card tap, when the live group is ready.
     * Ordinary panels and active replies retain their original close path. */
    private fun closeGroupWithLiveMotion(id: String, fallback: () -> Unit) {
        if (floatingLock && !floatingCollapsed) {
            val anchor = openGroupRows[id].orEmpty().asSequence()
                .mapNotNull { views[it]?.takeIf { row -> row.parent === container && row.isShown } }
                .mapNotNull { row ->
                    when (row) {
                        is CardView -> row
                        is StackView -> row.card
                        else -> null
                    }
                }
                .firstOrNull { it.height > 0 && it.isAttachedToWindow }
            if (anchor != null && host.animateTappedGroupClose(id, anchor)) return
        }
        fallback()
    }

    private val pendingDismiss = HashSet<String>()
    // Only remember row IDs and a short action deadline, not old content.
    private val displayedRemovalKeys = HashMap<String, Set<String>>()
    private val actionRemovalRequests = FloatingActionRemovalRequests()
    private val releasedSwipeRows = FloatingActionRemovalRequests()
    private val groupClearRows = FloatingActionRemovalRequests()
    private var groupClearUntil = 0L

    /** The X is a clear operation, not a group-fold operation. Leave the
     * expanded group intact while Android/local message removals resolve.
     * Only actually missing rows can enter the geometry handoff. */
    private fun clearExpandedGroup(stackId: String, action: () -> Unit) {
        if (!floatingLock || floatingCollapsed || floatingMotionSuspended ||
            source !== CardSource.Real || !source.connected) {
            openStacks -= stackId
            action()
            return
        }
        val now = SystemClock.uptimeMillis()
        groupClearUntil = now + 2000L
        val ids = openGroupRows[stackId].orEmpty() +
            colourGroupIds.filterValues { it == stackId }.keys + "sh:$stackId"
        for (id in ids) groupClearRows.record(id, now)
        action()
        // If Android refuses a member, leave the surviving group expanded.
        // A completely removed group must not reopen a future notification.
        container.postDelayed({
            if ("sh:$stackId" !in views) openStacks -= stackId
        }, 900L)
    }

    override fun onFloatingSwipeReleased(card: CardView) {
        if (!floatingLock || floatingCollapsed || floatingMotionSuspended ||
            !container.isAttachedToWindow || !source.connected) return
        val row = (card.parent as? StackView) ?: card
        if (row.parent !== container) return
        val id = row.tag as? String ?: return
        releasedSwipeRows.record(id, SystemClock.uptimeMillis())
    }

    private fun rememberActionRemoval(e: Entry) {
        if (!floatingLock || floatingCollapsed || floatingMotionSuspended ||
            source !== CardSource.Real || !source.connected ||
            !container.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return
        actionRemovalRequests.record(e.key, SystemClock.uptimeMillis())
    }

    private fun confirmedActionRows(): Set<String> {
        if (!floatingLock || floatingCollapsed || floatingMotionSuspended ||
            !source.connected || !container.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
            actionRemovalRequests.clear()
            return emptySet()
        }
        val removed = actionRemovalRequests.confirmed(SystemClock.uptimeMillis()) { source.get(it) == null }
        return displayedRemovalKeys.filterValues { keys -> keys.any { it in removed } }.keys
    }
    private val pendingSubstackDismiss = FloatingSubstackDismissals<Entry>()
    private var substackDismissTicket: Any? = null

    /** Keep a released folded substack from being rebuilt between Android's
     * individual removal callbacks. Only the explicitly requested members
     * are temporarily omitted from this floating list. */
    private fun dismissFoldedSubstack(action: () -> Unit) {
        if (!floatingLock || floatingCollapsed || floatingMotionSuspended || source !== CardSource.Real) {
            action()
            return
        }
        val ticket = Any()
        val previous = substackDismissTicket
        substackDismissTicket = ticket
        try {
            action()
        } finally {
            substackDismissTicket = previous
        }
        // Local message hides are synchronous; system removal callbacks may
        // arrive separately. One authoritative layout starts the old gap clock.
        render()
        container.postDelayed({
            if (pendingSubstackDismiss.finish(ticket) && container.isAttachedToWindow) render()
        }, 900L)
    }
    private var replying: Pair<String, Int>? = null
    private var runningRevealed = false

    /** Floating lock cards start with one real card and open into the original list. */
    var floatingCollapsed: Boolean = floatingLock

    /**
     * Lock screen only: room between the clock and New. The lock-screen view sizes it so that,
     * scrolled to the top, New's first card rests at the bottom as the Pile (ADR 0011).
     */
    var gap = 0
        set(v) {
            if (field == v) return
            field = v
            views["sp"]?.let { it.layoutParams = LinearLayout.LayoutParams(-1, v) }
        }

    /**
     * Lock screen only: room above the newest Media player for its artwork, shown large while the
     * list rests (ADR 0012). The lock-screen view sizes it; 0 when there is no artwork to show.
     */
    var artRoom = 0
        set(v) {
            if (field == v) return
            field = v
            views["art"]?.let { it.layoutParams = LinearLayout.LayoutParams(-1, v) }
        }

    /** The row [artRoom] sizes. */
    val artRow: View? get() = views["art"]?.takeIf { it.parent === container }

    /** The player whose artwork shows large: the newest one, on the lock screen, with no call going. */
    val featured: MediaPlayerView?
        get() = (featuredId?.let { views[it] } as? MediaPlayerView)?.takeIf { it.parent === container }
    private var featuredId: String? = null

    /** The row [gap] sizes; the rows after it are the list the Pile unfolds into. */
    val spacer: View? get() = views["sp"]?.takeIf { it.parent === container }

    /**
     * The Pile's card: Priority's newest card or stack, else New's newest card or Conversation stack, or
     * empty when both are empty. Opened,
     * a stack is several rows (its header and one card per message), and all of them stay out of the fold.
     */
    val pile: List<View> get() = pileIds.mapNotNull { views[it]?.takeIf { v -> v.parent === container } }
    private var pileIds: List<String> = emptyList()

    /** Whether the Pile's card is open: a stack opened in place, or a card expanded. */
    var pileOpened = false
        private set
    private var pileOpen: (() -> Unit)? = null
    private var pileClose: (() -> Unit)? = null

    /**
     * Opens the Pile's card in place, as tapping it in the open list would: a Conversation stack
     * opens with its newest message expanded, a card expands. False when there's nothing to open.
     */
    fun openPileCard(): Boolean {
        val open = pileOpen?.takeIf { !pileOpened } ?: return false
        open()
        render()
        return true
    }

    /** Closes the Pile's card back to how it rests. */
    fun closePileCard() {
        val close = pileClose?.takeIf { pileOpened } ?: return
        close()
        render()
    }

    /** What closing one notification's card or stack undoes: opened, expanded, being replied to. */
    private fun closeOf(e: Entry, stackId: String?) = {
        stackId?.let { openStacks -= it }
        expanded.removeAll { it == e.key || it.startsWith("${e.key}#") }
        if (replying?.first.let { it == e.key || it?.startsWith("${e.key}#") == true }) replying = null
    }

    /**
     * What the Pile holds, as last rendered: Priority's cards and stacks, then New's cards and
     * Conversation stacks. And the cards or stacks in Earlier.
     */
    var pilePieces = 0
        private set
    var earlierPieces = 0
        private set
    /** An open Preview or image viewer: whose notification it shows, and whether an update still matches it. */
    private class Open(val key: String, val overlay: Overlay, val stillShows: (Entry) -> Boolean = { true })

    private val overlays = ArrayList<Open>()

    /** Newest arrival time the user has had on screen; feeds the last-check watermark. */
    var shownUpTo = 0L
        private set

    private val transition = LayoutTransition().apply {
        enableTransitionType(LayoutTransition.CHANGING)
        setDuration(Motion.ms(200))
    }

    /**
     * The panel animates cards into place. The lock-screen view doesn't: its Pile measures where
     * cards are to fold them, and a card caught mid-animation would throw it off.
     */
    private val animates = !onLock
    private val floatingMotion = if (floatingLock) FloatingRowsMotion(container) else null

    private var floatingMotionSuspended = false
    internal fun suspendFloatingMotion(value: Boolean) {
        floatingMotionSuspended = value
        if (value) floatingMotion?.stop()
    }

    internal fun cancelFloatingCardMorphs() {
        // Only called once the list is invisible; never snap a visible card to
        // its final height just because the user starts folding the whole pile.
        for (i in 0 until container.childCount) {
            when (val row = container.getChildAt(i)) {
                is CardView -> row.cancelHeightMorph()
                is StackView -> row.card.cancelHeightMorph()
                is MediaPlayerView -> row.collapseFloatingMedia()
            }
        }
    }
    internal fun prepareFloatingMotion() { if (!floatingMotionSuspended) floatingMotion?.beforeChange() }
    internal fun stopFloatingMotion() {
        floatingMotion?.stop()
        actionRemovalRequests.clear()
        releasedSwipeRows.clear()
        groupClearRows.clear()
        groupClearUntil = 0L
        clearRemovalGaps()
    }

    init {
        if (animates) container.layoutTransition = transition
    }

    /**
     * Back to how a newly built list starts: cards collapsed, no reply box and Running folded. A panel kept between opens calls this so each open starts the same.
     */
    fun resetUi() {
        expanded.clear()
        openStacks.clear()
        replying = null
        runningRevealed = false
    }

    /** A conversation focuses its latest message card: see [messageCard]. */
    fun focus(key: String, replyIndex: Int) {
        if (source.get(key)?.kind == Kind.RUNNING) runningRevealed = true
        expanded += key
        if (replyIndex >= 0) replying = key to replyIndex
        openStacks += newStackId(key)
        openStacks += priorityStackId(key)
        openStacks += earlierStackId(key)
    }

    private var discloseSoleGroupOnRender = false

    internal fun renderOpeningFloatingPile() {
        discloseSoleGroupOnRender = true
        render()
    }

    fun render() {
        val discloseSoleGroup = discloseSoleGroupOnRender
        discloseSoleGroupOnRender = false
        topGroupClosers.clear()
        topGroupIds.clear()
        colourGroupIds.clear()
        swipeGroupClosers.clear()
        openGroupRows.clear()
        fingerGroupIds = emptyList()
        val today = Ui.Today()
        val vis = HashMap<String, LockPolicy.Vis>()
        val lock = if (onLock) LockPolicy.Snapshot(ctx) else null
        val all = source.visible().filter { e ->
            if (floatingLock && source === CardSource.Real && NotifStore.isFloatingChargingHidden(e)) return@filter false
            if (floatingLock && !floatingCollapsed && e.clearable && pendingSubstackDismiss.hides(e.key, e))
                return@filter false
            if (lock == null) return@filter true
            val v = LockPolicy.visibility(e, lock)
            vis[e.key] = v
            v != LockPolicy.Vis.HIDE
        }
        // An open overlay shows only what its card may: it closes once the notification is gone,
        // or the lock screen starts hiding its content.
        overlays.removeAll { open ->
            val now = all.firstOrNull { it.key == open.key }
            when {
                !(open.overlay as View).isAttachedToWindow -> true
                now == null || vis[open.key] == LockPolicy.Vis.REDACT || !open.stillShows(now) -> {
                    open.overlay.close()
                    true
                }
                else -> false
            }
        }
        val lastCheck = source.lastCheck
        // Pins and the Priority time limit end by the clock: the list is placed afresh each render.
        val now = System.currentTimeMillis()
        val places = all.associateWith { source.place(it, now) }
        val s = Attention.sections(all, lastCheck) { places.getValue(it) }
        // Running progress can change alertTime while a swipe is exiting.
        // Preserve the existing displayed order only during a removal/handoff;
        // actual arrivals, disappearances and privacy updates still render.
        val pileForRemoval = container as? FloatingPileRows
        val removalInProgress = floatingLock && !floatingCollapsed &&
            (pileForRemoval?.removalReflowHeld == true ||
                pileForRemoval?.atomicRemovalPending == true ||
                (0 until container.childCount).any { i ->
                    when (val v = container.getChildAt(i)) {
                        is CardView -> v.swipe.dismissing
                        is StackView -> v.card.swipe.dismissing
                        else -> false
                    }
                })
        val running = if (removalInProgress) {
            val order = (0 until container.childCount).mapNotNull { i ->
                (container.getChildAt(i).tag as? String)?.let { it to i }
            }.toMap()
            s.running.sortedBy { order["c:${it.key}"] ?: Int.MAX_VALUE }
        } else s.running
        val rows = ArrayList<Row>()
        shownUpTo = 0L

        fun redacted(e: Entry) = vis[e.key] == LockPolicy.Vis.REDACT

        fun card(e: Entry, style: CardView.Style, newSince: Long = Long.MAX_VALUE) {
            shownUpTo = maxOf(shownUpTo, e.alertTime)
            val look = {
                val r = redacted(e)
                CardLook(e, style, open = e.key in expanded && !r,
                    reply = replying?.takeIf { it.first == e.key }?.second ?: -1, newSince, r,
                    dismissing = e.key in pendingDismiss, ago = Ui.relTime(ctx, e.alertTime, today),
                    name = conversationName(e), icons = Apps.generation,
                    localChargingDismiss = floatingLock && source === CardSource.Real && !r && e.isChargingInfo).also {
                    it.today = today
                    it.content = contentOf(e, r)
                }
            }
            rows += Row.drawn("c:${e.key}", { CardView(ctx, this, inlineLockDetails = floatingLock, expandedCardMaxHeight = expandedCardMaxHeight, allowHeightMorph = { !floatingMotionSuspended }) }, look, ::drawCard).also {
                it.revealKeys = setOf(e.key)
                it.revealCount = 1
                it.revealSafe = e.clearable
            }
        }

         val clearableOrdinary = all.filter { it.kind == Kind.NOTIFICATION && it.clearable }
        val clearAction: (() -> Unit)? = if (floatingLock && source === CardSource.Real && clearableOrdinary.isNotEmpty()) {
            {
                if (LockPolicy.allowsFloatingCards(ctx)) {
                    val keys = clearableOrdinary.mapTo(HashSet()) { it.key }
                    val live = source.visible().filter { it.key in keys && it.kind == Kind.NOTIFICATION &&
                        it.clearable && LockPolicy.visibility(ctx, it) != LockPolicy.Vis.HIDE }
                    if (live.isNotEmpty()) dismissAll(live)
                }
            }
        } else null

        fun player(e: Entry, pages: List<Entry> = emptyList()) {
            rows += Row(if (floatingLock) "mp:active" else "mp:${e.key}", {
                MediaPlayerView(ctx, this, floatingLock = floatingLock,
                    availableMediaHeight = { player ->
                        val viewport = container.parent as? android.widget.ScrollView
                        FloatingMediaViewport.room(floatingMediaViewportHeight, container.height, player.height,
                            viewport == null || viewport.scrollY != 0 || viewport.canScrollVertically(1))
                    },
                    allowMediaMorph = {
                        val pile = container as? FloatingPileRows
                        floatingMotionSuspended == false && pile?.removalReflowHeld != true &&
                            pile?.atomicRemovalPending != true
                    }, requestMediaRoom = requestFloatingMediaRoom).apply {
                    openSeparateMedia = openSeparateFloatingMedia
                }
            }) { v ->
                v as MediaPlayerView
                if (floatingLock) {
                    v.bindFloatingPlayers(e, contentOf(e, redacted(e)),
                        pages.map { it to contentOf(it, redacted(it)) })
                    v.bindFloatingPills(clearAction)
                } else v.bind(e, contentOf(e, redacted(e)))
                if (e.key !in pendingDismiss) v.swipe.reset(v)
                // An unchanged layout parameter must not restart window measurement
                // for each live playback notification update.
                val lp = v.layoutParams as? LinearLayout.LayoutParams
                if (lp == null || lp.topMargin != dp(8)) v.layoutParams = gap(8)
            }
        }

        if (!source.connected) {
            rows += message("m:access", R.string.no_access_title, R.string.no_access_body) {
                host.context.startActivity(Intent(ctx, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                host.launched()
            }
        } else if (s.isEmpty && running.isEmpty()) {
            if (!onLock) rows += message("m:empty", R.string.empty_title, R.string.empty_body)
        }

        // Live state first, like the system shade: calls, then media players.
        s.calls.forEach { card(it, CardView.Style.FULL) }
        featuredId = null
        if (onLock && !floatingLock && s.calls.isEmpty() && s.media.isNotEmpty() && !redacted(s.media[0])) {
            featuredId = "mp:${s.media[0].key}"
            rows += Row("art", { View(ctx) }) { v -> v.layoutParams = LinearLayout.LayoutParams(-1, artRoom) }
        }
        // This preference affects only the floating lock list, folded and expanded.
        // Do not dismiss a notification, stop playback or change the regular panel.
        if (!floatingLock) s.media.forEach { player(it) }
        else {
            val candidates = if (Prefs.floatingLockMedia) s.media else emptyList()
            if (source === CardSource.Real) {
                val last = candidates.firstOrNull { !redacted(it) && MediaAppShortcuts.isPlayer(it.pkg) &&
                    LockPolicy.playing(ctx, it) }
                if (last != null) MediaAppShortcuts.remember(ctx, last)
                else if (MediaAppShortcuts.lastPlayer(ctx) == null) {
                    candidates.firstOrNull { !redacted(it) && MediaAppShortcuts.isPlayer(it.pkg) }
                        ?.let { MediaAppShortcuts.remember(ctx, it) }
                }
            }
            val selected = candidates.firstOrNull { !redacted(it) && LockPolicy.playing(ctx, it) }
                ?: candidates.firstOrNull { !redacted(it) } ?: candidates.firstOrNull()
            if (selected != null) player(selected, candidates.filter { !redacted(it) })
            else if (Prefs.floatingLockMedia && (clearAction != null || MediaAppShortcuts.available(ctx))) {
                rows += Row("ap:media", { FloatingActionPills(ctx, this) }) { v ->
                    (v as FloatingActionPills).bind(clearAction)
                    v.layoutParams = gap(8).apply { height = dp(FloatingActionPills.HEIGHT_DP) }
                }
            }
        }
        // On the lock screen, the clock's room: the rest of the list unfolds from the Pile below it.
        if (onLock && !floatingLock) rows += Row("sp", { View(ctx) }) { v -> v.layoutParams = LinearLayout.LayoutParams(-1, gap) }

        // A conversation that lists its messages is split by message: those since its split (the
        // check; for a Priority app its last open or the time limit; for a pinned chat, none) stack
        // in Priority or New, the rest in Earlier
        // (ADR 0002, ADR 0031). Each part sorts by its newest message, the time its card shows: apps
        // quietly repost old chats, which moves the notification's own time.
        val priority = ArrayList<Piece>()
        val fresh = ArrayList<Piece>()
        val earlier = ArrayList<Piece>()
        for (e in s.priority + s.fresh + s.earlier) {
            val place = places.getValue(e)
            val since = place.since
            // What arrived since the split goes to Priority for a Priority app or a pinned card, to New otherwise.
            val above = if (place.priority) priority else fresh
            val c = contentOf(e, redacted(e))
            val hidden = source.hiddenMessages(e.key)
            val incoming = c.messages.filter { it.incoming }
            if (incoming.isEmpty()) {
                when (cardPlace(e, c, hidden, since)) {
                    true -> {
                        val canOpen = !c.redacted && (c.expandable || !e.n.actions.isNullOrEmpty())
                        above += Piece(e.alertTime, e, c, null, whole = true, opened = e.key in expanded,
                            open = { expanded += e.key }.takeIf { canOpen }, close = closeOf(e, null)) { style ->
                            card(e, style, newSince = since)
                        }
                    }
                    false -> earlier += Piece(e.alertTime, e, c, null, whole = true) { style -> card(e, style) }
                    null -> {}
                }
                continue
            }
            val split = Attention.split(e, since, incoming, time = { it.time }, hidden = { it.id in hidden })
            val new = split.new
            val old = split.earlier
            if (new.isNotEmpty()) {
                val stackId = if (above === priority) priorityStackId(e.key) else newStackId(e.key)
                val one = new.singleOrNull()?.let { "${e.key}#${it.id}" }
                val replyingHere = replying?.first.let { r -> r == e.key || new.any { r == "${e.key}#${it.id}" } }
                // Priority or New holds the conversation's newest shown message, which also answers to its key (focus).
                val opened = if (one != null) one in expanded || e.key in expanded
                    else stackId in openStacks || replyingHere
                // A stack opens with its newest message expanded, the one woken up for.
                val open = if (one != null) ({ expanded += one }) else ({
                    openStacks += stackId
                    expanded += e.key
                    source.noticed(CardSource.Noticed.STACK_OPENED)
                })
                above += Piece(new.last().time, e, c, new, whole = true, opened, open, closeOf(e, stackId)) { style ->
                    // Clearing this stack clears the notification, its Earlier part with it (ADR 0002).
                    conversation(stackId, e, c, new, style, rows, today, e.clearable) { dismissAll(listOf(e)) }
                }
            }
            if (old.isNotEmpty()) earlier += Piece(old.last().time, e, c, old, whole = new.isEmpty()) { style ->
                conversation(earlierStackId(e.key), e, c, old, style, rows, today, canClear) { clear(listOf(this)) }
            }
        }

        pileIds = emptyList()
        pileOpened = false
        pileOpen = null
        pileClose = null
        /** The Pile's card is the first thing drawn after [start]: its rows, and how it opens and closes. */
        fun pileTop(start: Int, opened: Boolean, open: (() -> Unit)?, close: () -> Unit) {
            if (pileIds.isNotEmpty()) return
            pileIds = rows.subList(start, rows.size).map { it.id }
            pileOpened = opened
            pileOpen = open
            pileClose = close
        }
        var pile = 0
        // Priority apps' cards and pinned cards, above New, never receding at a check. One app's neighbouring cards
        // that arrived close together stack, as in Earlier, but show in full.
        if (priority.isNotEmpty()) {
            rows += header("h:priority", ctx.getString(R.string.section_priority) + "  ${priority.size}", null)
            val stacks = sectionStacks(priority, "priority")
            stacks.forEachIndexed { i, stack ->
                val start = rows.size
                if (stack.size == 1) {
                    val p = stack[0]
                    p.show(CardView.Style.FULL)
                    if (i == 0) pileTop(start, p.opened, p.open, p.close)
                } else {
                    appStack(stack, rows, today, CardView.Style.FULL, "priority")
                    val id = appStackId(stack, "priority")
                    if (i == 0) pileTop(start, id in openStacks, {
                        openStacks += id
                        source.noticed(CardSource.Noticed.STACK_OPENED)
                    }, { openStacks -= id })
                }
            }
            pile += stacks.size
        }
        if (fresh.isNotEmpty()) {
            if (!floatingLock) rows += header("h:new", ctx.getString(R.string.section_new) + "  ${fresh.size}", null)
            val stacks = sectionStacks(fresh, "new")
            stacks.forEachIndexed { i, stack ->
                val start = rows.size
                if (stack.size == 1) {
                    val p = stack[0]
                    p.show(CardView.Style.FULL)
                    if (i == 0) pileTop(start, p.opened, p.open, p.close)
                } else {
                    appStack(stack, rows, today, CardView.Style.FULL, "new")
                    val id = appStackId(stack, "new")
                    if (i == 0) pileTop(start, id in openStacks, {
                        openStacks += id
                        source.noticed(CardSource.Noticed.STACK_OPENED)
                    }, { openStacks -= id })
                }
            }
            pile += stacks.size
        }
        pilePieces = pile

        earlierPieces = earlier.size
        if (earlier.isNotEmpty()) {
            // Clear acts on what Earlier shows, the Earlier part of a conversation that is also in New included.
            rows += header("h:earlier", ctx.getString(R.string.section_earlier),
                clear = { clear(earlier) }.takeIf { earlier.any { it.canClear } })
            // One app's neighbouring cards that arrived close together fold into a stack (ADR 0004).
            // A conversation with several messages is already its own stack, so it stands alone.
            val stacks = sectionStacks(earlier, "earlier")
            for (stack in stacks) {
                if (stack.size == 1) stack[0].show(CardView.Style.RECEDED)
                else appStack(stack, rows, today, section = "earlier")
            }
        }

        // Always-running services and other background work: out of the way unless asked for.
        if (running.isNotEmpty()) {
            // The floating pile has one expansion state. Running uses its
            // existing header and cards in the full list, not a second hidden
            // expansion state that can make a successful swipe look inert.
            if (!FloatingRunningSection.showCards(floatingLock, floatingCollapsed, runningRevealed)) {
                rows += pill("p:running", ctx.getString(R.string.running_count, running.size)) {
                    runningRevealed = true
                    render()
                }
            } else {
                rows += header("h:running", ctx.getString(R.string.section_running),
                    clear = { dismissAll(running) }.takeIf { running.any { it.clearable } })
                running.forEach { card(it, CardView.Style.COMPACT) }
            }
        }

        parsed.keys.retainAll(all.mapTo(HashSet()) { it.key })
        if (floatingLock && !floatingCollapsed && discloseSoleGroup) {
            // Examine the complete desired rows, not the frame-budgeted
            // attached children. One app/conversation group should reveal
            // its constituent notifications on the outer upward swipe.
            val group = FloatingGroupDisclosure.soleGroup(rows.map { it.id }.takeWhile { it != "h:running" })
            if (group != null && openStacks.add(group)) {
                render()
                source.noticed(CardSource.Noticed.STACK_OPENED)
                return
            }
        }
        // Reserve existing slots before allocating any new group. A nested
        // folded face owns its own palette just like its disclosed children.
        if (floatingLock && !floatingCollapsed) {
            val activeGroups = rows.mapNotNull { row ->
                if (row.id.startsWith("as:") || row.id.startsWith("cs:")) row.id.substring(3)
                else colourGroupIds[row.id]
            }.toSet()
            colourSlots.keys.retainAll(activeGroups)
            for (group in activeGroups) colourSlots.getOrPut(group) {
                FloatingCardAppearance.groupSlot(group, colourSlots.values.toSet())
            }
        }
        // Use the same lock-policy-filtered count in both pile states, so
        // the compact count-badge slot does not change the pill-to-card gap.
        val visibleCount = if (floatingLock) s.calls.size +
            priority.sumOf { it.msgs?.size ?: 1 } +
            fresh.sumOf { it.msgs?.size ?: 1 } + earlier.sumOf { it.msgs?.size ?: 1 } else 0
        var separateIcons = false
        if (floatingLock) {
            // Use the same filtered source and actual row membership as the
            // cards, before reducing the list to the compact front. Do not
            // expose hidden or redacted small icons, even briefly.
            // Running is a summary row in the compact pile, so it has no
            // per-entry reveal keys there. Its eligible icons still belong
            // in the capsule in both layouts; the red count remains unchanged.
            val represented = if (Prefs.floatingRecentAppIcons)
                FloatingRecentIcons.representedKeys(rows.flatMap { it.revealKeys }, s.running.map { it.key })
                else emptySet()
            val entries = all.filter { it.key in represented &&
                vis[it.key] == LockPolicy.Vis.SHOW }
            (container as? FloatingPileRows)?.recentIcons?.bind(entries, visibleCount)
            val hasPill = rows.any { it.id.startsWith("mp:") || it.id.startsWith("ap:") }
            // Preserve the existing no-media, above-cards free-space behavior.
            // An independent lower or opposite-side capsule gets its own real
            // measured strip, so it cannot overlap the cards or the sensor.
            separateIcons = entries.any { !it.isSample && it.n.smallIcon != null } &&
                (if (hasPill) Prefs.floatingIconsBelow != Prefs.floatingMediaBelow
                    else Prefs.floatingIconsBelow)
        }
        if (floatingLock && floatingCollapsed) {
            // Keep the original priority/new Pile card and media above it. The window
            // wraps only these rows; the native keyguard remains responsible for the sensor.
            val notifications = rows.filter { r ->
                listOf("c:", "m:", "as:", "cs:").any { r.id.startsWith(it) }
            }
            val media = rows.filter { it.id.startsWith("mp:") }
            val runningRow = rows.firstOrNull { it.id == "p:running" }
            val front = notifications.firstOrNull { it.id in pileIds } ?: notifications.firstOrNull()
            val compact = ArrayList<Row>()
            media.firstOrNull()?.let { compact += it }
            rows.firstOrNull { it.id.startsWith("ap:") }?.let { compact += it }
            val hasMedia = compact.isNotEmpty()
            val trailingPill = (hasMedia && Prefs.floatingMediaBelow) ||
                (separateIcons && Prefs.floatingIconsBelow)
            // Reserve a small lower extension for the collapsed front card only.
            (container as? FloatingPileRows)?.setCompactStack(
                front?.id?.takeUnless { it == "m:access" }, visibleCount, trailingPill)
            if (front != null && front.id != "m:access" &&
                FloatingCardAppearance.showOuterCountBadge(visibleCount)) {
                compact += Row("pile:count", {
                    android.widget.FrameLayout(ctx).apply {
                        isClickable = false
                        isFocusable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        addView(OuterCountBadgeView(ctx), android.widget.FrameLayout.LayoutParams(
                            dp(FloatingCardAppearance.OUTER_BADGE_SIZE),
                            dp(FloatingCardAppearance.OUTER_BADGE_SIZE),
                            Gravity.LEFT or Gravity.TOP).apply { leftMargin = dp(10) })
                    }
                }) { v ->
                    v.layoutParams = LinearLayout.LayoutParams(-1, dp(
                        FloatingCardAppearance.OUTER_BADGE_SIZE + FloatingCardAppearance.OUTER_BADGE_GAP))
                    val badge = (v as android.widget.FrameLayout).getChildAt(0) as OuterCountBadgeView
                    badge.bind(visibleCount)
                }
            }
            if (hasMedia && !Prefs.floatingMediaBelow && front != null && front.id != "m:access" &&
                !FloatingCardAppearance.showOuterCountBadge(visibleCount)) {
                compact += mediaGapRow()
            }
            if (front != null) compact += front
            else if (media.isEmpty() && runningRow != null) compact += runningRow
            positionFloatingPills(compact, separateIcons)
            if (trailingPill && front != null && front.id != "m:access" && visibleCount > 1) {
                val afterFront = compact.indexOf(front) + 1
                val extension = dp(FloatingCardAppearance.pilePeekHeight(
                    visibleCount, Prefs.floatingSamsungStyle))
                if (extension > 0) compact.add(afterFront, pillSpaceRow("pile:rear-space", extension))
            }
            reconcile(compact)
            updateCompactReveal(front, notifications, visibleCount)
        } else {
            clearCompactReveal()
            (container as? FloatingPileRows)?.setCompactStack(null, 0)
            if (floatingLock) {
                val media = rows.firstOrNull { it.id.startsWith("mp:") || it.id.startsWith("ap:") }
                if (media != null) {
                    // Put the pill directly above the first actual notification
                    // face, not above leading section or group titles. Titles
                    // keep their existing controls and relative card order.
                    val ids = rows.map { it.id }
                    val order = FloatingCardAppearance.mediaAdjacentOrder(ids)
                    if (order != ids) {
                        val byId = rows.associateBy { it.id }
                        rows.clear()
                        rows.addAll(order.map { byId.getValue(it) })
                    }
                    val at = rows.indexOf(media)
                    val next = rows.getOrNull(at + 1)
                    if (!Prefs.floatingMediaBelow && next != null && FloatingCardAppearance.notificationFace(next.id) &&
                        next.id != "m:access") {
                        // Keep the normal card margin; add only the remainder
                        // of the requested media gap.
                        rows.add(at + 1, mediaGapRow())
                    }
                }
            }
            if (floatingLock) positionFloatingPills(rows, separateIcons)
            reconcile(rows)
        }
    }

    private fun positionFloatingPills(rows: MutableList<Row>, separateIcons: Boolean) {
        val media = rows.firstOrNull { it.id.startsWith("mp:") || it.id.startsWith("ap:") }
        if (media != null && Prefs.floatingMediaBelow) {
            rows.remove(media)
            rows.add(media)
        }
        if (separateIcons) {
            val strip = pillSpaceRow("pile:icons", dp(28), dp(6))
            if (Prefs.floatingIconsBelow) rows.add(strip) else rows.add(0, strip)
        }
    }

    private fun pillSpaceRow(id: String, height: Int, margin: Int = 0) = Row(id, {
        View(ctx).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }) { v ->
        v.layoutParams = LinearLayout.LayoutParams(-1, height).apply { topMargin = margin }
    }

    private fun mediaGapRow() = Row("pile:media-gap", {
        View(ctx).apply {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }) { v ->
        v.layoutParams = LinearLayout.LayoutParams(-1,
            FloatingCardAppearance.mediaSpacerPixels(dp(FloatingCardAppearance.OUTER_BADGE_SIZE), dp(8)))
    }

    /** A card's [Content] as last worked out: see [contentOf]. */
    private class Parsed(val e: Entry, val ranking: Ranking, val redacted: Boolean, val app: CharSequence, val content: Content)

    /** By notification key, for the notifications last rendered. */
    private val parsed = HashMap<String, Parsed>()

    /**
     * [Content.of], kept until what it's made from changes: a repost (a new [Entry]), a ranking
     * update (the conversation's shortcut names it), the app's name loading, or redaction. Every
     * render would otherwise read every card's extras again.
     */
    private fun contentOf(e: Entry, redacted: Boolean): Content {
        val app = Apps.label(ctx, e.pkg)
        parsed[e.key]?.let { p ->
            if (p.e === e && p.ranking === e.ranking && p.redacted == redacted && p.app == app) return p.content
        }
        return Content.of(ctx, e, redacted).also { parsed[e.key] = Parsed(e, e.ranking, redacted, app, it) }
    }

    /** A conversation's title can come from its shortcut, which the ranking carries rather than the notification. */
    private fun conversationName(e: Entry): Any? = if (android.os.Build.VERSION.SDK_INT >= 31) {
        e.ranking.conversationShortcutInfo?.let { listOf(it.id, it.longLabel, it.shortLabel) }
    } else {
        null
    }

    private fun newStackId(key: String) = "new|$key"
    private fun priorityStackId(key: String) = "priority|$key"
    private fun applicationGrouping() = floatingLock && Prefs.floatingGroupByApp

    private fun sectionStacks(pieces: List<Piece>, section: String): List<List<Piece>> {
        val ordered = pieces.sortedByDescending { it.time }
        return when {
            applicationGrouping() -> Attention.groupByApp(ordered) { it.e.appId }
            section == "new" -> ordered.map { listOf(it) }
            else -> Attention.appStacks(ordered, time = { it.time }, app = ::stackApp)
        }
    }

    private fun appStackId(stack: List<Piece>, section: String) =
        if (applicationGrouping()) "app|by-app|$section|${stack[0].e.appId}"
        else "app|${stack[0].id}"

    /** The app a card stacks by; a conversation with several messages is already its own stack, so it stands alone. */
    private fun stackApp(p: Piece): String? = p.e.appId.takeIf { p.msgs == null || p.msgs.size == 1 }
    private fun earlierStackId(key: String) = "earlier|$key"

    /**
     * Where a card without messages of its own goes: Priority or New (true), Earlier (false) or
     * nowhere (null), split at [since] ([Attention.place]). A conversation whose content is hidden on
     * the lock screen is one card, which follows the messages swiped away in the Panel: it isn't New
     * once its New messages are gone.
     */
    private fun cardPlace(e: Entry, c: Content, hidden: Set<String>, since: Long): Boolean? {
        if (!c.redacted || hidden.isEmpty()) return Attention.above(e, since)
        val msgs = Content.incoming(e.n)
        if (msgs.isEmpty()) return Attention.above(e, since)
        val split = Attention.split(e, since, msgs, time = { it.time }, hidden = { it.id in hidden })
        return when {
            split.new.isNotEmpty() -> true
            split.earlier.isNotEmpty() -> false
            else -> null
        }
    }

    /**
     * One card or Conversation stack in Priority, New or Earlier, at the time it shows; [msgs] is null for a plain
     * notification. [whole] is true when it is everything its notification shows: false for the
     * Earlier part of a conversation that also has messages in Priority or New. [draw] adds its rows in the given style.
     */
    private class Piece(
        val time: Long, val e: Entry, val c: Content, val msgs: List<Content.Msg>?, val whole: Boolean,
        /** As the Pile's card: whether it's open, how it opens (null when there's nothing to open), and how it closes. */
        val opened: Boolean = false, val open: (() -> Unit)? = null, val close: () -> Unit = {},
        val draw: Piece.(CardView.Style) -> Unit,
    ) {
        val id get() = msgs?.singleOrNull()?.let { "${e.key}#${it.id}" } ?: e.key
        /** Hiding messages needs nothing from the app; clearing the notification needs it to be clearable. */
        val canClear get() = !whole || e.clearable

        fun show(style: CardView.Style) = draw(this, style)
    }

    /**
     * Clears what [pieces] show. A piece that is all of its notification clears the notification.
     * The Earlier part of a conversation also in New hides just its messages, so clearing Earlier
     * never takes New messages with it (ADR 0019).
     */
    private fun syncLockDismiss() = floatingLock && Prefs.floatingLockSyncDismiss

    /** Individual card/stack swipe, as opposed to clearing an entire section. */
    private fun clearSwiped(pieces: List<Piece>) {
        if (syncLockDismiss()) dismissAll(pieces.map { it.e }.distinctBy { it.key })
        else clear(pieces)
    }

    private fun clear(pieces: List<Piece>) {
        for (p in pieces) if (!p.whole) p.msgs?.forEach { source.hideMessage(p.e.key, it.id) }
        val whole = pieces.filter { it.whole }.map { it.e } +
            (if (floatingLock) emptyList() else pieces.filter { !it.whole }.map { it.e }.distinctBy { it.key }.filter(::nothingLeft))
        if (whole.isNotEmpty()) dismissAll(whole.distinctBy { it.key })
    }

    // Upstream 0.3.4: clear an empty conversation from Android in the original panel.
    // The custom floating window retains its explicit sync-dismiss preference.
    private fun hideMessage(e: Entry, messageId: String) {
        source.hideMessage(e.key, messageId)
        if (!floatingLock && nothingLeft(e)) dismissAll(listOf(e))
    }

    private fun nothingLeft(e: Entry): Boolean {
        val ids = Content.incomingIds(e.n)
        return ids.isNotEmpty() && source.hiddenMessages(e.key).containsAll(ids)
    }

    /**
     * One app's neighbouring Earlier or Priority cards, collapsed to the newest with the rest peeking out underneath,
     * or opened in place under the app's name. A reply being typed in one keeps it open.
     */
    private fun appStack(stack: List<Piece>, rows: MutableList<Row>, today: Ui.Today, style: CardView.Style = CardView.Style.RECEDED,
        section: String = "earlier") {
        val top = stack[0]
        val stackId = appStackId(stack, section)
        val entries = stack.map { it.e }
        val replyingHere = replying?.first.let { r -> r != null && stack.any { r == it.e.key || r.startsWith("${it.e.key}#") } }
        if (stackId in openStacks || replyingHere) {
            val groupStart = rows.size
            rows += stackHeader("sh:$stackId", Apps.label(ctx, top.e.pkg), stack.any { it.canClear },
                close = {
                    closeGroupWithLiveMotion(stackId) {
                        host.animateStackChange {
                            openStacks -= stackId
                            if (replyingHere) replying = null
                            render()
                            source.noticed(CardSource.Noticed.STACK_CLOSED)
                        }
                    }
                }) {
                clearExpandedGroup(stackId) { clear(stack) }
            }
            val first = rows.size
            stack.forEach { it.show(CardView.Style.FULL) }
            seedTappedGroup(stackId, rows.subList(first, rows.size))
            val groupIds = rows.subList(groupStart, rows.size).map { it.id }
            registerGroupColour(groupIds, stackId)
            if (fingerGroup == stackId) fingerGroupIds = groupIds
            if (floatingLock && !floatingCollapsed && !replyingHere) {
                openGroupRows[stackId] = groupIds
                val swipeClose: () -> Unit = {
                    host.animateStackChange {
                        openStacks -= stackId
                        render()
                        source.noticed(CardSource.Noticed.STACK_CLOSED)
                    }
                }
                registerGroupSwipe(groupIds, stackId) { closeGroupWithLiveMotion(stackId, swipeClose) }
                rows.drop(first).firstOrNull { it.id.startsWith("c:") || it.id.startsWith("m:") }?.let { row ->
                    if (topGroupIds[row.id] == stackId) topGroupClosers.putIfAbsent(row.id, {
                        closeTappedGroup(stackId, row.id, swipeClose)
                    })
                }
            }
            return
        }
        entries.forEach { shownUpTo = maxOf(shownUpTo, it.alertTime) }
        rows += Row("as:$stackId", { StackView(ctx, this, inlineLockDetails = floatingLock, expandedCardMaxHeight = expandedCardMaxHeight, allowHeightMorph = { !floatingMotionSuspended }) }) { v ->
            v as StackView
            v.bind(stack.size, compactPile = floatingLock && floatingCollapsed)
            v.card.showCount(0)
            v.card.tapOverride = openGroup@ {
                // Reveal the group, not the first notification details.
                if (floatingLock && !floatingCollapsed &&
                    host.animateTappedGroupOpen(stackId, v.card, null)) return@openGroup
                // Capture the actual old face before the host changes layout.
                val compactHeight = v.card.height.takeIf { it > 0 } ?: v.card.measuredHeight
                val compactIconTop = v.card.openingFacePositions()
                val compactShapeRadius = v.card.openingShapeRadius()
                host.animateStackChange {
                    openStacks += stackId
                    renderTappedGroup(stackId, compactHeight, compactIconTop, compactShapeRadius)
                    source.noticed(CardSource.Noticed.STACK_OPENED)
                }
            }
            v.card.swipeAllowed = { stack.any { if (syncLockDismiss()) it.e.clearable else it.canClear } }
            v.card.onSwiped = { dismissFoldedSubstack { clearSwiped(stack) } }
            // App grouping may contain a conversation with multiple messages.
            // Its newest visible message is the folded preview, not a singleton.
            val msg = appStackPreviewMessage(top.msgs)
            if (msg != null) {
                v.card.bind(top.e, top.c.forMessage(msg), style, false, -1, today, id = "$stackId#top", at = msg.time)
            } else {
                v.card.bind(top.e, top.c, style, false, -1, today, id = "$stackId#top")
            }
            if (top.e.key !in pendingDismiss) v.card.swipe.reset(v.card)
            v.layoutParams = gap(8)
        }.also {
            it.revealKeys = entries.mapTo(HashSet()) { e -> e.key }
            it.revealCount = stack.sumOf { p -> p.msgs?.size ?: 1 }
            it.revealSafe = stack.all { p -> if (syncLockDismiss()) p.e.clearable else p.canClear }
        }
    }

    /**
     * A Conversation stack of [msgs] (oldest first): one card for a single message; otherwise
     * collapsed to the latest with a count, or opened into one card per message, newest first.
     * Swiping the collapsed stack, or ×, runs [clear] when [canClear].
     */
    private fun conversation(
        stackId: String, e: Entry, c: Content, msgs: List<Content.Msg>, style: CardView.Style,
        rows: MutableList<Row>, today: Ui.Today, canClear: Boolean, clear: () -> Unit,
    ) {
        shownUpTo = maxOf(shownUpTo, e.alertTime)
        val latest = msgs.last()
        // The conversation's newest shown message answers a focus (reply handoff), even if a newer one was hidden.
        val hidden = source.hiddenMessages(e.key)
        val newest = c.messages.lastOrNull { it.incoming && it.id !in hidden }?.id
        // A reply being typed keeps its card on screen when another message turns it into a stack.
        val replyingHere = replying?.first.let { r -> r == e.key || msgs.any { r == "${e.key}#${it.id}" } }
        when {
            msgs.size == 1 -> rows += messageCard(stackId, e, c, latest, latest.id == newest, style, today)
            stackId in openStacks || replyingHere -> {
                val groupStart = rows.size
                val close: () -> Unit = {
                    host.animateStackChange {
                        openStacks -= stackId
                        if (replyingHere) replying = null
                        render()
                        source.noticed(CardSource.Noticed.STACK_CLOSED)
                    }
                }
                rows += stackHeader("sh:$stackId", c.title, canClear,
                    { closeGroupWithLiveMotion(stackId, close) }) {
                    clearExpandedGroup(stackId, clear)
                }
                val first = rows.size
                msgs.asReversed().forEach { rows += messageCard(stackId, e, c, it, it.id == newest, CardView.Style.FULL, today) }
                seedTappedGroup(stackId, rows.subList(first, rows.size))
                val groupIds = rows.subList(groupStart, rows.size).map { it.id }
                registerGroupColour(groupIds, stackId)
                if (fingerGroup == stackId) fingerGroupIds = groupIds
                if (floatingLock && !floatingCollapsed && !replyingHere) {
                    openGroupRows[stackId] = groupIds
                    registerGroupSwipe(groupIds, stackId) { closeGroupWithLiveMotion(stackId, close) }
                    rows.getOrNull(first)?.let {
                        topGroupClosers[it.id] = { closeTappedGroup(stackId, it.id, close) }
                    }
                }
            }
            else -> rows += Row("cs:$stackId", { StackView(ctx, this, inlineLockDetails = floatingLock, expandedCardMaxHeight = expandedCardMaxHeight, allowHeightMorph = { !floatingMotionSuspended }) }) { v ->
                v as StackView
                v.bind(msgs.size, compactPile = floatingLock && floatingCollapsed)
                v.card.showCount(msgs.size)
                v.card.tapOverride = openGroup@ {
                    // Opening a conversation reveals compact message cards.
                    if (floatingLock && !floatingCollapsed &&
                        host.animateTappedGroupOpen(stackId, v.card, null)) return@openGroup
                    val compactHeight = v.card.height.takeIf { it > 0 } ?: v.card.measuredHeight
                val compactIconTop = v.card.openingFacePositions()
                val compactShapeRadius = v.card.openingShapeRadius()
                    host.animateStackChange {
                        openStacks += stackId
                        renderTappedGroup(stackId, compactHeight, compactIconTop, compactShapeRadius)
                        source.noticed(CardSource.Noticed.STACK_OPENED)
                    }
                }
                v.card.swipeAllowed = { if (syncLockDismiss()) e.clearable else canClear }
                v.card.onSwiped = {
                    dismissFoldedSubstack {
                        if (syncLockDismiss()) dismissAll(listOf(e)) else clear()
                    }
                }
                v.card.bind(e, c.forMessage(latest), style, false, -1, today, id = "$stackId#top", at = latest.time)
                // The thumbnail is the latest message's photo; "+n" counts the others inside.
                if (latest.attachment != null) v.card.showMorePhotos(msgs.count { it.attachment != null } - 1)
                if (e.key !in pendingDismiss) v.card.swipe.reset(v.card)
                v.layoutParams = gap(8)
            }.also {
                it.revealKeys = setOf(e.key)
                it.revealCount = msgs.size
                it.revealSafe = if (syncLockDismiss()) e.clearable else canClear
            }
        }
    }

    /** One message's card. The conversation's latest also answers to its key (reply handoff, [focus]). */
    private fun messageCard(
        stackId: String, e: Entry, c: Content, m: Content.Msg, latest: Boolean, style: CardView.Style, today: Ui.Today,
    ): Row {
        val id = "${e.key}#${m.id}"
        val look = {
            MessageLook(e, c.redacted, m.id, m.time, style, open = !c.redacted && (id in expanded || (latest && e.key in expanded)),
                reply = replying?.takeIf { it.first == id || (latest && it.first == e.key) }?.second ?: -1,
                ago = Ui.relTime(ctx, m.time, today), name = conversationName(e), icons = Apps.generation)
                .also {
                    it.today = today
                    it.content = c
                    it.message = m
                }
        }
        // The row's id holds the notification's key and the message's, so the view keeps its message.
        val make = {
            CardView(ctx, this, inlineLockDetails = floatingLock, expandedCardMaxHeight = expandedCardMaxHeight, allowHeightMorph = { !floatingMotionSuspended }).apply {
                // Android cannot cancel one message inside a grouped notification.
                // With explicit opt-in, dismiss the whole clearable notification instead.
                swipeAllowed = { !syncLockDismiss() || e.clearable }
                onSwiped = {
                    if (syncLockDismiss()) dismissAll(listOf(e))
                    else hideMessage(e, m.id)
                }
            }
        }
        return Row.drawn("m:$stackId#${m.id}", make, look, ::drawMessage).also {
            it.revealKeys = setOf(e.key)
            it.revealCount = 1
            it.revealSafe = !syncLockDismiss() || e.clearable
        }
    }

    // --- Card callbacks ---------------------------------------------------------------

    override fun onFloatingLongPress(e: Entry) {
        if (!floatingLock || source !== CardSource.Real || !LockPolicy.allowsFloatingCards(ctx)) return
        val current = source.get(e.key) ?: return
        host.requestNotificationUnlock(current)
    }

    override fun onTap(e: Entry, c: Content) {
        // A generic tap callback must never launch from the floating lockscreen.
        // Only the explicit long-press callback above may request native unlock.
        if (floatingLock) return
        if (e.n.contentIntent == null) {
            if (!c.redacted) onToggleExpand(e, e.key)
            return
        }
        // A call screen shows over the lock screen, as from the system shade, so going back to the call needs no unlock.
        if (onLock && !floatingLock && e.kind == Kind.CALL) {
            if (source.open(host.context, e)) host.launched()
            return
        }
        host.guarded { if (source.open(host.context, e)) host.launched() }
    }

    override fun onToggleExpand(e: Entry, id: String) {
        if (floatingLock) {
            val current = source.get(e.key) ?: return
            if (!LockPolicy.allowsFloatingCards(ctx) ||
                LockPolicy.visibility(ctx, current) != LockPolicy.Vis.SHOW) return
        }

        // A latest message card can be open under the notification's key (focus); closing closes both.
        val wasOpen = expanded.remove(id) or (id.startsWith("${e.key}#") && expanded.remove(e.key))
        if (floatingLock) floatingMotion?.stop()
        if (!wasOpen) {
            if (floatingLock && !floatingMotionSuspended) {
                for (i in 0 until container.childCount)
                    (container.getChildAt(i) as? CardView)?.armIndividualTapOpen(e, id)
            }
            expanded += id
        } else {
            if (floatingLock && !floatingMotionSuspended) {
                // Only the individual toggle callback arms this close. Group
                // taps and swipes have their own existing animation paths.
                for (i in 0 until container.childCount)
                    (container.getChildAt(i) as? CardView)?.armIndividualTapClose(e, id)
            }
            if (replying?.first == id || replying?.first == e.key) replying = null
        }
        render()
    }

    override fun onAction(e: Entry, id: String, index: Int) {
        val a = e.n.actions?.getOrNull(index) ?: return
        if (floatingLock) {
            if (source !== CardSource.Real || !LockPolicy.allowsFloatingCards(ctx)) return
            val current = source.get(e.key)
            if (current == null) {
                android.widget.Toast.makeText(ctx, R.string.notification_action_gone,
                    android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            if (LockPolicy.visibility(ctx, current) != LockPolicy.Vis.SHOW) return
            val live = current.n.actions?.getOrNull(index)
            if (live == null || live.actionIntent != a.actionIntent ||
                live.title?.toString() != a.title?.toString() ||
                live.semanticAction != a.semanticAction) {
                android.widget.Toast.makeText(ctx, R.string.notification_action_changed,
                    android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            if (Act.canRunFloatingAction(ctx, current, live)) {
                // Observe the real listener removal; a delivered action is
                // not itself proof that the notification was cleared.
                rememberActionRemoval(current)
                when (CardSource.Real.dispatchAction(host.context, current, live, showFailure = false)) {
                    Act.Sent.SENT -> Unit
                    Act.Sent.OPENS -> {
                        actionRemovalRequests.forget(current.key)
                        host.launched()
                    }
                    Act.Sent.FAILED -> {
                        actionRemovalRequests.forget(current.key)
                        android.widget.Toast.makeText(ctx,
                            R.string.floating_action_unavailable, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                // The host may use native unlock for supported actions, never the shade.
                host.requestActionUnlock(current, live, index)
            }
            return
        }
        if (Act.replyInput(a) != null) {
            if (onLock && Act.needsUnlock(a)) {
                host.guarded { host.replyElsewhere(e, index) }
            } else {
                expanded += id
                replying = id to index
                render()
            }
            return
        }
        runAction(e, a)
    }

    /** On the lock screen, a button that works in the background runs without unlocking. */
    private fun runAction(e: Entry, a: android.app.Notification.Action) {
        if (onLock && !Act.needsUnlock(a)) {
            source.action(host.context, e, a)
            return
        }
        host.guarded { if (source.action(host.context, e, a)) host.launched() }
    }

    override fun onSendReply(e: Entry, id: String, index: Int, text: CharSequence) {
        val a = e.n.actions?.getOrNull(index) ?: return
        source.reply(host.context, e, a, text)
        replying = null
        expanded -= id
        expanded -= e.key
        render()
    }

    override fun onDismiss(e: Entry) {
        if (floatingLock && e.kind == Kind.RUNNING) {
            // Running work can refresh during a gesture. Resolve the current
            // notification and honor Android's clearability at release. Charging info is a
            // user-dismissed presentation only; never attempt to stop the service.
            val live = source.get(e.key)
            if (source === CardSource.Real && live != null && live.appId == e.appId &&
                live.isChargingInfo && LockPolicy.allowsFloatingCards(ctx) &&
                LockPolicy.visibility(ctx, live) == LockPolicy.Vis.SHOW &&
                NotifStore.hideFloatingCharging(live)) {
                render()
                return
            }
            if (live != null && live.kind == Kind.RUNNING && live.clearable &&
                live.appId == e.appId && LockPolicy.allowsFloatingCards(ctx) &&
                LockPolicy.visibility(ctx, live) != LockPolicy.Vis.HIDE) {
                dismissAll(listOf(live))
            } else {
                (views["c:${e.key}"] as? CardView)?.let { it.swipe.reset(it) }
                render()
            }
            return
        }
        if (e.kind != Kind.MEDIA) {
            dismissAll(listOf(e))
            return
        }
        // Recheck the current session before attempting the system dismissal:
        // playback may have resumed after the swipe began.
        if (!mediaDismiss(ctx, e)) {
            render()
            return
        }
        // The listener must confirm removal. If Android refuses to cancel the
        // notification, restore the card instead of leaving a phantom dismissal.
        pendingDismiss += e.key
        container.postDelayed({
            pendingDismiss -= e.key
            if (source.get(e.key) != null) render()
        }, 900)
    }

    /** The notification as it is now: apps repost with fresh buttons, and an old one may no longer work. */
    private fun live(e: Entry) = source.get(e.key) ?: e

    override fun onViewImages(anchor: View, e: Entry, items: List<Viewable>, start: Int) {
        if (floatingLock) { host.guarded { }; return }
        val viewer = ImageViewer.show(anchor, items, start, object : ImageViewer.Actions {
            override fun share(start: (finished: (launched: Boolean) -> Unit) -> Unit) = host.guardedUntil(start)

            override fun openInApp() = host.guarded { if (source.open(host.context, live(e))) host.launched() }
        }) ?: return
        overlays += Open(e.key, viewer)
    }

    override fun onPreview(anchor: View, e: Entry, c: Content, at: Long) {
        if (floatingLock) { host.guarded { }; return }
        // A message's Preview lasts while that message does (new ones may arrive meanwhile);
        // any other notification's, while what it shows is unchanged.
        val message = c.messages.singleOrNull()?.id
        val shown = Content.signature(e.n)
        val card = anchor as? CardView
        val stillShows: (Entry) -> Boolean =
            if (message != null) { now -> message in Content.incomingIds(now.n) }
            else { now -> Content.signature(now.n) == shown }
        val preview = CardPreview.show(anchor, e, c, at, object : CardPreview.Actions {
            override fun open() = onTap(live(e), c)

            override fun action(index: Int) {
                val now = live(e)
                val a = now.n.actions?.getOrNull(index) ?: return
                runAction(now, a)
            }

            override fun canReplyHere(index: Int) = !onLock || live(e).n.actions?.getOrNull(index)?.let(Act::needsUnlock) == false

            override fun replyElsewhere(index: Int) = host.guarded { host.replyElsewhere(live(e), index) }

            override fun sendReply(index: Int, text: CharSequence) {
                val now = live(e)
                val a = now.n.actions?.getOrNull(index) ?: return
                source.reply(host.context, now, a, text)
            }

            override fun viewImages(anchor: View, items: List<Viewable>, start: Int) = onViewImages(anchor, e, items, start)

            // Clear does what swiping the card would: a message card hides that message, a
            // collapsed stack clears what it shows.
            override fun canClear() = card?.swipeAllowed?.invoke() == true

            override fun clear() {
                card?.onSwiped?.invoke()
            }

            override fun canSnooze() = e.kind == Kind.NOTIFICATION && e.clearable

            override fun snooze(until: Long) = source.snooze(live(e), until)

            override fun levels() = if (e.kind != Kind.NOTIFICATION) null else CardPreview.Levels(
                pinned = source.pinnedUntil(e) > System.currentTimeMillis(),
                app = source.appLevel(e.appId),
                channel = source.channelLevel(e.appId, e.channelId),
                channelName = SeenChannels.name(e),
            )

            override fun setAppLevel(level: Level) = host.guarded { source.setAppLevel(e.appId, level) }

            override fun setChannelLevel(level: Level?) = host.guarded { source.setChannelLevel(e.appId, e.channelId, level) }

            override fun pin(until: Long) = host.guarded { source.pin(e, until) }

            override fun unpin() = host.guarded { source.unpin(e) }
        }) ?: return
        overlays += Open(e.key, preview, stillShows)
        source.noticed(CardSource.Noticed.PREVIEW)
    }

    private fun dismissAll(entries: List<Entry>) {
        val keys = entries.filter { it.clearable }.map { it.key }
        // Section Clear and other explicit clear buttons share this path.
        // Leave an active horizontal dismissal and its established clock alone.
        if (floatingLock && !floatingCollapsed && substackDismissTicket == null) {
            for (e in entries) if (e.clearable) {
                val swiping = displayedRemovalKeys.any { (id, members) ->
                    e.key in members && when (val row = views[id]) {
                        is CardView -> row.swipe.inMotion
                        is StackView -> row.card.swipe.inMotion
                        else -> false
                    }
                }
                if (!swiping) rememberActionRemoval(e)
            }
        }
        pendingDismiss += keys
        substackDismissTicket?.let { ticket ->
            for (e in entries) {
                // Never hide a replacement notification, a non-clearable
                // member or a notification not requested for dismissal.
                if (e.clearable && !e.isSample && source.get(e.key) === e)
                    pendingSubstackDismiss.track(e.key, e, ticket)
            }
        }
        source.dismissAll(entries)
        // If the system refused (or we lost the listener), bring the cards back.
        container.postDelayed({
            pendingDismiss -= keys.toSet()
            val remaining = keys.filter { source.get(it) != null }.toSet()
            // A refusal (or a same-key repost) may leave a cached message or
            // group look unchanged. Reconcile alone then skips the bind which
            // normally restores a completed swipe. Restore only affected,
            // still-live rows; successful removals retain the original clock.
            if (floatingLock && remaining.isNotEmpty() && container.isAttachedToWindow) {
                for ((id, members) in displayedRemovalKeys) {
                    if (members.none { it in remaining }) continue
                    val card = when (val row = views[id]) {
                        is CardView -> row
                        is StackView -> row.card
                        else -> null
                    } ?: continue
                    if (card.swipe.dismissing) card.swipe.reset(card)
                }
            }
            if (remaining.isNotEmpty()) render()
        }, 900)
    }

    // --- Rows -------------------------------------------------------------------------

    /** A section's title, with Clear when there is something to [clear]. */
    private fun header(id: String, label: String, clear: (() -> Unit)?) = Row(id, {
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(14), dp(2), dp(6))
            if (floatingLock) {
                // Compact readable label against any wallpaper, not a full-width panel.
                addView(Ui.text(ctx, 13f, 0xFF242424.toInt(), bold = true, lines = 1).apply {
                    background = Ui.rounded(0xFFE8E8E8.toInt(), dp(10).toFloat())
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                }, LinearLayout.LayoutParams(-2, -2))
                addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            } else {
                addView(Ui.text(ctx, 13f, pal.onScrimSecondary, bold = true, lines = 1).apply { Ui.shadow(this) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            addView(chip(ctx.getString(R.string.clear)))
        }
    }) { v ->
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = label.uppercase()
        v.getChildAt(v.childCount - 1).apply {
            visibility = if (clear != null) View.VISIBLE else View.GONE
            setOnClickListener { clear?.invoke() }
        }
        v.layoutParams = gap(0)
    }

    /** An open stack's title, with Show less ([close]) and × ([clear]). Tapping the title closes it too. */
    private fun stackHeader(
        id: String, title: CharSequence, clearable: Boolean, close: () -> Unit, clear: () -> Unit,
    ) = Row(id, {
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(2), dp(2))
            addView(Ui.text(ctx, 17f, pal.onScrim, bold = true, lines = 1).apply { Ui.shadow(this) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(chip(ctx.getString(R.string.show_less)))
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_close)
                imageTintList = ColorStateList.valueOf(pal.onScrim)
                background = pal.pressablePill(dp(15).toFloat())
                setPadding(dp(7), dp(7), dp(7), dp(7))
                contentDescription = ctx.getString(R.string.clear)
            }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(8) })
        }
    }) { v ->
        v as LinearLayout
        (v.getChildAt(0) as TextView).text = title
        v.setOnClickListener { close() }
        v.getChildAt(1).setOnClickListener { close() }
        v.getChildAt(2).apply {
            visibility = if (clearable) View.VISIBLE else View.GONE
            setOnClickListener { clear() }
        }
        v.layoutParams = gap(6)
    }

    private fun pill(id: String, label: String, onClick: () -> Unit) = Row(id, {
        LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            addView(chip(""))
        }
    }) { v ->
        v as LinearLayout
        (v.getChildAt(0) as TextView).apply {
            text = label
            setOnClickListener { onClick() }
        }
        v.layoutParams = gap(10)
    }

    private fun message(id: String, title: Int, body: Int, action: (() -> Unit)? = null) = Row(id, {
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(48), 0, dp(48))
            addView(Ui.text(ctx, 17f, pal.onScrim, bold = true).apply { setText(title); Ui.shadow(this) })
            addView(Ui.text(ctx, 15f, pal.onScrimSecondary).apply { setText(body); Ui.shadow(this) },
                Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            if (action != null) {
                addView(chip(ctx.getString(R.string.open_setup)).apply { setOnClickListener { action() } },
                    Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
            }
        }
    }) { v -> v.layoutParams = gap(0) }

    private fun chip(label: String) = Ui.text(ctx, 13f, if (floatingLock) 0xFF242424.toInt() else pal.onScrim, bold = true, lines = 1).apply {
        text = label
        gravity = Gravity.CENTER
        background = if (floatingLock) Ui.pressable(0xFFE8E8E8.toInt(), dp(15).toFloat(), 0x22000000)
            else pal.pressablePill(dp(15).toFloat())
        setPadding(dp(12), dp(7), dp(12), dp(7))
    }

    private fun gap(top: Int) = Ui.lp().apply { topMargin = dp(top) }

    private fun dp(v: Int) = ctx.dp(v)

    /** Rows still to be placed by [place], on a later frame. */
    private var resume: Runnable? = null

    /**
     * Goes up each time rows are placed, so the lock-screen view's Pile works out which rows it
     * folds only when they may have changed, not on every frame.
     */
    var placed = 0
        private set

    // All removed rows become empty gaps in one transaction. One animator
    // contracts them together; never draw a snapshot of removed content.
    private data class RemovalSurface(val colour: Int, val radius: Float,
        val left: Int, val right: Int, val topMargin: Int, val bottomMargin: Int)
    private class RemovalGap(val id: String, var before: String?, var height: Int,
        val surface: RemovalSurface? = null, val action: Boolean = false) {
        val initialHeight = height
    }
    private fun removalSurface(row: View): RemovalSurface? {
        val card = when (row) {
            is CardView -> row
            is StackView -> row.card
            else -> return null
        }
        if (card.pileRadius <= 0f || row.width <= 0 || row.height <= 0) return null
        val lp = row.layoutParams as? ViewGroup.MarginLayoutParams
        val inset = if (row === card) 0 else card.left
        val bottom = if (row === card) 0 else (row.height - card.bottom).coerceAtLeast(0)
        val top = if (row === card) 0 else card.top
        return RemovalSurface(card.removalSurfaceColour, card.pileRadius,
            (lp?.leftMargin ?: 0) + inset, (lp?.rightMargin ?: 0) +
                (row.width - inset - card.width).coerceAtLeast(0),
            (lp?.topMargin ?: 0) + top, (lp?.bottomMargin ?: 0) + bottom)
    }
    private val removalGaps = LinkedHashMap<String, RemovalGap>()
    private var gapSerial = 0
    private var removalAnimator: ValueAnimator? = null
    private var animatedGapIds: Set<String> = emptySet()
    private var removalEpoch = 0
    private var finishObserver: android.view.ViewTreeObserver? = null
    private var finishListener: android.view.ViewTreeObserver.OnPreDrawListener? = null

    private fun clearRemovalFinish() {
        val listener = finishListener
        if (listener != null) finishObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        finishObserver = null
        finishListener = null
    }

    private fun clearRemovalGaps() {
        removalEpoch++
        clearRemovalFinish()
        val old = removalAnimator
        removalAnimator = null
        animatedGapIds = emptySet()
        removalGaps.clear()
        old?.cancel()
        (container as? FloatingPileRows)?.cancelRemovalReflow()
    }

    private fun gapRow(g: RemovalGap) = Row(g.id, {
        val surface = g.surface
        val spacer = if (surface == null) View(ctx) else object : View(ctx) {
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: android.graphics.Canvas) {
                val fraction = FloatingActionRemovalRequests.surfaceFraction(height, g.initialHeight)
                val l = surface.left.toFloat()
                val r = width - surface.right.toFloat()
                val t = surface.topMargin.toFloat() * fraction
                val b = height - surface.bottomMargin.toFloat() * fraction
                if (fraction <= 0f || r <= l || b <= t) return
                paint.color = surface.colour
                paint.alpha = ((surface.colour ushr 24) * fraction).toInt()
                val radius = minOf(surface.radius, (b - t) / 2f, (r - l) / 2f)
                canvas.drawRoundRect(l, t, r, b, radius, radius, paint)
            }
        }
        spacer.apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            isClickable = false
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(-1, g.height)
        }
    }) { v ->
        if (v.layoutParams.height != g.height)
            v.layoutParams = LinearLayout.LayoutParams(-1, g.height)
        if (g.surface != null) v.invalidate()
    }

    private fun animateRemovalGaps() {
        if (removalGaps.isEmpty() || !container.isAttachedToWindow) return
        val ids = removalGaps.keys.toSet()
        if (animatedGapIds == ids) return
        val epoch = ++removalEpoch
        clearRemovalFinish()
        val old = removalAnimator
        removalAnimator = null
        old?.cancel()
        animatedGapIds = ids
        val starts = removalGaps.values.associateWith { it.height }
        val animator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = Motion.ms(200L)
            interpolator = DecelerateInterpolator(1.6f)
        }
        removalAnimator = animator
        animator.addUpdateListener {
            if (removalAnimator === animator) {
                val remaining = it.animatedValue as Float
                for ((gap, startHeight) in starts) {
                    val h = (startHeight * remaining + .5f).toInt()
                    if (h != gap.height) {
                        gap.height = h
                        views[gap.id]?.let { v ->
                            v.layoutParams = v.layoutParams.apply { height = h }
                            if (gap.surface != null) v.invalidate()
                        }
                    }
                }
            }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (removalAnimator !== animator) return
                removalAnimator = null
                // Wait until an actual zero-height layout has been prepared.
                // postOnAnimation alone can run before layout on the next frame.
                val listener = android.view.ViewTreeObserver.OnPreDrawListener {
                    val valid = epoch == removalEpoch && container.isAttachedToWindow
                    if (!valid) {
                        clearRemovalFinish()
                    } else if (ids.all { (views[it]?.height ?: 0) == 0 }) {
                        clearRemovalFinish()
                        container.postOnAnimation {
                            if (epoch == removalEpoch && container.isAttachedToWindow) {
                                // Remove only the empty spacers. Do not render the
                                // notifications again just to clean up zero-height rows.
                                for (id in ids) {
                                    views.remove(id)?.let { if (it.parent === container) container.removeView(it) }
                                    bound.remove(id)
                                    displayedRemovalKeys.remove(id)
                                    removalGaps.remove(id)
                                }
                                animatedGapIds = emptySet()
                                placed++
                                (container as? FloatingPileRows)?.endRemovalReflow(settle = true)
                                if (container.childCount == 0) {
                                    container.visibility = View.INVISIBLE
                                    host.floatingRemovalFinished(container)
                                }
                            }
                        }
                    } else {
                        container.postInvalidateOnAnimation()
                    }
                    true
                }
                finishListener = listener
                finishObserver = container.viewTreeObserver.also { it.addOnPreDrawListener(listener) }
                container.requestLayout()
                container.invalidate()
            }
        })
        animator.start()
    }

    private fun rowExtent(view: View, measured: Boolean = false): Int {
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams
        return ((if (measured) view.measuredHeight else view.height) +
            (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)).coerceAtLeast(0)
    }

    // New group IDs are bound from the real, policy-filtered rows. Measure
    // only the replacement views; retain no old notifications or snapshots.
    private fun replacementExtent(row: Row): Int {
        val v = views[row.id] ?: row.make().also { view ->
            view.tag = row.id
            views[row.id] = view
            val look = row.look?.invoke()
            row.draw(view, look)
            bound[row.id] = look
        }
        val lp = v.layoutParams ?: LinearLayout.LayoutParams(-1, -2)
        val margins = lp as? ViewGroup.MarginLayoutParams
        val width = ViewGroup.getChildMeasureSpec(
            View.MeasureSpec.makeMeasureSpec(container.width, View.MeasureSpec.EXACTLY),
            container.paddingLeft + container.paddingRight +
                (margins?.leftMargin ?: 0) + (margins?.rightMargin ?: 0), lp.width)
        val height = ViewGroup.getChildMeasureSpec(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), 0, lp.height)
        v.measure(width, height)
        return rowExtent(v, measured = true)
    }

    private fun withRemovalGaps(rows: List<Row>, actionRows: Set<String>): List<Row> {
        if (!floatingLock || floatingCollapsed || floatingMotionSuspended ||
            !container.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled() ||
            (rows.isEmpty() && actionRows.isEmpty() && removalGaps.values.none { it.action })) {
            clearRemovalGaps()
            return rows
        }
        val old = (0 until container.childCount).map { container.getChildAt(it) }
        val oldIds = old.mapNotNull { it.tag as? String }.filterNot { it.startsWith("removal-gap:") }
        val wanted = rows.map { it.id }.toHashSet()
        val now = SystemClock.uptimeMillis()
        val released = releasedSwipeRows.confirmed(now) { it !in wanted }
        val clearedGroup = groupClearRows.confirmed(now) { it !in wanted }
        val groupClearActive = now <= groupClearUntil && groupClearUntil > 0L
        fun nextSurvivor(index: Int): String? {
            for (i in index + 1 until old.size) {
                val id = old[i].tag as? String
                if (id != null && id in wanted) return id
            }
            return null
        }
        fun isSwiped(v: View): Boolean = when (v) {
            is CardView -> v.swipe.dismissing
            is StackView -> v.card.swipe.dismissing
            else -> false
        }
        val lastSwiped = old.indexOfLast { v ->
            val id = v.tag as? String
            id != null && id !in wanted &&
                (isSwiped(v) || id in released || id in actionRows || id in clearedGroup)
        }
        val swipeRemoval = lastSwiped >= 0
        val pile = container as? FloatingPileRows
        val continuingRemoval = swipeRemoval || removalGaps.isNotEmpty()
        val blocks = FloatingRemovalRegroup.replacementBlocks(oldIds, rows.map { it.id })
        fun reconcileWithoutRemovalAnimation(): List<Row> {
            // Never leave a separate row-translation clock competing with
            // the bottom-anchor pins. If the real row topology cannot be
            // reconciled with the existing gap, prefer a correct layout.
            clearRemovalGaps()
            floatingMotion?.stop()
            return rows
        }
        if (blocks == null) return reconcileWithoutRemovalAnimation()
        // Multi-member X clears can produce a short-lived replacement
        // group. Do not premeasure or credit those intermediate rows.
        if (blocks.isNotEmpty() && !FloatingRemovalRegroup.allowsReplacementCredit(continuingRemoval, groupClearActive))
            return reconcileWithoutRemovalAnimation()
        for ((i, v) in old.withIndex()) {
            val id = v.tag as? String ?: continue
            val existing = removalGaps[id]
            if (existing != null) {
                existing.before = nextSurvivor(i)
                continue
            }
            if (id in wanted || id.startsWith("removal-gap:")) continue
            // Include headings removed with the swiped card, so no second jump.
            if (!swipeRemoval || v.height <= 0) continue
            val h = rowExtent(v)
            if (h == 0) continue
            val gapId = "removal-gap:${++gapSerial}"
            val action = id in actionRows && !isSwiped(v) && id !in released
            removalGaps[gapId] = RemovalGap(gapId, nextSurvivor(i), h,
                if (action) removalSurface(v) else null, action)
        }
        // A newly regrouped row may occupy part of the removed group's
        // old slot. Credit that extent before the first actual layout.
        // The ordinary bottom-anchored gap clock now animates net shrink.
        if (blocks.isNotEmpty()) {
            val byId = rows.associateBy { it.id }
            for ((anchor, replacements) in blocks) {
                val gaps = removalGaps.values.filter { it.before == anchor }
                if (gaps.isEmpty() || container.width <= 0) return reconcileWithoutRemovalAnimation()
                val credit = replacements.sumOf { replacementExtent(byId.getValue(it)) }
                if (credit > gaps.sumOf { it.height }) return reconcileWithoutRemovalAnimation()
                val heights = FloatingRemovalRegroup.remainingGap(gaps.map { it.height }, credit)
                for ((gap, height) in gaps.zip(heights)) gap.height = height
                // Start from the credited heights even if gap IDs survived.
                animatedGapIds = emptySet()
            }
        }
        // Capture the live positions of surviving lower rows before placing
        // new rows or moving a gap. Existing horizontal exit remains unchanged.
        if (swipeRemoval && removalGaps.isNotEmpty()) {
            val lower = old.drop(lastSwiped + 1).filter { v ->
                (v.tag as? String) in wanted
            }
            pile?.beginRemovalReflow(lower, groupClear = clearedGroup.isNotEmpty())
        }
        if (removalGaps.isEmpty()) {
            // Ordinary same-order refreshes (notably Running progress) are
            // not a cancellation of the final window-position handoff.
            (container as? FloatingPileRows)?.let {
                if (it.removalReflowHeld) it.endRemovalReflow(settle = true)
            }
            return rows
        }
        val result = ArrayList<Row>(rows.size + removalGaps.size)
        for (row in rows) {
            removalGaps.values.filter { it.before == row.id }.forEach { result += gapRow(it) }
            result += row
        }
        removalGaps.values.filter { it.before == null }.forEach { result += gapRow(it) }
        return result
    }

    /** Keyed diff: reuse views by id, insert/move/remove only what changed. */
    private var mediaBadgePillId: String? = null

    private fun reconcile(rows: List<Row>) {
        mediaBadgePillId = if (floatingLock)
            FloatingCardAppearance.mediaBadgePill(rows.map { it.id }) else null
        resume?.let(container::removeCallbacks)
        resume = null
        val actionRows = confirmedActionRows()
        // Preserve the approved immediate empty-swipe teardown. A confirmed
        // action may instead finish its content-free surface animation.
        if (floatingLock && rows.isEmpty() && actionRows.isEmpty() &&
            removalGaps.values.none { it.action }) {
            container.visibility = View.INVISIBLE
            clearRemovalGaps()
            applyRows(emptyList(), emptySet())
            return
        }
        val actual = withRemovalGaps(rows, actionRows)
        applyRows(actual, actual.mapTo(HashSet()) { it.id })
        if (floatingLock && container.visibility == View.INVISIBLE) container.visibility = View.VISIBLE
        animateRemovalGaps()
    }

    private fun applyRows(rows: List<Row>, wanted: Set<String>) {
        for (i in container.childCount - 1 downTo 0) {
            val v = container.getChildAt(i)
            val id = v.tag as? String
            if (id !in wanted) {
                container.removeViewAt(i)
                views.remove(id)
                bound.remove(id)
                displayedRemovalKeys.remove(id)
            }
        }
        // A whole list arriving at once doesn't animate in card by card.
        if (views.isEmpty()) container.layoutTransition = null
        place(rows, 0)
    }

    /**
     * Places [rows] from [from] on. A phone with a hundred cards in Earlier would hold the list
     * back for most of a second if they were all made, or even all updated, at once. So once a
     * screenful is up, the rest are made and updated a few per frame; until then, cards further
     * down keep what they showed before.
     */
    private fun place(rows: List<Row>, from: Int) {
        placed++
        val start = SystemClock.uptimeMillis()
        for (i in from until rows.size) {
            val r = rows[i]
            if (floatingLock) displayedRemovalKeys[r.id] = r.revealKeys
            var v = views[r.id]
            if (!atomicInnerClose && removalGaps.isEmpty() &&
                (container as? FloatingPileRows)?.atomicRemovalPending != true &&
                i >= FIRST_SCREEN_ROWS && i > from && SystemClock.uptimeMillis() - start >= FRAME_BUDGET_MS) {
                resume = Runnable {
                    resume = null
                    place(rows, i)
                }.also(container::postOnAnimation)
                return
            }
            if (v == null) v = r.make().also { it.tag = r.id; views[r.id] = it }
            val look = r.look?.invoke()
            if (look == null || bound[r.id] != look) {
                r.draw(v, look)
                bound[r.id] = look
            }
            // The badge stays at its original 22dp slot and the card
            // retains its original 8dp margin. Only the right-aligned pill
            // moves down into the otherwise empty right side of that slot.
            // A layout margin (not a visual translation) keeps touch geometry
            // and the shared stack animation aligned with the pill.
            if (floatingLock && (v is MediaPlayerView || v is FloatingActionPills)) {
                val lp = v.layoutParams as? LinearLayout.LayoutParams
                val bottom = if (r.id == mediaBadgePillId)
                    FloatingCardAppearance.mediaBadgeBottomMargin(
                        dp(FloatingCardAppearance.OUTER_BADGE_SIZE),
                        dp(FloatingCardAppearance.OUTER_BADGE_SIZE + FloatingCardAppearance.OUTER_BADGE_GAP),
                        dp(8))
                else 0
                if (lp != null && lp.bottomMargin != bottom) {
                    lp.bottomMargin = bottom
                    v.layoutParams = lp
                }
            }
            // Group membership can change even when a card's content look is identical.
            val gestureCard = when (v) {
                is CardView -> v
                is StackView -> v.card
                else -> null
            }
            gestureCard?.let {
                // Keep original tap behavior, including nested stack opening.
                it.groupCloseOverride = if (v is CardView) topGroupClosers[r.id] else null
                it.groupSwipeCloseOverride = swipeGroupClosers[r.id]
                it.groupCloseId = topGroupIds[r.id]
                val group = if (!floatingLock || floatingCollapsed) null
                    else if (r.id.startsWith("as:") || r.id.startsWith("cs:")) r.id.substring(3)
                    else colourGroupIds[r.id]
                it.applyGroupColourSlot(group?.let { colourSlots[it] })
            }
            if (container.getChildAt(i) !== v) {
                if (v.parent === container) {
                    container.removeView(v)
                    container.endViewTransition(v)
                }
                container.addView(v, i)
            }
            if (r.tappedRevealHeight > 0) {
                val initial = r.tappedRevealHeight
                r.tappedRevealHeight = 0
                (v as? CardView)?.beginTappedReveal(initial, r.tappedRevealIconTop, r.tappedRevealShapeRadius)
                r.tappedRevealIconTop = null
                r.tappedRevealShapeRadius = null
            }
        }
        if (animates) container.layoutTransition = transition
    }

    /**
     * Everything a notification's card shows. [e] compares as the same object, and ranking
     * updates change it in place, so anything a card shows from the ranking has to be in the
     * look too, as the conversation's [name] is. [ago] is the time as shown; [today] only feeds
     * it, so it stays out of equality. [content] is what [e] and [redacted] give, so it stays out too.
     */
    private data class CardLook(
        val e: Entry, val style: CardView.Style, val open: Boolean, val reply: Int, val newSince: Long,
        val redacted: Boolean, val dismissing: Boolean, val ago: String, val name: Any?, val icons: Int,
        val localChargingDismiss: Boolean = false,
    ) {
        lateinit var today: Ui.Today
        lateinit var content: Content
    }

    /**
     * Everything a message's card shows: as [CardLook], for message [msg] at [at]. [content] and
     * [message] are what the entry, [redacted] and [msg] give, built once for the whole
     * conversation; like [today], they stay out of equality.
     */
    private data class MessageLook(
        val e: Entry, val redacted: Boolean, val msg: String, val at: Long, val style: CardView.Style,
        val open: Boolean, val reply: Int, val ago: String, val name: Any?, val icons: Int,
    ) {
        lateinit var today: Ui.Today
        lateinit var content: Content
        lateinit var message: Content.Msg
    }

    private companion object {
        /** Rows made at once, whatever they cost: enough to fill the screen. */
        const val FIRST_SCREEN_ROWS = 12
        /** Time spent making rows per frame after that. */
        const val FRAME_BUDGET_MS = 8L

        fun drawCard(v: View, l: CardLook) {
            v as CardView
            v.allowLocalChargingDismiss = l.localChargingDismiss
            v.bind(l.e, l.content, l.style, l.open, l.reply, l.today, l.newSince)
            // Do not interrupt the Running card's exit animation when progress
            // posts another update before onDismiss has run.
            if (!l.dismissing && !(v.swipe.floatingMotion && l.e.kind == Kind.RUNNING && v.swipe.dismissing))
                v.swipe.reset(v)
            v.layoutParams = cardGap(v)
        }

        fun drawMessage(v: View, l: MessageLook) {
            v as CardView
            v.showCount(0)
            v.bind(l.e, l.content.forMessage(l.message), l.style, l.open, l.reply, l.today, id = "${l.e.key}#${l.msg}", at = l.at)
            v.swipe.reset(v)
            v.layoutParams = cardGap(v)
        }

        fun cardGap(v: View) = Ui.lp().apply { topMargin = v.dp(8) }
    }
}

/** Ignore media, section labels and Running when deciding whether the
 * ordinary notification pile consists of one collapsed group. */
internal object FloatingGroupDisclosure {
    fun swipeMembers(ids: List<String>): List<String> =
        ids.filter { FloatingCardAppearance.notificationFace(it) && it != "m:access" }

    fun soleGroup(ids: List<String>): String? {
        val cards = ids.filter { it.startsWith("c:") || it.startsWith("m:") ||
            it.startsWith("as:") || it.startsWith("cs:") }
        val only = cards.singleOrNull() ?: return null
        return if (only.startsWith("as:") || only.startsWith("cs:")) only.substring(3) else null
    }
}

/** Conversation pieces are ordered oldest first, as in conversation(). */
internal fun <T> appStackPreviewMessage(messages: List<T>?): T? = messages?.lastOrNull()
