// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator

/** Animate measured height, not translation or scale. Content remains at natural text size. */
internal class FloatingHeightMorph(private val view: View, private val finished: () -> Unit = {}) {
    private var from: Int? = null
    private var fraction = 0f
    private var animator: ValueAnimator? = null
    val running: Boolean get() = from != null

    fun begin(): Boolean {
        cancel()
        if (!view.isAttachedToWindow || !view.isLaidOut || view.height <= 0 ||
            !ValueAnimator.areAnimatorsEnabled()) return false
        from = view.height
        fraction = 0f
        view.requestLayout()
        return true
    }

    /** Called after the normal measurement, so the target always reflects the live content. */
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
                duration = Motion.ms(220L)
                interpolator = PathInterpolator(.2f, 0f, 0f, 1f)
            }
            animator = a
            a.addUpdateListener {
                if (animator === a) {
                    fraction = it.animatedValue as Float
                    view.requestLayout()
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
        return FloatingCardAppearance.morphHeight(start, natural, cap, fraction)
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
        fraction = 0f
        old?.cancel()
    }
}
