// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.LinearInterpolator
import android.view.animation.DecelerateInterpolator

/**
 * Outer pile transitions keep the window visible and move only live rows. Opening
 * switches layout once, then positions the new rows before the first draw. Closing
 * uses one paced viewport contraction with live-list alignment on that same clock.
 * Inner group transitions keep the host opaque. No notification snapshots.
 */
internal class FloatingStackTransition(private val view: View,
    private val setCollapseCap: (Int?) -> Unit) {
    private var generation = 0
    private val location = IntArray(2)

    private data class CascadeRow(val view: View, val offset: Float, val delay: Float, val anchor: Boolean)
    private var pendingDraw: ViewTreeObserver.OnPreDrawListener? = null
    private var pendingObserver: ViewTreeObserver? = null
    private var cascadeAnimator: ValueAnimator? = null
    private var movingRows = emptyList<CascadeRow>()
    private var compactHeight = 0
    // Closing converges live rows, not a measured compact viewport. Keep
    // the previous height solely as a travel reference across invalidation.
    private var lastCompactHeight = 0
    private var collapseAnimator: ValueAnimator? = null
    private var compactFrontTag: Any? = null
    private var compactIconTop: CardView.FacePositions? = null
    private var compactShapeRadius: Float? = null
    private var openingIconFace: CardView? = null

    private fun moveOpeningIcon(row: View?, progress: Float) {
        val face = row?.let(::cardFace) as? CardView
        if (openingIconFace !== face) {
            openingIconFace?.clearStackOpeningIcon()
            openingIconFace?.clearStackOpeningShape()
            openingIconFace = face
        }
        face?.applyStackOpeningIcon(compactIconTop, progress)
        face?.applyStackOpeningShape(compactShapeRadius, progress)
    }

    private fun clearOpeningIcon() {
        openingIconFace?.clearStackOpeningIcon()
        openingIconFace?.clearStackOpeningShape()
        openingIconFace = null
    }
    private var compactFrontBottomInset = 0
    private var compactFrontLowerGap = 0
    private var closingRows: ViewGroup? = null
    private data class FoldRow(val tag: Any?, val top: Float, val alpha: Float, val z: Float)
    private val foldRows = LinkedHashMap<View, FoldRow>()
    private var foldFront: View? = null
    private var foldProgress = 0f
    private var foldScroll = 0
    private var compactMediaBottomInset: Float? = null
    private var compactIconsBottomInset: Float? = null
    private class Drag(val opening: Boolean, val compact: Int, val maximum: Int,
        val expandedScroll: Int, val valid: () -> Boolean,
        val change: (Boolean) -> Unit, val finished: () -> Unit) {
        var full = 0
        var distance = 0f
        var previousInput = 0f
        var progress = 0f
        var release: Boolean? = null
        var animator: ValueAnimator? = null
        var settling = false
        var requestedExpanded: Boolean? = null
    }
    private var drag: Drag? = null

    fun requestedExpanded(): Boolean? = drag?.requestedExpanded
    fun holdsClosingViewport(): Boolean = drag?.opening == false || collapseAnimator != null

    private fun rememberCompactAnchor() {
        compactHeight = view.height
        lastCompactHeight = compactHeight
        val front = frontRow(visibleRows())
        compactFrontTag = front?.tag
        compactIconTop = (front?.let(::cardFace) as? CardView)?.openingFacePositions()
        compactShapeRadius = (front?.let(::cardFace) as? CardView)?.openingShapeRadius()
        compactFrontBottomInset = front?.let {
            (screenY(view) + view.height - screenY(it)).toInt().coerceIn(0, view.height)
        } ?: 0
        compactFrontLowerGap = front?.let {
            val face = cardFace(it)
            (screenY(view) + view.height - screenY(face) - face.height).toInt().coerceIn(0, view.height)
        } ?: 0
        rememberCompactMedia()
    }

    private fun rememberCompactMedia() {
        val visible = visibleRows()
        compactMediaBottomInset = visible.firstOrNull { it is MediaPlayerView || it is FloatingActionPills }
            ?.let { screenY(view) + view.height - screenY(it) - it.height }
        compactIconsBottomInset = visible.firstOrNull { it.tag == "pile:icons" }
            ?.let { screenY(view) + view.height - screenY(it) - it.height }
    }

    // Use the real bounded viewport for both directions. Never snapshot cards or
    // run the tap cascade on top of a finger-controlled transition.
    fun beginDrag(opening: Boolean, maximum: Int, valid: () -> Boolean,
        change: (Boolean) -> Unit, finished: () -> Unit): Boolean {
        if (!view.isAttachedToWindow || !valid() || view.height <= 0) return false
        cancel()
        if (opening) rememberCompactAnchor()
        // An invalidated or equal-height compact measurement must not turn
        // a valid downward gesture into an immediate layout replacement.
        // This synthetic height is a progress denominator ONLY for closing;
        // the live viewport stays fixed and the real rows supply the target.
        val travelCompact = if (opening) compactHeight else view.height -
            FloatingCascadeTiming.closingTravel(view.height,
                compactHeight.takeIf { it > 0 } ?: lastCompactHeight, view.dp(80))
        val session = Drag(opening, travelCompact, maximum, if (opening) 0 else view.scrollY,
            valid, change, finished)
        drag = session
        if (!opening) {
            session.full = view.height
            captureFoldRows()
        } else {
            // Cap before exposing the expanded list so its first frame stays compact.
            setCollapseCap(session.compact)
            change(true)
        }
        if (drag !== session || !valid()) return false
        setCollapseCap(if (opening) session.compact else session.full)
        view.requestLayout()
        return true
    }

    fun updateDrag(distance: Float) {
        val session = drag ?: return
        if (session.settling || !session.valid()) return
        // A closing drag can overshoot its compact endpoint. Discard that
        // extra travel so reversing immediately reopens the live viewport.
        session.distance = if (session.opening) distance else
            FloatingCascadeTiming.reversibleTravel(session.distance, session.previousInput,
                distance, (session.full - session.compact).toFloat())
        session.previousInput = distance
        applyDragDistance(session)
    }

    private fun applyDragDistance(session: Drag) {
        if (drag !== session || session.full <= 0 || session.settling) return
        session.progress = FloatingCascadeTiming.dragProgress(session.distance, session.full - session.compact)
        setDragCap(session)
    }

    private fun setDragCap(session: Drag) {
        val fraction = if (session.opening) session.progress else 1f - session.progress
        if (session.opening) setCollapseCap(FloatingCascadeTiming.dragHeight(session.compact, session.full, fraction))
        else {
            setCollapseCap(session.full)
            foldProgress = session.progress
            view.invalidate()
        }
    }

    // The child is measured naturally by UnboundedHeightScrollView even while
    // the viewport is capped. Use its live measured height, not a fixed guess.
    fun alignDragRows(rows: ViewGroup, viewportHeight: Int) {
        val session = drag ?: return
        if (!session.valid()) return
        if (!session.opening) { applyFoldRows(rows); return }
        if (session.full <= 0) {
            session.full = minOf(session.maximum, rows.height + view.paddingTop + view.paddingBottom)
                .coerceAtLeast(session.compact)
            // Request the new cap after layout, without recursively measuring.
            view.postOnAnimation {
                if (drag === session && session.valid()) {
                    applyDragDistance(session)
                    session.release?.let { advance ->
                        session.release = null
                        endDrag(advance)
                    }
                }
            }
        }
        val front = (0 until rows.childCount).map { rows.getChildAt(it) }
            .firstOrNull { FloatingRunningSection.anchorMatches(compactFrontTag, it.tag) &&
                it.visibility == View.VISIBLE }
            ?: frontRow((0 until rows.childCount).map { rows.getChildAt(it) }
                .filter { it.visibility == View.VISIBLE && (it is CardView || it is StackView || FloatingRunningSection.isSectionRow(it.tag)) })
            ?: return
        val targetScroll = rows.top + front.top + compactFrontBottomInset - session.compact
        val desired = FloatingCascadeTiming.closingAnchorOffset(session.full,
            session.compact, viewportHeight, session.expandedScroll, targetScroll)
        val scroll = desired.toInt().coerceIn(0, (rows.bottom - viewportHeight).coerceAtLeast(0))
        view.scrollTo(0, scroll)
        if (closingRows !== rows) {
            closingRows?.translationY = 0f
            closingRows = rows
        }
        rows.translationY = view.scrollY - desired
        moveOpeningIcon(front, session.progress)
    }

    fun endDrag(advance: Boolean) {
        val session = drag ?: return
        if (session.settling) return
        if (!session.valid()) { cancel(); return }
        session.requestedExpanded = if (session.opening) advance else !advance
        if (session.full <= 0) {
            session.release = advance
            // A quick release can precede the first expanded measurement.
            // Never leave the pile frozen waiting indefinitely for a layout.
            view.postDelayed({
                if (drag === session && session.release != null && !session.settling) {
                    val goal = session.release == true
                    session.release = null
                    drag = null
                    clearClosingAlignment()
                    if (session.valid()) {
                        session.change(if (session.opening) goal else !goal)
                        setCollapseCap(null)
                        if (session.valid()) session.finished()
                    } else setCollapseCap(null)
                }
            }, 180L)
            return
        }
        applyDragDistance(session)
        val goal = if (advance) 1f else 0f
        val finalExpanded = if (session.opening) advance else !advance
        session.settling = true
        fun complete() {
            if (drag !== session) return
            drag = null
            clearClosingAlignment()
            if (session.valid()) {
                session.change(finalExpanded)
                setCollapseCap(null)
                if (session.valid()) session.finished()
            } else setCollapseCap(null)
        }
        fun finishAtEndpoint() {
            if (drag !== session) return
            session.progress = goal
            setDragCap(session)
            if (!finalExpanded) {
                // The preview is still a visible live face at the endpoint.
                // Swap it for the actual compact rows in this same UI turn.
                complete()
            } else beforeDraw {
                if (drag === session) view.postOnAnimation { complete() }
            }
            view.requestLayout()
            // Idempotent fallback if the final layout produces no pre-draw.
            view.postDelayed({ complete() }, 120L)
        }
        val remaining = kotlin.math.abs(goal - session.progress)
        if (remaining < .001f || !ValueAnimator.areAnimatorsEnabled()) {
            finishAtEndpoint()
            return
        }
        val clock = ValueAnimator.ofFloat(session.progress, goal).apply {
            duration = (Motion.ms(260L) * remaining).toLong().coerceAtLeast(80L)
            val easing = DecelerateInterpolator(1.5f)
            interpolator = android.animation.TimeInterpolator { f ->
                FloatingCascadeTiming.closingEase(f, easing.getInterpolation(f))
            }
        }
        session.animator = clock
        clock.addUpdateListener {
            if (drag === session && session.valid()) {
                session.progress = it.animatedValue as Float
                setDragCap(session)
            }
        }
        clock.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) {
                if (drag === session) finishAtEndpoint()
            }
        })
        clock.start()
    }

    private fun cardFace(row: View): View = if (row is StackView) row.card else row

    private fun captureFoldRows() {
        val rows = (view as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return
        foldScroll = view.scrollY
        foldProgress = 0f
        val visible = visibleRows()
        foldFront = visible.firstOrNull { FloatingRunningSection.anchorMatches(compactFrontTag, it.tag) }
            ?: frontRow(visible.filter { it is CardView || it is StackView || FloatingRunningSection.isSectionRow(it.tag) })
            ?: visible.firstOrNull()
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.height <= 0) continue
            foldRows[child] = FoldRow(child.tag, screenY(child), child.alpha, child.translationZ)
        }
        // Only the surviving expanded standalone face changes height. Other
        // cards, media, and group layers keep their approved convergence.
        (foldFront as? CardView)?.prepareMainFoldHeight()
    }

    // Closing is no longer a scroll or a shrinking child viewport. Converge
    // live rows towards the real compact face and keep its bottom anchored.
    // Never pull a previously clipped row down from above the viewport.
    private fun applyFoldRows(rows: ViewGroup) {
        val p = foldProgress.coerceIn(0f, 1f)
        val bottom = screenY(view) + view.height
        val top = screenY(view)
        view.scrollTo(0, foldScroll.coerceIn(0, (rows.bottom - view.height).coerceAtLeast(0)))
        val front = foldFront?.takeIf { it.parent === rows && it.tag == foldRows[it]?.tag && it.isShown }
            ?: foldRows.keys.firstOrNull { it.parent === rows && it.isShown &&
                (it is CardView || it is StackView || FloatingRunningSection.isSectionRow(it.tag)) &&
                foldRows.getValue(it).top + it.height > top && foldRows.getValue(it).top < bottom }
        val frontFace = front?.let(::cardFace)
        val resizingFace = (front as? CardView)?.takeIf { it === foldFront }
        // Derive the destination from the compact face, but clamp each
        // interpolated position with the height actually drawn this frame.
        // The bottom edge and the downward movement now share one progress.
        val faceHeight = resizingFace?.mainFoldTargetHeight ?: frontFace?.height ?: 0
        resizingFace?.applyMainFoldHeight(p)
        val targetTop = FloatingCascadeTiming.foldFaceTop(top, bottom, faceHeight, compactFrontLowerGap)
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.height <= 0) continue
            val state = foldRows.getOrPut(child) { FoldRow(child.tag, screenY(child), child.alpha, child.translationZ) }
            if (state.tag != child.tag) continue
            val natural = screenY(child) - child.translationY
            val media = child is MediaPlayerView || child is FloatingActionPills
            val icons = child.tag == "pile:icons"
            val anchor = child === front
            val visible = state.top < bottom && state.top + child.height > top
            if (!visible && !anchor) {
                child.alpha = state.alpha * (1f - p)
                continue
            }
            val faceInset = if (anchor && frontFace !== child) frontFace?.top ?: 0 else 0
            val target = when {
                anchor -> targetTop - faceInset
                media -> compactMediaBottomInset?.let { bottom - it - child.height }
                    ?: if (app.chronotif.Prefs.floatingMediaBelow) bottom - child.height
                        else targetTop - view.dp(8) - child.height
                icons -> compactIconsBottomInset?.let { bottom - it - child.height }
                    ?: if (app.chronotif.Prefs.floatingIconsBelow) bottom - child.height
                        else targetTop - view.dp(6) - child.height
                else -> minOf(targetTop, bottom - child.height)
            }.coerceAtLeast(top)
            val position = FloatingCascadeTiming.foldRowTop(state.top, target, bottom, child.height, p)
            child.translationY = position - natural
            child.alpha = if (anchor || media || icons) state.alpha else state.alpha * (1f - p)
            if (anchor) child.translationZ = state.z + view.dp(2) * p
        }
    }

    private fun clearFoldRows() {
        (foldFront as? CardView)?.clearMainFoldHeight()
        for ((child, state) in foldRows) if (child.tag == state.tag) {
            child.translationY = 0f
            child.alpha = state.alpha
            child.translationZ = state.z
        }
        foldRows.clear()
        foldFront = null
        foldProgress = 0f
    }

    // Called from layout and pre-draw so the current gesture owns live row
    // coordinates even if Android performs a native focus scroll in between.
    fun alignClosingRows(rows: ViewGroup, viewportHeight: Int) {
        if (drag != null) alignDragRows(rows, viewportHeight)
        else if (collapseAnimator != null) applyFoldRows(rows)
    }

    private fun clearClosingAlignment() {
        clearOpeningIcon()
        clearFoldRows()
        closingRows?.translationY = 0f
        closingRows = null
    }

    // A changed notification set can invalidate the old compact measurement.
    fun invalidateCompactHeight() {
        compactHeight = 0
    }

    fun run(valid: () -> Boolean, change: () -> Unit, finished: () -> Unit, opening: Boolean? = null) {
        cancel()
        val token = generation
        fun current() = generation == token && view.isAttachedToWindow && valid()
        if (!current()) return
        if (!ValueAnimator.areAnimatorsEnabled() || view.height <= 0) {
            change()
            if (current()) finished()
            return
        }
        if (opening == false) {
            val start = view.height
            // Live-row convergence does not require a valid compact height.
            // Even after a notification refresh or with equal-height
            // viewports, use the same existing release-only closing clock.
            // One clock drives live-row convergence. Keep the original
            // configured duration; the viewport no longer contracts.
            captureFoldRows()
            val animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Motion.ms(260L)
                val easing = DecelerateInterpolator(1.5f)
                // Retain smooth deceleration without a nearly stationary tail.
                interpolator = android.animation.TimeInterpolator { f ->
                    FloatingCascadeTiming.closingEase(f, easing.getInterpolation(f))
                }
            }
            collapseAnimator = animation
            // The compact layout replaces the still-visible live preview
            // synchronously when the single convergence clock finishes.
            fun commitCompact() {
                if (generation != token || collapseAnimator !== animation) return
                collapseAnimator = null
                clearClosingAlignment()
                if (current()) {
                    change()
                    setCollapseCap(null)
                    if (current()) finished()
                } else setCollapseCap(null)
            }
            animation.addUpdateListener {
                if (collapseAnimator !== animation || generation != token || !view.isAttachedToWindow) return@addUpdateListener
                if (!current()) return@addUpdateListener
                foldProgress = it.animatedValue as Float
                view.invalidate()
            }
            animation.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    if (generation != token || collapseAnimator !== animation) return
                    // Keep the live face until compact reconciliation. No
                    // terminal empty viewport and no delayed draw callback.
                    commitCompact()
                }
            })
            setCollapseCap(start)
            animation.start()
            return
        }
        if (opening == true) {
            compactHeight = view.height
            lastCompactHeight = compactHeight
            val old = visibleRows()
            val front = frontRow(old)
            val oldTag = front?.tag
            val oldY = front?.let(::screenY)
            compactFrontTag = oldTag
            compactIconTop = (front?.let(::cardFace) as? CardView)?.openingFacePositions()
        compactShapeRadius = (front?.let(::cardFace) as? CardView)?.openingShapeRadius()
            compactFrontBottomInset = oldY?.let { (screenY(view) + view.height - it).toInt().coerceIn(0, view.height) } ?: 0
            compactFrontLowerGap = front?.let {
                val face = cardFace(it)
                (screenY(view) + view.height - screenY(face) - face.height).toInt().coerceIn(0, view.height)
            } ?: 0
            rememberCompactMedia()
            view.alpha = 1f
            change()
            if (!current()) return
            // Preserve the user-approved opening trajectory and timing.
            var started = false
            fun startOpening() {
                if (started || !current()) return
                started = true
                clearDraw()
                val now = visibleRows()
                val anchor = now.firstOrNull { FloatingRunningSection.anchorMatches(oldTag, it.tag) }
                    ?: frontRow(now)
                val origin = oldY ?: anchor?.let(::screenY) ?: screenY(view)
                cascade(now, anchor, origin, token) {
                    if (current()) finished()
                }
            }
            beforeDraw { startOpening() }
            view.requestLayout()
            // A Running-only relayout can replace the compact pill with a
            // header. Do not leave input blocked if no pre-draw arrives.
            view.postDelayed({ startOpening() }, 180L)
            return
        }

        // Inner app/conversation groups: keep the host opaque. Change the
        // live rows in one layout pass, then release the gesture gate after
        // the first valid layout. Never fade out unrelated notifications.
        view.alpha = 1f
        change()
        if (!current()) return
        var completed = false
        fun completeGroup() {
            if (completed || !current()) return
            completed = true
            clearDraw()
            finished()
        }
        beforeDraw { completeGroup() }
        view.requestLayout()
        view.postDelayed({ completeGroup() }, 180L)
    }

    private fun screenY(row: View): Float {
        row.getLocationOnScreen(location)
        return location[1].toFloat()
    }

    private fun visibleRows(): List<View> {
        val rows = (view as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return emptyList()
        val top = screenY(view)
        val bottom = top + view.height
        return (0 until rows.childCount).map { rows.getChildAt(it) }.filter { child ->
            val y = screenY(child)
            val swiping = when (child) {
                is CardView -> child.swipe.inMotion
                is StackView -> child.card.swipe.inMotion
                else -> false
            }
            child.visibility == View.VISIBLE && child.height > 0 && child.alpha == 1f &&
                child.translationY == 0f && !swiping && child.tag != "pile:count" &&
                child.tag != "pile:media-gap" && child.tag != "pile:rear-space" &&
                y < bottom && y + child.height > top
        }
    }

    private fun frontRow(rows: List<View>): View? =
        rows.firstOrNull { it is CardView || it is StackView } ?: rows.firstOrNull()

    private fun beforeDraw(allowDraw: Boolean = true, action: () -> Unit) {
        clearDraw()
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnPreDrawListener {
            clearDraw()
            action()
            if (!allowDraw) view.postInvalidateOnAnimation()
            allowDraw
        }
        pendingDraw = listener
        pendingObserver = observer
        observer.addOnPreDrawListener(listener)
        view.invalidate()
    }

    private fun clearDraw() {
        val listener = pendingDraw
        pendingDraw = null
        val observer = pendingObserver
        pendingObserver = null
        if (listener != null && observer?.isAlive == true) observer.removeOnPreDrawListener(listener)
    }

    private fun cascade(visible: List<View>, anchor: View?, targetY: Float, token: Int, finished: () -> Unit) {
        val rows = (view as? ViewGroup)?.getChildAt(0) as? ViewGroup
        val limit = view.height.toFloat().coerceAtLeast(1f)
        val baseline = screenY(view) + view.height
        movingRows = visible.mapIndexed { i, child ->
            val main = child === anchor
            val destination = targetY + (if (main) 0 else view.dp(i.coerceAtMost(4) * 5))
            val face = cardFace(child)
            val lowerBound = baseline - if (main) compactFrontLowerGap else 0
            val desired = (destination - screenY(child)).coerceIn(-limit, limit)
            val offset = FloatingCascadeTiming.boundOpeningOffset(desired,
                screenY(face) + face.height, lowerBound)
            CascadeRow(child, offset, if (main) 0f else FloatingCascadeTiming.delay(i), main)
        }
        if (movingRows.isEmpty()) {
            finished()
            return
        }
        val easing = DecelerateInterpolator(1.5f)
        val media = visible.firstOrNull { it is MediaPlayerView || it is FloatingActionPills }
        val mediaAnchor = media?.let { pill ->
            val index = rows?.indexOfChild(pill) ?: -1
            if (index < 0 || rows == null) null else
                (index + 1 until rows.childCount).asSequence().map { rows.getChildAt(it) }
                    .firstOrNull { (it is CardView || it is StackView) && it in visible }
        }
        fun apply(fraction: Float) {
            for (row in movingRows) {
                if (row.view.parent !== rows) continue
                val progress = easing.getInterpolation(FloatingCascadeTiming.progress(fraction, row.delay))
                val travel = 1f - progress
                val face = cardFace(row.view)
                val lowerBound = screenY(view) + view.height - if (row.anchor) compactFrontLowerGap else 0
                // Re-evaluate after layout changes. getLocationOnScreen includes
                // the previous translation; remove it to recover the live base.
                val naturalBottom = screenY(face) + face.height - row.view.translationY
                row.view.translationY = FloatingCascadeTiming.boundOpeningOffset(
                    row.offset * travel, naturalBottom, lowerBound)
                // The front stays opaque throughout. Secondary cards only soften,
                // never make the entire window disappear.
                row.view.alpha = FloatingCascadeTiming.opacity(travel, row.anchor)
                if (row.anchor) moveOpeningIcon(row.view, progress)
            }
            // The media pill is part of the pile, not a delayed secondary
            // card. Use the same translation as the adjacent first card.
            if (media != null && mediaAnchor != null &&
                media.parent === rows && mediaAnchor.parent === rows) {
                media.translationY = mediaAnchor.translationY
                media.alpha = 1f
            } else if (media != null && app.chronotif.Prefs.floatingMediaBelow) {
                // The trailing pill uses its own bounded cascade offset;
                // copying an upper card's translation could cross the bottom.
                media.alpha = 1f
            }
        }
        apply(0f)
        val animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(260L)
            interpolator = LinearInterpolator()
        }
        cascadeAnimator = animation
        animation.addUpdateListener {
            if (generation == token && cascadeAnimator === animation && view.isAttachedToWindow)
                apply(it.animatedValue as Float)
        }
        animation.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: Animator) {
                if (generation != token || cascadeAnimator !== animation) return
                cascadeAnimator = null
                resetRows()
                if (view.isAttachedToWindow) finished()
            }
        })
        animation.start()
    }

    private fun resetRows() {
        clearOpeningIcon()
        for (row in movingRows) {
            row.view.translationY = 0f
            row.view.alpha = 1f
        }
        movingRows = emptyList()
    }

    fun cancel() {
        generation++
        clearDraw()
        val previousDrag = drag
        drag = null
        previousDrag?.animator?.cancel()
        val closing = collapseAnimator
        collapseAnimator = null
        closing?.cancel()
        clearClosingAlignment()
        setCollapseCap(null)
        val old = cascadeAnimator
        cascadeAnimator = null
        old?.cancel()
        resetRows()
        view.animate().withEndAction(null).cancel()
        view.alpha = 1f
    }
}

