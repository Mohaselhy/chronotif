// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.abs

/**
 * Animate only surviving rows inside a temporarily unchanged bounded viewport.
 * Removed notification content is never retained or rendered.
 */
internal class FloatingRemovalMotion(private val viewport: ScrollView) {
    private var generation = 0
    private var observer: ViewTreeObserver? = null
    private var listener: ViewTreeObserver.OnPreDrawListener? = null
    private var animator: ValueAnimator? = null
    private val moving = LinkedHashMap<View, Float>()

    private fun position(rows: LinearLayout, row: View): Float =
        rows.top + row.top - viewport.scrollY + row.translationY

    private fun swiping(row: View): Boolean = when (row) {
        is CardView -> row.swipe.inMotion
        is StackView -> row.card.swipe.inMotion
        else -> false
    }

    fun run(rows: LinearLayout, change: () -> Unit, valid: () -> Boolean, finished: () -> Unit) {
        // Capture the current visual positions, even if another removal is in flight.
        val previous = HashMap<View, Float>()
        for (i in 0 until rows.childCount) {
            val row = rows.getChildAt(i)
            val y = position(rows, row)
            if (row.height > 0 && y < viewport.height && y + row.height > 0)
                previous[row] = y
        }
        cancel()
        val token = generation
        change()
        if (!viewport.isAttachedToWindow || !valid()) return
        fun complete() {
            if (generation != token) return
            cancel()
            if (viewport.isAttachedToWindow && valid()) finished()
        }
        val tree = viewport.viewTreeObserver
        val preDraw = ViewTreeObserver.OnPreDrawListener {
            clearListener()
            if (generation != token || !valid()) return@OnPreDrawListener true
            for (i in 0 until rows.childCount) {
                val row = rows.getChildAt(i)
                val old = previous[row] ?: continue
                if (swiping(row)) continue
                val target = position(rows, row)
                val offset = old - target
                if (abs(offset) >= 1f) {
                    moving[row] = offset
                    row.translationY = offset
                }
            }
            if (moving.isEmpty() || !ValueAnimator.areAnimatorsEnabled()) {
                viewport.postOnAnimation { complete() }
            } else {
                val a = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = Motion.ms(165L)
                    interpolator = DecelerateInterpolator(1.6f)
                }
                animator = a
                a.addUpdateListener {
                    if (generation == token && animator === a) {
                        val f = it.animatedValue as Float
                        for ((row, offset) in moving) {
                            if (row.parent === rows) row.translationY = offset * (1f - f)
                        }
                    }
                }
                a.addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (generation == token && animator === a) complete()
                    }
                })
                a.start()
            }
            true
        }
        observer = tree
        listener = preDraw
        tree.addOnPreDrawListener(preDraw)
        viewport.requestLayout()
        // A detached or repeatedly invalidated layout must never retain the old viewport.
        viewport.postDelayed({ complete() }, Motion.ms(165L) + 220L)
    }

    private fun clearListener() {
        val l = listener
        val o = observer
        if (l != null && o != null && o.isAlive) o.removeOnPreDrawListener(l)
        observer = null
        listener = null
    }

    fun cancel() {
        generation++
        clearListener()
        val a = animator
        animator = null
        a?.cancel()
        for (row in moving.keys) row.translationY = 0f
        moving.clear()
    }
}
