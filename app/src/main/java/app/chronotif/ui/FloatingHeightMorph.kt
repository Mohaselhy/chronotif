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
    var revealFrame: (Float?, Int) -> Unit = { _, _ -> }
    var shapeFrame: (Float?) -> Unit = { _ -> }
    private var from: Int? = null
    private var fraction = 0f
    private var target = 0
    private var limit = 0
    private var lastHeight = 0
    private var animator: ValueAnimator? = null
    private var openingReveal = false
    private var seededReveal = false
    private var faceOnlyAllowed = false
    val running: Boolean get() = from != null
    val seededOpening: Boolean get() = running && seededReveal

    fun begin(): Boolean {
        cancel()
        if (!view.isAttachedToWindow || !view.isLaidOut || view.height <= 0 ||
            !ValueAnimator.areAnimatorsEnabled()) return false
        return startAt(view.height, false)
    }

    /** A newly disclosed group uses a different CardView. Start from the
     * old folded face's measured height before the new view's first draw. */
    fun beginOpening(start: Int, seeded: Boolean = false, animateFaceOnly: Boolean = false): Boolean {
        cancel()
        if (start <= 0 || !ValueAnimator.areAnimatorsEnabled()) return false
        seededReveal = seeded
        faceOnlyAllowed = animateFaceOnly
        return startAt(start, true)
    }

    private fun startAt(start: Int, opening: Boolean): Boolean {
        from = start
        openingReveal = opening
        fraction = 0f
        view.requestLayout()
        return true
    }

    /** Measure live content normally; request another layout only for a distinct pixel height. */
    fun height(natural: Int, cap: Int): Int {
        val initial = from ?: return natural
        // A newly created front row can have a compact face taller than
        // its content. Keep its height honest, but still reveal the text.
        val start = if (seededReveal && animator == null) minOf(initial, natural) else initial
        if (start != initial) from = start
        if (!ValueAnimator.areAnimatorsEnabled()) {
            complete()
            return natural
        }
        if (animator == null) {
            if (!seededReveal && !faceOnlyAllowed && (start == natural || (openingReveal && start >= natural))) {
                complete()
                return natural
            }
            val a = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Motion.ms(if (openingReveal) 260L else durationMs())
                // Use the same smooth deceleration as group opening; retain
                // the existing duration and interpolation for all closures.
                interpolator = if (openingReveal) android.view.animation.DecelerateInterpolator(1.5f)
                    else PathInterpolator(.25f, .1f, .25f, 1f)
            }
            animator = a
            a.addUpdateListener {
                if (animator === a) {
                    fraction = it.animatedValue as Float
                    val next = FloatingCardAppearance.morphHeight(start, target, limit, fraction)
                    shapeFrame(fraction)
                    if (openingReveal) revealFrame(fraction, kotlin.math.abs(target - start))
                    if (next != lastHeight) view.requestLayout()
                    if (openingReveal) view.invalidate()
                }
            }
            a.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === a) complete()
                }
            })
            view.postOnAnimation {
                if (animator === a && view.isAttachedToWindow) a.start()
            }
        }
        target = natural
        limit = cap
        lastHeight = FloatingCardAppearance.morphHeight(start, target, limit, fraction)
        shapeFrame(fraction)
        if (openingReveal) revealFrame(fraction, kotlin.math.abs(target - start))
        return lastHeight
    }

    private fun complete() {
        cancel()
        view.postOnAnimation {
            if (!running && view.isAttachedToWindow) {
                view.requestLayout()
                finished()
            }
        }
    }

    fun cancel() {
        val old = animator
        animator = null
        from = null
        shapeFrame(null)
        if (openingReveal) revealFrame(null, 0)
        openingReveal = false
        seededReveal = false
        faceOnlyAllowed = false
        fraction = 0f
        target = 0
        limit = 0
        lastHeight = 0
        old?.cancel()
    }
}