/** Recovery bounds are longer than the existing configured animations. */
internal object FloatingFoldRecovery {
    fun stuck(idleMs: Long): Boolean = idleMs >= 2000L
    fun lostRelease(idleMs: Long): Boolean = idleMs >= 5000L
}

/** One outer floating expansion state, while the original panel keeps its independent Running disclosure. */
internal object FloatingRunningSection {
    fun showCards(floating: Boolean, collapsed: Boolean, revealed: Boolean): Boolean =
        if (floating) !collapsed else revealed

    fun isSectionRow(tag: Any?): Boolean = tag == "p:running" || tag == "h:running"

    fun anchorMatches(compact: Any?, row: Any?): Boolean =
        compact != null && (compact == row || (isSectionRow(compact) && isSectionRow(row)))
}

/** Delays are capped so a crowded viewport never makes the transition excessively long. */
internal class FloatingCollapseIntent {
    var accepted = false
        private set
    private var extreme = 0f
    private var reversed = false

    fun reset(travel: Float, qualifies: Boolean) {
        accepted = qualifies
        extreme = travel
        reversed = false
    }

    fun update(travel: Float, qualifies: Boolean, reversal: Float, slop: Float): Boolean {
        if (accepted) {
            extreme = maxOf(extreme, travel)
            if (extreme - travel >= reversal || travel <= slop) {
                accepted = false
                reversed = true
                extreme = travel
            }
        } else {
            extreme = minOf(extreme, travel)
            if (qualifies && (!reversed || travel - extreme >= reversal)) {
                accepted = true
                extreme = travel
            }
        }
        return accepted
    }
}

