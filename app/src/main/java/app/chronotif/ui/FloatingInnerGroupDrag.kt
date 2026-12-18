// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Finger-driven disclosure of a single live inner group. The actual group rows
 * are reconciled once on claim. Every MOVE subsequently changes only their
 * drawing transforms, never the notification window's measured height.
 */
internal class FloatingInnerGroupDrag(
    private val viewport: ScrollView,
    private val open: (String, Boolean, String?) -> Boolean,
    private val groupRows: (String) -> List<View>,
    private val finish: (String, Boolean) -> Unit
) {
    private data class Original(val top: Float, val height: Int, val alpha: Float, val z: Float)
    private data class MotionRow(val baselineAlpha: Float, val baselineZ: Float)
    private class Drag(val id: String, val anchor: Float, val old: Map<View, Original>,
        val closing: Boolean, val viewportTop: Float, val openingIconTop: CardView.FacePositions?, val openingShapeRadius: Float?,
        val openingHeight: Int, val commitAllowed: () -> Boolean) {
        var openingFace: CardView? = null
        var tapOpeningPending = false
        val touched = LinkedHashMap<View, MotionRow>()
        // Only live cards in this closing group can own a height preview.
        // Capture once, after measuring the original full group geometry.
        val closingFaces = LinkedHashSet<CardView>()
        var distance = 0f
        var fraction = 0f
        var extent = 0f
        var closeShrink = 0f
        var closeLead = 0f
        var closedFaceHeight = 0
        var settling = false
        var animator: ValueAnimator? = null
        var drawn = false
        var commit = false
    }
    private var drag: Drag? = null
    private var observer: ViewTreeObserver? = null
    private val location = IntArray(2)
    val active get() = drag != null
    val settling get() = drag?.settling == true
    val distance get() = drag?.distance ?: 0f

    private fun top(view: View): Float {
        view.getLocationOnScreen(location)
        return location[1].toFloat()
    }

    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val d = drag
        if (d != null) {
            val group = groupRows(d.id)
            if (group.isEmpty()) {
                // Content may disappear or change privacy while the gesture
                // is active. Never retain a stale notification snapshot.
                complete(d, false)
            } else {
                apply(d, group)
                d.drawn = true
                if (d.tapOpeningPending) {
                    d.tapOpeningPending = false
                    release(true)
                }
            }
        }
        true
    }

    fun start(id: String, anchor: CardView, closing: Boolean = false, detailId: String? = null,
        commitAllowed: () -> Boolean = { true }): Boolean {
        if (!commitAllowed() || active || !viewport.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) return false
        val rows = viewport.getChildAt(0) as? FloatingPileRows ?: return false
        val old = (0 until rows.childCount).map { rows.getChildAt(it) }
            .filter { it.isShown && it.height > 0 }
            .associateWith { Original(top(it), it.height, it.alpha, it.translationZ) }
        val d = Drag(id, top(anchor), old, closing, top(viewport) + viewport.paddingTop,
            if (closing) null else anchor.openingFacePositions(),
            if (closing) null else anchor.openingShapeRadius(), anchor.height, commitAllowed)
        drag = d
        observer = viewport.viewTreeObserver.also { it.addOnPreDrawListener(preDraw) }
        if (!open(id, closing, detailId)) {
            detach()
            return false
        }
        viewport.invalidate()
        return true
    }

    fun update(distance: Float) {
        val d = drag ?: return
        if (d.settling) return
        d.distance = distance.coerceAtLeast(0f)
        viewport.invalidate()
    }

    private fun apply(d: Drag, group: List<View>) {
        val rows = viewport.getChildAt(0) as? FloatingPileRows ?: return
        val front = group.firstOrNull { it is CardView || it is StackView }
        val groupSet = group.toHashSet()
        val positions = (0 until rows.childCount).map { rows.getChildAt(it) }
        // Capture the natural positions with the previous transform removed.
        // Use the largest visible travel as the finger distance needed for
        // complete disclosure, bounded for very long groups.
        if (!d.drawn) {
            val travel = group.filter { it.height > 0 }.maxOfOrNull {
                abs(top(it) - it.translationY - d.anchor)
            } ?: 0f
            d.extent = travel.coerceIn(viewport.dp(72).toFloat(), viewport.dp(220).toFloat())
            if (d.closing && front != null) {
                val header = group.firstOrNull { it.tag == "sh:${d.id}" }
                fun extent(v: View): Int {
                    val lp = v.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                    return v.height + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
                }
                val count = group.count { it is CardView || it is StackView }
                val collapsed = when (front) {
                    is CardView -> front.measureCollapsedGroupHeight(count)
                    is StackView -> front.card.measureCollapsedGroupHeight(count)
                    else -> front.height
                }
                // All live group row heights (including their actual margins),
                // less the measured folded face and its normal row margin.
                d.closeShrink = FloatingInnerGroupTiming.closeShrink(
                    group.sumOf { extent(it) }.toFloat(),
                    (collapsed + viewport.dp(8)).toFloat())
                d.closedFaceHeight = collapsed
                d.closeLead = header?.let { extent(it).toFloat() } ?: 0f
                d.extent = d.closeShrink.coerceAtLeast(1f)
                // Reuse R25R's live face morph. Compact members are a no-op.
                // Do not subtract this visual shrink from closeShrink again:
                // the full original row heights already include it.
                for (card in group.filterIsInstance<CardView>()) {
                    card.prepareMainFoldHeight()
                    d.closingFaces.add(card)
                }
            }
        }
        if (!d.settling) d.fraction = FloatingInnerGroupTiming.progress(d.distance, d.extent)
        if (d.closing) {
            applyClosing(d, group, front)
            return
        }
        val p = d.fraction.coerceIn(0f, 1f)
        val iconFace = when (front) {
            is CardView -> front
            is StackView -> front.card
            else -> null
        }
        if (d.openingFace !== iconFace) {
            d.openingFace?.clearGroupOpeningHeight()
            d.openingFace?.clearStackOpeningIcon()
            d.openingFace?.clearStackOpeningShape()
            d.openingFace = iconFace
        }
        if (front is CardView) front.applyGroupOpeningHeight(d.openingHeight, p)
        iconFace?.applyStackOpeningIcon(d.openingIconTop, p)
        iconFace?.applyStackOpeningShape(d.openingShapeRadius, p)
        var member = 0
        for (child in positions) {
            // The media capsule/window must not be translated or faded by
            // group gestures. Its playback and independent geometry stay live.
            if (child is MediaPlayerView || !child.isShown || child.height <= 0) continue
            val prior = d.old[child]
            val isMember = child in groupSet
            if (!isMember && prior == null) continue
            val natural = top(child) - child.translationY
            val face = child === front
            val header = isMember && child.tag == "sh:${d.id}"
            val start = when {
                isMember && header -> d.anchor - child.height
                isMember -> d.anchor + viewport.dp((member++).coerceAtMost(2) * 2)
                else -> prior!!.top
            }
            val state = d.touched.getOrPut(child) {
                MotionRow(prior?.alpha ?: child.alpha, prior?.z ?: child.translationZ)
            }
            val offset = (start - natural).coerceIn(-viewport.height.toFloat(), viewport.height.toFloat())
            child.translationY = offset * (1f - p)
            child.alpha = if (isMember && !face) state.baselineAlpha * p else state.baselineAlpha
            child.translationZ = if (face && p < .99f) state.baselineZ + viewport.dp(2) else state.baselineZ
        }
    }

    /** Upward collapse uses a single progress clock: the secondary cards
     * converge on the folded face, and lower live rows rise simultaneously.
     * No repeated layout or notification snapshots during MOVE. */
    private fun applyClosing(d: Drag, group: List<View>, front: View?) {
        val face = front ?: return
        val rows = viewport.getChildAt(0) as? FloatingPileRows ?: return
        val p = d.fraction.coerceIn(0f, 1f)
        val groupSet = group.toHashSet()
        // The expanded body, button opacity and existing row convergence
        // share exactly this progress, including reverse drags and settling.
        for (card in d.closingFaces) {
            if (card in groupSet && card.parent === rows && card.isShown)
                card.applyMainFoldHeight(p)
            else card.clearMainFoldHeight()
        }
        val last = group.maxOfOrNull { rows.indexOfChild(it) } ?: return
        val header = group.firstOrNull { it.tag == "sh:${d.id}" }
        val headerIndex = header?.let { rows.indexOfChild(it) } ?: -1
        val frontIndex = rows.indexOfChild(face)
        val landing = top(face) - face.translationY - d.closeLead
        // The normal wrap-content viewport will shrink or clamp its scroll
        // offset when this group closes. Incorporate that movement now so
        // the terminal frame does not strand the live cards at the top.
        val correction = rows.groupCloseBottomCorrection(d.closeShrink * p)
        val finalCorrection = rows.groupCloseBottomCorrection(d.closeShrink)
        val viewportBottom = top(viewport) + viewport.height - viewport.paddingBottom
        var member = 0
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (!child.isShown || child.height <= 0) continue
            val isMember = child in groupSet
            val below = i > last
            // If a leading group header precedes the media row, remove that
            // header's space from the pill and spacer as well, preserving gap.
            val between = headerIndex >= 0 && i > headerIndex && i < frontIndex && !isMember
            if (!isMember && !below && !between && correction == 0f && child !in d.touched) continue
            val prior = d.old[child]
            if (!isMember && prior == null) continue
            val state = d.touched.getOrPut(child) {
                MotionRow(prior?.alpha ?: child.alpha, prior?.z ?: child.translationZ)
            }
            val natural = top(child) - child.translationY
            val isFront = child === face
            val shift = when {
                below -> -d.closeShrink
                between -> -d.closeLead
                child === header -> -child.height.toFloat()
                isMember -> landing + viewport.dp((member++).coerceAtMost(2) * 2) - natural
                else -> 0f
            }
            val proposed = shift * p + correction
            // The newest group member can already be above the visible list
            // when a lower member is swiped. Do not pull that clipped card
            // down across the clock as the viewport correction increases.
            // The real folded face is reconciled at its final layout position.
            val clippedMember = isMember && prior != null && prior.top < d.viewportTop
            // Keep clipped collapsing members protected. For unrelated upper
            // rows, reveal only real survivors whose final geometry belongs
            // inside the viewport. Use the same collapse clock, with an edge
            // fade, instead of holding every upper row invisible until commit.
            val hiddenAboveGroup = prior != null && !isMember &&
                FloatingInnerGroupTiming.hiddenAboveClosingGroup(
                    i, if (headerIndex >= 0) headerIndex else frontIndex,
                    prior.top, prior.height, d.viewportTop)
            val revealUpper = hiddenAboveGroup && child !is MediaPlayerView &&
                FloatingInnerGroupTiming.upperRowWillBeVisible(
                    natural, child.height, finalCorrection, d.viewportTop, viewportBottom)
            // The newest member can start fully above the screen. The old
            // clipped-member rule faded that face to zero too, leaving a hole
            // until reconcile created the folded StackView. Reveal only this
            // live face at its predicted folded landing, without a downward
            // flight through the clock or revealing any other clipped member.
            val faceLanding = landing + finalCorrection
            val revealFace = isFront && clippedMember &&
                FloatingInnerGroupTiming.canRevealFoldedFace(faceLanding, d.closedFaceHeight,
                    d.viewportTop, viewportBottom)
            child.translationY = when {
                revealFace -> faceLanding - natural
                (clippedMember || hiddenAboveGroup && !revealUpper) && prior != null ->
                    FloatingInnerGroupTiming.clippedCloseOffset(proposed, prior.top, natural)
                else -> proposed
            }
            child.alpha = when {
                revealFace -> state.baselineAlpha * FloatingInnerGroupTiming.foldedFaceAlpha(p)
                isMember && (!isFront || clippedMember) -> state.baselineAlpha * (1f - p)
                revealUpper -> state.baselineAlpha * FloatingInnerGroupTiming.upperRowReveal(
                    natural + proposed, child.height, d.viewportTop, viewport.dp(24).toFloat(), p)
                else -> state.baselineAlpha
            }
            child.translationZ = if (isFront && (!clippedMember || revealFace) && p > .01f)
                state.baselineZ + viewport.dp(2) else state.baselineZ
        }
    }

    fun releaseTappedOpening() {
        val d = drag ?: return
        if (d.closing || d.settling) return
        // Show the compact origin on the first valid frame before starting
        // the existing release clock. No independent height or header timer.
        if (d.drawn) release(true) else {
            d.tapOpeningPending = true
            viewport.postDelayed({
                if (drag === d && d.tapOpeningPending) {
                    d.tapOpeningPending = false
                    release(true)
                }
            }, 180L)
            viewport.invalidate()
        }
    }

    fun release(requestCommit: Boolean) {
        val d = drag ?: return
        if (d.settling) return
        val commit = requestCommit && d.commitAllowed()
        d.settling = true
        d.commit = commit
        d.fraction = if (d.drawn) d.fraction else FloatingInnerGroupTiming.progress(d.distance, viewport.dp(100).toFloat())
        val target = if (commit) 1f else 0f
        if (!ValueAnimator.areAnimatorsEnabled() || !viewport.isAttachedToWindow) {
            complete(d, commit)
            return
        }
        val a = ValueAnimator.ofFloat(d.fraction, target)
        d.animator = a
        a.duration = Motion.ms((200f * abs(target - d.fraction)).toLong().coerceAtLeast(85L))
        a.interpolator = DecelerateInterpolator(1.5f)
        a.addUpdateListener {
            if (drag === d) {
                d.fraction = it.animatedValue as Float
                viewport.invalidate()
            }
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (drag === d) complete(d, commit)
            }
        })
        a.start()
    }

    private fun stopClock(d: Drag) {
        drag = null
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        observer = null
        d.animator?.cancel()
    }

    private fun restoreRows(d: Drag) {
        // Restore only after the existing atomic folded-list reconciliation.
        // Cancellation and detach also restore original live bounds and alpha.
        d.openingFace?.clearGroupOpeningHeight()
        d.openingFace?.clearStackOpeningIcon()
        d.openingFace?.clearStackOpeningShape()
        d.openingFace = null
        for (card in d.closingFaces) card.clearMainFoldHeight()
        d.closingFaces.clear()
        for ((child, state) in d.touched) {
            child.translationY = 0f
            child.alpha = state.baselineAlpha
            child.translationZ = state.baselineZ
        }
        viewport.invalidate()
    }

    private fun complete(d: Drag, requestCommit: Boolean) {
        if (drag !== d) return
        val commit = requestCommit && d.commitAllowed()
        // Keep terminal transforms on the old expanded rows until the real
        // folded rows replace them. Never restore the expanded group first.
        val pile = viewport.getChildAt(0) as? FloatingPileRows
        val oldHeight = pile?.height ?: 0
        val oldViewportHeight = viewport.height
        val oldScroll = viewport.scrollY
        val oldBottom = (top(viewport) + oldViewportHeight).toInt()
        stopClock(d)
        try {
            finish(d.id, commit)
        } finally {
            restoreRows(d)
            if (d.closing && commit && d.drawn && pile != null && pile.parent === viewport) {
                pile.retainInnerCloseViewport(oldHeight, oldViewportHeight, oldScroll,
                    oldBottom, d.closeShrink)
            }
        }
    }

    /** The owner tears down its list together with the viewport. */
    fun detach() {
        drag?.let { d ->
            stopClock(d)
            restoreRows(d)
        }
    }
}

