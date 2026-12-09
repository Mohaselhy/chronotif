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
 * moves visible rows toward the compact pile and switches once at the end.
 * Inner group transitions retain the previous fade. No notification snapshots.
 */
internal class FloatingStackTransition(private val view: View) {
    private var generation = 0
    private val location = IntArray(2)

    private data class CascadeRow(val view: View, val offset: Float, val delay: Float, val anchor: Boolean)
    private var pendingDraw: ViewTreeObserver.OnPreDrawListener? = null
    private var pendingObserver: ViewTreeObserver? = null
    private var cascadeAnimator: ValueAnimator? = null
    private var movingRows = emptyList<CascadeRow>()
    // Measured compact anchor, relative to the fixed bottom of the safe window.
    private var compactAnchorTag: Any? = null
    private var compactAnchorInset: Float? = null
    private var pinnedRows: View? = null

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
        if (opening != null) {
            // Keep the front card's screen position before the single layout switch.
            val old = visibleRows()
            val front = frontRow(old)
            val oldTag = front?.tag
            val oldY = front?.let(::screenY)
            view.alpha = 1f
            if (opening) {
                compactAnchorTag = oldTag
                compactAnchorInset = oldY?.let { screenY(view) + view.height - it }
                change()
                if (!current()) return
                // Apply translations before the first new layout is drawn. Do not
                // wait for several invisible frames or hide the whole window.
                beforeDraw {
                    if (!current()) return@beforeDraw
                    val now = visibleRows()
                    val anchor = now.firstOrNull { it.tag == oldTag } ?: frontRow(now)
                    val origin = oldY ?: anchor?.let(::screenY) ?: screenY(view)
                    cascade(now, anchor, origin, true, token) {
                        if (current()) finished()
                    }
                }
                view.requestLayout()
            } else {
                val bottom = screenY(view) + view.height
                val anchor = old.firstOrNull { it.tag == compactAnchorTag } ?: front
                val fallback = (anchor?.height ?: 0) + view.dp(12).toFloat()
                val target = FloatingCascadeTiming.collapseTarget(bottom, compactAnchorInset, fallback)
                    .coerceIn(screenY(view), bottom)
                cascade(old, anchor, target, false, token) {
                    if (current()) {
                        // Do not restore the expanded positions before the compact
                        // layout replaces them. That produces a visible second drop.
                        change()
                        if (current()) {
                            pinCompactBottom(bottom, ::current, finished)
                            view.requestLayout()
                        } else resetRows()
                    } else resetRows()
                }
            }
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

    /**
     * WindowManager can report the new compact height before its bottom-gravity
     * position has caught up. Keep the whole compact pile (including its rear
     * decoration) anchored to the old safe bottom throughout that handoff.
     * No second animator and no whole-window fade. Touch stays blocked until
     * completion, and the window is never enlarged for this correction.
     */
    private fun pinCompactBottom(bottom: Float, valid: () -> Boolean, finished: () -> Unit) {
        clearDraw()
        val rows = (view as? ViewGroup)?.getChildAt(0)
        if (rows == null) {
            resetRows()
            if (valid()) finished()
            return
        }
        var frames = 0
        var stable = 0
        val observer = view.viewTreeObserver
        val listener = ViewTreeObserver.OnPreDrawListener {
            if (!valid()) {
                clearDraw()
                resetRows()
                releasePin()
            } else {
                // Discard old row transforms only when drawing the compact layout.
                resetRows()
                val actualBottom = screenY(view) + view.height
                val delta = FloatingCascadeTiming.bottomCorrection(bottom, actualBottom, view.height.toFloat())
                pinnedRows = rows
                rows.translationY = delta
                frames++
                stable = if (kotlin.math.abs(delta) <= 1f && !view.isLayoutRequested) stable + 1 else 0
                if (stable >= 2 || frames >= 12) {
                    clearDraw()
                    releasePin()
                    if (valid()) finished()
                } else view.postInvalidateOnAnimation()
            }
            true
        }
        pendingDraw = listener
        pendingObserver = observer
        observer.addOnPreDrawListener(listener)
        view.invalidate()
    }

    private fun releasePin() {
        pinnedRows?.translationY = 0f
        pinnedRows = null
    }

    private fun clearDraw() {
        val listener = pendingDraw
        pendingDraw = null
        val observer = pendingObserver
        pendingObserver = null
        if (listener != null && observer?.isAlive == true) observer.removeOnPreDrawListener(listener)
    }

    private fun cascade(visible: List<View>, anchor: View?, targetY: Float, opening: Boolean, token: Int, finished: () -> Unit) {
        val rows = (view as? ViewGroup)?.getChildAt(0) as? ViewGroup
        val ordered = if (opening) visible else visible.asReversed()
        val limit = view.height.toFloat().coerceAtLeast(1f)
        movingRows = ordered.mapIndexed { i, child ->
            val main = child === anchor
            val destination = targetY + (if (main) 0 else view.dp(i.coerceAtMost(4) * 5))
            CascadeRow(child, (destination - screenY(child)).coerceIn(-limit, limit),
                if (main) 0f else FloatingCascadeTiming.delay(i), main)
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
                val travel = if (opening) 1f - progress else progress
                row.view.translationY = row.offset * travel
                // The front stays opaque throughout. Secondary cards only soften,
                // never make the entire window disappear.
                row.view.alpha = if (opening) FloatingCascadeTiming.opacity(travel, row.anchor)
                    else FloatingCascadeTiming.closingOpacity(travel, row.anchor)
            }
        }
        apply(0f)
        val animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(if (opening) 260L else 220L)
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
                // Closing retains its terminal transforms until the compact
                // layout's pre-draw. Opening still finishes exactly as in 13D.
                if (opening) resetRows()
                if (view.isAttachedToWindow) finished() else resetRows()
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
        releasePin()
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
    fun collapseTarget(bottom: Float, compactInset: Float?, fallback: Float): Float =
        bottom - (compactInset ?: fallback).coerceAtLeast(0f)

    fun bottomCorrection(expected: Float, actual: Float, height: Float): Float =
        (expected - actual).coerceIn(-height.coerceAtLeast(0f), height.coerceAtLeast(0f))

    fun closingOpacity(travel: Float, anchor: Boolean): Float =
        if (anchor) 1f else (1f - travel.coerceIn(0f, 1f) * 1.2f).coerceAtLeast(0f)

    fun opacity(travel: Float, anchor: Boolean): Float =
        if (anchor) 1f else 1f - .65f * travel.coerceIn(0f, 1f)

    fun delay(index: Int): Float = index.coerceIn(0, 5) * 0.065f
    fun progress(fraction: Float, delay: Float): Float =
        ((fraction - delay) / (1f - delay)).coerceIn(0f, 1f)
}