internal object FloatingCascadeTiming {
    /** Physical convergence still needs a nonzero span when the measured
     * compact height is missing or nearly as tall as the expanded list.
     * This affects progress only, never gesture claim/release thresholds. */
    fun closingTravel(full: Int, rememberedCompact: Int, minimum: Int): Int {
        if (full <= 0) return 1
        val floor = minimum.coerceIn(1, full)
        val reference = if (rememberedCompact > 0) (full - rememberedCompact).coerceAtLeast(0)
            else full / 2
        return maxOf(floor, reference).coerceAtMost(full)
    }

    fun reversibleTravel(previous: Float, previousInput: Float, input: Float, maximum: Float): Float =
        (previous + input.coerceAtLeast(0f) - previousInput.coerceAtLeast(0f))
            .coerceIn(0f, maximum.coerceAtLeast(0f))

    fun previewSpace(faceBottom: Int, limitBottom: Int): Boolean = faceBottom < limitBottom

    fun previewReady(target: Int, viewport: Int, lead: Int): Boolean =
        target > 0 && viewport >= target && viewport - target <= lead.coerceAtLeast(0)

    fun compactReady(start: Int, target: Int, next: Int, tolerance: Int): Boolean {
        val travel = (start - target).coerceAtLeast(0)
        // Cap the early handoff at 15% of travel and the small pixel tolerance.
        // Short transitions still run essentially to their natural endpoint.
        val allowed = minOf(tolerance.coerceAtLeast(0), (travel * 0.15f).toInt())
        return next <= target + allowed
    }