internal object FloatingInnerGroupTiming {
    // Center 50% toggles groups; the outer 25% on each side scrolls.
    fun centerSwipe(localX: Float, width: Float): Boolean =
        width > 0f && localX / width >= 0.25f && localX / width <= 0.75f

    fun openDownDirection(dy: Float, dx: Float, slop: Float): Int =
        if (dy >= slop && dy > abs(dx) * 1.5f) 1 else 0

    // At the main collapse edge, a downward pull still belongs to the outer
    // pile. An upward pull opens the individual closed group.
    fun direction(dy: Float, dx: Float, slop: Float, mainEdge: Boolean): Int {
        if (abs(dy) < slop || abs(dy) <= abs(dx) * 1.5f) return 0
        if (dy > 0f && mainEdge) return 0
        return if (dy > 0f) 1 else -1
    }

    fun closeDirection(dy: Float, dx: Float, slop: Float): Int =
        if (dy <= -slop && -dy > abs(dx) * 1.5f) -1 else 0

    /** Account for scroll clamping, bottom gravity, and a pre-existing
     * dismissal top reserve without leaving empty space below the live rows. */
    fun closeBottomCorrection(shrink: Float, contentHeight: Int, viewportHeight: Int,
        scroll: Int, reserveExtent: Int = 0): Float {
        val removed = shrink.coerceAtLeast(0f)
        val tail = (contentHeight - viewportHeight - scroll).coerceAtLeast(0).toFloat()
        val roomAboveReserve = (contentHeight - reserveExtent.coerceAtLeast(0)).coerceAtLeast(0).toFloat()
        return (removed - minOf(tail, roomAboveReserve)).coerceIn(0f, removed)
    }

