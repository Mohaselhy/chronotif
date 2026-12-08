// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * A window-sized layout switch must not resize the Android window on every
 * animation frame. Fade the old live list out, switch once, wait for a stable
 * measured window, then reveal the new live list. Outer stack transitions stagger live
 * rows using bounded translations; inner group transitions retain the existing fade.
 * No notification snapshots or per-frame window resizing.
 */
internal class FloatingStackTransition(private val view: View) {
    private var generation = 0
    private val location = IntArray(2)

    private data class CascadeRow(val view: View, val offset: Float, val delay: Float)
    private var cascadeAnimator: ValueAnimator? = null
    private var movingRows = emptyList<CascadeRow>()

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
        fun switchLayout() {
                if (!current()) return
                // The window and its children can now change size without a visible jump.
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
                    if (opening == true) {
                        cascade(true, token) {
                            if (current()) finished()
                        }
                    } else {
                        view.animate().alpha(1f).setDuration(Motion.ms(if (opening == false) 95L else 145L))
                            .setInterpolator(DecelerateInterpolator(1.6f))
                            .withEndAction {
                                if (current()) {
                                    view.alpha = 1f
                                    finished()
                                }
                            }.start()
                    }
                }
                view.postOnAnimation { settle() }
        }
        if (opening == false) cascade(false, token) { switchLayout() }
        else view.animate().alpha(0f).setDuration(Motion.ms(65L))
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { switchLayout() }.start()
    }

    // A single clock animates only visible live rows, without changing their measured sizes.
    private fun cascade(opening: Boolean, token: Int, finished: () -> Unit) {
        val rows = (view as? ViewGroup)?.getChildAt(0) as? ViewGroup
        view.getLocationOnScreen(location)
        val top = location[1]
        val bottom = top + view.height
        val density = view.resources.displayMetrics.density
        rows?.getLocationOnScreen(location)
        val base = location[1]
        val visible = if (rows == null) emptyList() else (0 until rows.childCount)
            .map { rows.getChildAt(it) }
            .filter { child ->
                val y = base + child.top
                val swiping = when (child) {
                    is CardView -> child.swipe.inMotion
                    is StackView -> child.card.swipe.inMotion
                    else -> false
                }
                child.visibility == View.VISIBLE && child.height > 0 && child.alpha == 1f &&
                    abs(child.translationY) < 1f && !swiping && child.tag != "pile:peek" &&
                    y < bottom && y + child.height > top
            }
        val ordered = if (opening) visible else visible.asReversed()
        movingRows = ordered.mapIndexed { i, child ->
            CascadeRow(child, minOf(84f * density, maxOf(20f * density, (bottom - base - child.top) * 0.22f)),
                FloatingCascadeTiming.delay(i))
        }
        if (movingRows.isEmpty()) {
            view.alpha = if (opening) 1f else 0f
            finished()
            return
        }
        val easing = DecelerateInterpolator(1.5f)
        fun apply(fraction: Float) {
            for (row in movingRows) {
                if (row.view.parent !== rows) continue
                val progress = easing.getInterpolation(FloatingCascadeTiming.progress(fraction, row.delay))
                val hidden = if (opening) 1f - progress else progress
                row.view.translationY = row.offset * hidden
                row.view.alpha = 1f - hidden
            }
        }
        apply(0f)
        view.alpha = 1f
        val animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Motion.ms(if (opening) 260L else 220L)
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
                if (!opening) view.alpha = 0f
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
    fun delay(index: Int): Float = index.coerceIn(0, 5) * 0.065f
    fun progress(fraction: Float, delay: Float): Float =
        ((fraction - delay) / (1f - delay)).coerceIn(0f, 1f)
}