    // No scrolling until the row's compact bottom inset would be clipped.
    fun anchorScrollY(rowTop: Int, bottomInset: Int, viewportHeight: Int, maxScroll: Int): Int =
        (rowTop + bottomInset - viewportHeight).coerceIn(0, maxScroll.coerceAtLeast(0))

    // Only limit added downward animation travel, never move an otherwise
    // naturally clipped/scrollable row upward on its own.
    fun boundOpeningOffset(desired: Float, naturalBottom: Float, baseline: Float): Float =
        if (desired <= 0f) desired else minOf(desired, (baseline - naturalBottom).coerceAtLeast(0f))

    fun boundedAnchorScrollY(rowTop: Int, topInset: Int, faceBottom: Int,
        lowerGap: Int, viewportHeight: Int, maxScroll: Int): Int =
        maxOf(anchorScrollY(rowTop, topInset, viewportHeight, maxScroll),
            faceBottom + lowerGap.coerceAtLeast(0) - viewportHeight)
            .coerceIn(0, maxScroll.coerceAtLeast(0))

    // Interpolate the signed content offset on the actual measured viewport.
    // Negative values are meaningful: the compact-only badge can place the
    // card farther down than a scroll offset of zero in the expanded list.
    // Even if the live expanded face is taller than the old compact face,
    // never target a scroll offset that puts its bottom beyond the viewport.
    fun mainRelease(acceptedMove: Boolean, acceptedUp: Boolean, opening: Boolean): Boolean =
        acceptedUp || (!opening && acceptedMove)

