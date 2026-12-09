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
 * uses one paced viewport contraction, without an additional row slide.
 * Inner group transitions retain the previous fade. No notification snapshots.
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
    private var collapseAnimator: ValueAnimator? = null
    private var compactFrontTag: Any? = null
    private var compactFrontBottomInset = 0
    private var compactFrontLowerGap = 0
    private var compactRearLayers = 0

    private fun pileRows() = (view as? ViewGroup)?.getChildAt(0) as? FloatingPileRows

    // Only render a preview of the real compact decoration from the same live
    // front row. A notification change invalidates the recorded layer count.
    fun updateClosingPilePreview(rows: FloatingPileRows, viewportHeight: Int, scrollY: Int) {
        val tag = compactFrontTag
        val ready = collapseAnimator != null && tag != null && compactRearLayers > 0 &&
            FloatingCascadeTiming.previewReady(compactHeight, viewportHeight, view.dp(64))
        rows.setClosingPreview(if (ready) tag else null, if (ready) compactRearLayers else 0,
            scrollY + viewportHeight - rows.top - rows.paddingBottom)
    }

    private fun clearClosingPilePreview() { pileRows()?.setClosingPreview(null, 0, 0) }

    private fun cardFace(row: View): View = if (row is StackView) row.card else row

    // During the final contraction, keep the actual front row inside the shrinking
    // viewport. Section headers in the expanded list must not clip it out.
    fun closingScrollY(rows: ViewGroup, viewportHeight: Int): Int? {
        if (collapseAnimator == null || compactFrontBottomInset <= 0 || viewportHeight <= 0) return null
        val children = (0 until rows.childCount).map { rows.getChildAt(it) }
        val front = children.firstOrNull { it.tag == compactFrontTag && it.visibility == View.VISIBLE }
            ?: frontRow(children.filter { it.visibility == View.VISIBLE && (it is CardView || it is StackView || it.tag == "p:running") })
            ?: return null
        val face = cardFace(front)
        val faceBottom = rows.top + front.top + (if (face === front) front.height else face.bottom)
        return FloatingCascadeTiming.boundedAnchorScrollY(
            rows.top + front.top, compactFrontBottomInset, faceBottom, compactFrontLowerGap,
            viewportHeight, (rows.bottom - viewportHeight).coerceAtLeast(0))
    }

    // A changed notification set can invalidate the old compact measurement.
    fun invalidateCompactHeight() {
        compactHeight = 0
        compactRearLayers = 0
        clearClosingPilePreview()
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
            val target = compactHeight
            if (target <= 0 || target >= start) {
                change()
                if (current()) finished()
                return
            }
            // Animate only the viewport cap. The bottom-gravity window owns the
            // movement; no card translation or separate end-of-animation slide.
            var last = start
            val animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Motion.ms(260L)
                interpolator = DecelerateInterpolator(1.5f)
            }
            collapseAnimator = animation
            // The easing curve has a long, nearly stationary tail. Commit the
            // real compact layout when only its small final decoration-sized
            // distance remains, rather than leave expanded labels on screen.
            // A small additional lead lets the real rear layers appear before
            // the closing motion looks stationary, without another animator.
            val tolerance = view.dp(12).coerceAtLeast(1)
            fun commitCompact(stopClock: Boolean) {
                if (generation != token || collapseAnimator !== animation) return
                collapseAnimator = null
                if (stopClock) animation.cancel()
                clearClosingPilePreview()
                if (current()) {
                    change()
                    setCollapseCap(null)
                    if (current()) finished()
                } else setCollapseCap(null)
            }
            animation.addUpdateListener {
                if (collapseAnimator !== animation || generation != token || !view.isAttachedToWindow) return@addUpdateListener
                if (!current()) return@addUpdateListener
                val next = FloatingCascadeTiming.collapseHeight(start, target, it.animatedValue as Float)
                if (FloatingCascadeTiming.compactReady(start, target, next, tolerance)) {
                    // One transaction: remove section headers and create the
                    // existing pile:peek decoration together. Do not draw a
                    // final expanded-only frame at the compact height.
                    commitCompact(true)
                } else if (next != last) {
                    last = next
                    setCollapseCap(next)
                }
            }
            animation.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    commitCompact(false)
                }
            })
            setCollapseCap(start)
            animation.start()
            return
        }
        if (opening == true) {
            compactHeight = view.height
            compactRearLayers = pileRows()?.compactRearLayers() ?: 0
            val old = visibleRows()
            val front = frontRow(old)
            val oldTag = front?.tag
            val oldY = front?.let(::screenY)
            compactFrontTag = oldTag
            compactFrontBottomInset = oldY?.let { (screenY(view) + view.height - it).toInt().coerceIn(0, view.height) } ?: 0
            compactFrontLowerGap = front?.let {
                val face = cardFace(it)
                (screenY(view) + view.height - screenY(face) - face.height).toInt().coerceIn(0, view.height)
            } ?: 0
            view.alpha = 1f
            change()
            if (!current()) return
            // Preserve the user-approved opening trajectory and timing.
            beforeDraw {
                if (!current()) return@beforeDraw
                val now = visibleRows()
                val anchor = now.firstOrNull { it.tag == oldTag } ?: frontRow(now)
                val origin = oldY ?: anchor?.let(::screenY) ?: screenY(view)
                cascade(now, anchor, origin, token) {
                    if (current()) finished()
                }
            }
            view.requestLayout()
            return
        }

        // Keep the existing inner app/conversation group behavior separate.
        fun switchLayout() {
            if (!current()) return
            view.alpha = 0f
            change()
            if (!current()) return
            view.requestLayout()
            var previousY = Int.MIN_VALUE
            var previousHeight = -1
            var stable = 0
            var frames = 0
            fun settle() {
                if (!current()) return
                view.getLocationOnScreen(location)
                val y = location[1]
                val height = view.height
                val ready = !view.isLayoutRequested && height > 0
                stable = if (ready && y == previousY && height == previousHeight) stable + 1 else 0
                previousY = y
                previousHeight = height
                frames++
                if (stable < 2 && frames < 12) {
                    view.postOnAnimation { settle() }
                    return
                }
                view.animate().alpha(1f).setDuration(Motion.ms(145L))
                    .setInterpolator(DecelerateInterpolator(1.6f))
                    .withEndAction {
                        if (current()) {
                            view.alpha = 1f
                            finished()
                        }
                    }.start()
            }
            view.postOnAnimation { settle() }
        }
        view.animate().alpha(0f).setDuration(Motion.ms(65L))
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { switchLayout() }.start()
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
                child.translationY == 0f && !swiping && child.tag != "pile:peek" &&
                y < bottom && y + child.height > top
        }
    }

    private fun frontRow(rows: List<View>): View? =
        rows.firstOrNull { it is CardView || it is StackView } ?: rows.firstOrNull()

    private fun beforeDraw(action: () -> Unit) {
        clearDraw()
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnPreDrawListener {
            clearDraw()
            action()
            true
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
        for (row in movingRows) {
            row.view.translationY = 0f
            row.view.alpha = 1f
        }
        movingRows = emptyList()
    }

    fun cancel() {
        generation++
        clearDraw()
        val closing = collapseAnimator
        collapseAnimator = null
        closing?.cancel()
        clearClosingPilePreview()
        setCollapseCap(null)
        val old = cascadeAnimator
        cascadeAnimator = null
        old?.cancel()
        resetRows()
        view.animate().withEndAction(null).cancel()
        view.alpha = 1f
    }
}

/** Delays are capped so a crowded viewport never makes the transition excessively long. */
internal object FloatingCascadeTiming {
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

    fun collapseHeight(start: Int, target: Int, fraction: Float): Int =
        (start + (target - start) * fraction.coerceIn(0f, 1f)).toInt()
            .coerceIn(minOf(start, target), maxOf(start, target))

    fun opacity(travel: Float, anchor: Boolean): Float =
        if (anchor) 1f else 1f - .65f * travel.coerceIn(0f, 1f)

    fun delay(index: Int): Float = index.coerceIn(0, 5) * 0.065f
    fun progress(fraction: Float, delay: Float): Float =
        ((fraction - delay) / (1f - delay)).coerceIn(0f, 1f)
}
