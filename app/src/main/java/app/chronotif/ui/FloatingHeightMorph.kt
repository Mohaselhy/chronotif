// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator

/** Animate measured height, not translation or scale. Content remains at natural text size. */
internal class FloatingHeightMorph(private val view: View,
    private val durationMs: () -> Long = { 180L }, private val finished: () -> Unit = {}) {
    private var from: Int? = null
    private var fraction = 0f
    private var target = 0
    private var limit = 0
    private var lastHeight = 0
    private var animator: ValueAnimator? = null
    private var generation = 0
    private var finishBeforeLayout = false
    val running: Boolean get() = from != null

    fun begin(finishBeforeLayout: Boolean = false): Boolean {
        cancel()
        if (!view.isAttachedToWindow || !view.isLaidOut || view.height <= 0 ||
            !ValueAnimator.areAnimatorsEnabled()) return false
        this.finishBeforeLayout = finishBeforeLayout
        from = view.height
        fraction = 0f
        view.requestLayout()
        return true
    }

    /** Measure live content normally; request another layout only for a distinct pixel height. */
    fun height(natural: Int, cap: Int): Int {
        val start = from ?: return natural
        if (!ValueAnimator.areAnimatorsEnabled()) {
            complete()
            return natural
        }
        if (animator == null) {
            if (start == natural) {
                complete()
                return natural
            }
            val a = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Motion.ms(durationMs())
                interpolator = PathInterpolator(.25f, .1f, .25f, 1f)
            }
            animator = a
            a.addUpdateListener {
                if (animator === a) {
                    fraction = it.animatedValue as Float
                    val next = FloatingCardAppearance.morphHeight(start, target, limit, fraction)
                    if (next != lastHeight) view.requestLayout()
                }
            }
            a.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === a) complete(immediate = finishBeforeLayout)
                }
            })
            view.postOnAnimation {
                if (animator === a && view.isAttachedToWindow) a.start()
            }
        }
        target = natural
        limit = cap
        lastHeight = FloatingCardAppearance.morphHeight(start, target, limit, fraction)
        return lastHeight
    }

    private fun complete(immediate: Boolean = false) {
        cancel()
        val token = generation
        // At the terminal animator frame swap content before the next layout.
        // If completion is discovered inside onMeasure, defer the callback.
        if (immediate && view.isAttachedToWindow) finished()
        view.postOnAnimation {
            if (token == generation && !running && view.isAttachedToWindow) {
                if (!immediate) finished()
                view.requestLayout()
            }
        }
    }

    fun cancel() {
        generation++
        finishBeforeLayout = false
        val old = animator
        animator = null
        from = null
        fraction = 0f
        target = 0
        limit = 0
        lastHeight = 0
        old?.cancel()
    }
}