    fun foldFaceHeight(expanded: Int, compact: Int, progress: Float): Int =
        FloatingCardAppearance.morphHeight(expanded, compact, expanded.coerceAtLeast(1), progress)

    fun foldActionAlpha(progress: Float): Float = 1f - progress.coerceIn(0f, 1f)

    fun foldFaceTop(top: Float, bottom: Float, height: Int, lowerGap: Int): Float =
        (bottom - height - lowerGap.coerceAtLeast(0)).coerceAtLeast(top)

    fun foldRowTop(start: Float, target: Float, bottom: Float, height: Int, progress: Float): Float {
        val p = progress.coerceIn(0f, 1f)
        // A partially clipped row starts where it was, then moves inward.
        val safeTarget = minOf(target, bottom - height)
        return start + (safeTarget - start) * p
    }

    fun visibleCompactAnchor(desired: Int, faceBottom: Int, compact: Int, lowerGap: Int): Int =
        maxOf(desired, faceBottom + lowerGap.coerceAtLeast(0) - compact)

    fun closingAnchorOffset(start: Int, target: Int, viewport: Int,
        startScroll: Int, targetScroll: Int): Float {
        val distance = (start - target).coerceAtLeast(1)
        val fraction = ((start - viewport).toFloat() / distance).coerceIn(0f, 1f)
        return startScroll + (targetScroll - startScroll) * fraction
    }

