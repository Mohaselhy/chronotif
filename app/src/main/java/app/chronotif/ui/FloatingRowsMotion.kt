// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Floating lock list only: keep surviving rows visually in place across a keyed layout
 * change, then ease to their new positions. No retained screenshots or disappearing
 * notification content. Vertical animation is independent of horizontal swipe animation.
 */
internal class FloatingRowsMotion(private val rows: LinearLayout) {
    private data class Position(val visual: Int, val base: Int)
    private var previous: Map<View, Position>? = null
    private var observer: ViewTreeObserver? = null
    private val active = HashMap<View, ObjectAnimator>()
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val old = previous.orEmpty()
        clearCapture()
        if (rows.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) animate(old)
        else stop()
        true
    }

    fun beforeChange() {
        if (previous != null || !rows.isAttachedToWindow || rows.height == 0 ||
            !ValueAnimator.areAnimatorsEnabled()) return
        val viewport = rows.parent as? View ?: return
        val origin = IntArray(2)
        viewport.getLocationOnScreen(origin)
        val top = origin[1]
        val bottom = top + viewport.height
        val old = HashMap<View, Position>()
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            child.getLocationOnScreen(origin)
            if (origin[1] < bottom && origin[1] + child.height > top) {
                old[child] = Position(origin[1], origin[1] - child.translationY.roundToInt())
            }
        }
        if (old.isEmpty()) return
        previous = old
        observer = rows.viewTreeObserver.also { it.addOnPreDrawListener(preDraw) }
        rows.invalidate()
    }

    private fun animate(old: Map<View, Position>) {
        val viewport = rows.parent as? View ?: return
        val origin = IntArray(2)
        viewport.getLocationOnScreen(origin)
        val top = origin[1]
        val bottom = top + viewport.height
        for (child in active.keys.toList()) {
            if (child.parent !== rows) {
                active.remove(child)?.cancel()
                child.translationY = 0f
            }
        }
        var arriving = 0
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            child.getLocationOnScreen(origin)
            val y = origin[1] - child.translationY.roundToInt()
            if (y >= bottom || y + child.height <= top) continue
            val prior = old[child]
            if (prior != null && abs(prior.base - y) <= 1) continue
            val dy = if (prior != null) {
                (prior.visual - y).toFloat().coerceIn(-viewport.height.toFloat(), viewport.height.toFloat())
            } else {
                rows.dp(18 + minOf(arriving++, 4) * 5).toFloat()
            }
            if (abs(dy) < 1f) continue
            active.remove(child)?.cancel()
            child.translationY = dy
            val animator = ObjectAnimator.ofFloat(child, View.TRANSLATION_Y, dy, 0f).apply {
                duration = Motion.ms(230)
                startDelay = if (prior == null) Motion.ms(minOf(arriving - 1, 4) * 18L) else 0L
                interpolator = DecelerateInterpolator(1.8f)
            }
            active[child] = animator
            animator.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (active[child] === animator) active.remove(child)
                }
            })
            animator.start()
        }
    }

    private fun clearCapture() {
        observer?.let { if (it.isAlive) it.removeOnPreDrawListener(preDraw) }
        observer = null
        previous = null
    }

    fun stop() {
        clearCapture()
        val animators = active.toMap()
        active.clear()
        for ((child, animator) in animators) {
            animator.cancel()
            child.translationY = 0f
        }
    }
}