    // Only a fully off-screen row above the group needs this extra guard;
    // visible surrounding cards keep the original movement.
    fun hiddenAboveClosingGroup(index: Int, groupStart: Int, initialTop: Float,
        height: Int, viewportTop: Float): Boolean =
        index < groupStart && height > 0 && initialTop + height <= viewportTop

    // A row clipped at gesture start may move farther upward, but may not
    // descend into the visible viewport as an intermediate expanded card.
    fun clippedCloseOffset(proposed: Float, initialTop: Float, naturalTop: Float): Float =
        minOf(proposed, initialTop - naturalTop)

    // Never bring a row through the viewport only to remove it again at
    // commit. Only upper survivors intersecting the final viewport may reveal.
    fun upperRowWillBeVisible(naturalTop: Float, height: Int, finalOffset: Float,
        viewportTop: Float, viewportBottom: Float): Boolean =
        height > 0 && naturalTop + finalOffset < viewportBottom &&
            naturalTop + finalOffset + height > viewportTop

    // Fade in at the actual clipped top boundary during the same progress
    // clock. Reach the exact baseline alpha by the terminal frame.
    fun upperRowReveal(top: Float, height: Int, viewportTop: Float,
        fadeDepth: Float, progress: Float): Float {
        val visible = top + height - viewportTop
        if (visible <= 0f) return 0f
        val edgeAlpha = (visible / fadeDepth.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val terminal = ((progress - .85f) / .15f).coerceIn(0f, 1f)
        return edgeAlpha + (1f - edgeAlpha) * terminal
    }

    // Only fully visible folded landings receive an early face. The normal
    // viewport guard remains authoritative for a face landing off screen.
    fun canRevealFoldedFace(top: Float, height: Int, viewportTop: Float, viewportBottom: Float): Boolean =
        height > 0 && top >= viewportTop && top + height <= viewportBottom

    // Crossfade the folded face into its final position while the old group
    // fades out. At cancellation the preview is entirely invisible.
    fun foldedFaceAlpha(progress: Float): Float =
        ((progress - .55f) / .45f).coerceIn(0f, 1f)

    fun closeShrink(openHeight: Float, closedHeight: Float): Float =
        (openHeight - closedHeight).coerceAtLeast(0f)

    fun progress(distance: Float, extent: Float): Float =
        (distance / extent.coerceAtLeast(1f)).coerceIn(0f, 1f)

    fun keepOpen(closing: Boolean, commit: Boolean): Boolean =
        if (closing) !commit else commit

    fun closeLanding(front: Float, faceHeight: Float, groupBottom: Float, viewportBottom: Float): Float =
        (minOf(groupBottom, viewportBottom) - faceHeight).coerceAtLeast(front)

    fun commit(distance: Float, velocity: Float, threshold: Float,
        flickDistance: Float, flickVelocity: Float): Boolean =
        distance >= threshold || distance >= flickDistance && velocity >= flickVelocity
}