    fun closingEase(fraction: Float, eased: Float): Float =
        (.25f * fraction.coerceIn(0f, 1f) + .75f * eased.coerceIn(0f, 1f))

    fun dragProgress(distance: Float, travel: Int): Float =
        (distance / travel.coerceAtLeast(1)).coerceIn(0f, 1f)

    fun dragHeight(compact: Int, full: Int, progress: Float): Int =
        (compact + (full - compact).coerceAtLeast(0) * progress.coerceIn(0f, 1f)).toInt()
            .coerceIn(compact, maxOf(compact, full))

    // The release decision is physical travel, not the fraction of the
    // notification's measured height. A tall front card and a short one
    // therefore require exactly the same intentional gesture.
    const val PILE_RELEASE_DP = 6
    const val PILE_FLICK_DP_PER_SEC = 300
    const val PILE_FLICK_DISTANCE_DP = 2

    fun commitDrag(distance: Float, velocity: Float, normalDistance: Float,
        flingVelocity: Float, minFlickDistance: Float): Boolean {
        if (distance <= 0f || velocity <= -flingVelocity) return false
        return distance >= normalDistance ||
            (distance >= minFlickDistance && velocity >= flingVelocity)
    }

    // A recognized flick must not be undone merely because UP has zero
    // velocity or a small coordinate wobble. Deliberate retreat still cancels.
    fun retainCommit(accepted: Boolean, qualifies: Boolean, travel: Float,
        peak: Float, reversalDistance: Float, slop: Float): Boolean {
        if (accepted) {
            return !(peak - travel >= reversalDistance && travel <= slop)
        }
        return qualifies
    }

    // Only downward motion at BOTH top edges can transfer from reading
    // into the outer collapse gesture.
    fun collapseEdgeAvailable(listCanScrollBack: Boolean, bodyCanScrollBack: Boolean): Boolean =
        !listCanScrollBack && !bodyCanScrollBack

    fun collapseFromPosition(header: Boolean, listCanScrollBack: Boolean,
        bodyCanScrollBack: Boolean): Boolean =
        !bodyCanScrollBack && (header || collapseEdgeAvailable(listCanScrollBack, bodyCanScrollBack))

    fun directFoldFlick(vertical: Float, horizontal: Float, pileSlop: Float,
        normalSlop: Float, velocity: Float, minTravel: Float, maxTravel: Float,
        minVelocity: Float, minFlickDistance: Float = minTravel): Boolean =
        verticalIntent(vertical, horizontal, pileSlop, normalSlop) &&
            vertical <= maxTravel &&
            commitDrag(vertical - pileSlop, velocity, minTravel, minVelocity, minFlickDistance)

    fun verticalIntent(vertical: Float, horizontal: Float, pileSlop: Float,
        normalSlop: Float): Boolean {
        if (vertical <= pileSlop) return false
        val dominance = if (vertical < normalSlop) 1.25f else 1f
        return vertical > kotlin.math.abs(horizontal) * dominance
    }

    fun releaseSwipe(vertical: Float, horizontal: Float, slop: Float, elapsedMs: Long,
        maxDistance: Float, flingVelocity: Float, minFlickDistance: Float,
        recentVelocity: Float? = null, normalSlop: Float = slop): Boolean {
        if (!verticalIntent(vertical, horizontal, slop, normalSlop)) return false
        val distance = vertical - slop
        val velocity = recentVelocity ?: (vertical * 1000f / elapsedMs.coerceAtLeast(1L))
        return commitDrag(distance, velocity, maxDistance, flingVelocity, minFlickDistance)
    }

    fun collapseHeight(start: Int, target: Int, fraction: Float): Int =
        (start + (target - start) * fraction.coerceIn(0f, 1f)).toInt()
            .coerceIn(minOf(start, target), maxOf(start, target))

    fun opacity(travel: Float, anchor: Boolean): Float =
        if (anchor) 1f else 1f - .65f * travel.coerceIn(0f, 1f)

    fun delay(index: Int): Float = index.coerceIn(0, 5) * 0.065f
    fun progress(fraction: Float, delay: Float): Float =
        ((fraction - delay) / (1f - delay)).coerceIn(0f, 1f)
}

/** Keep the most recent meaningful raw-screen movement through a brief UP pause.
 * A stopped finger and an actual reverse movement must not inherit an old fling.
 * Samples are fed before claiming the gesture, including batched MOVE history.
 */
internal class FloatingVerticalMotion {
    private var previousY = 0f
    private var previousTime = 0L
    private var movementTime = Long.MIN_VALUE
    private var velocity = 0f

    fun reset(y: Float, time: Long) {
        previousY = y
        previousTime = time
        movementTime = Long.MIN_VALUE
        velocity = 0f
    }

    fun sample(y: Float, time: Long) {
        if (time <= previousTime) return
        val delta = y - previousY
        val dt = time - previousTime
        if (kotlin.math.abs(delta) >= .5f) {
            velocity = if (dt <= 120L) delta * 1000f / dt else 0f
            movementTime = time
        }
        previousY = y
        previousTime = time
    }

    fun velocityAt(time: Long): Float =
        if (movementTime != Long.MIN_VALUE && time - movementTime in 0L..110L) velocity else 0f
}
