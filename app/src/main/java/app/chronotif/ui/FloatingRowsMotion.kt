// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import kotlin.math.abs

/** One bounded reflow, independent of horizontal gestures. Never retain removed content. */
internal class FloatingRowsMotion(private val rows: LinearLayout) {
    private data class Position(val visual: Float, val base: Int)
    private var previous: Map<View, Position>? = null
    private var removalRegroup = false
    private var observer: ViewTreeObserver? = null
    private val active = HashMap<View, ObjectAnimator>()
    private var peekOwner: View? = null
    private var peekView: View? = null
    private val origin = IntArray(2)
    private val easing = DecelerateInterpolator(1.8f)
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val old = previous.orEmpty()
        val exact = removalRegroup
        clearCapture()
        if (rows.isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) animate(old, exact)
        else stop()
        true
    }

    private fun isPeek(view: View) = view.tag == "pile:peek"

    private fun swiping(view: View): Boolean = when (view) {
        is CardView -> view.swipe.inMotion
        is StackView -> view.card.swipe.inMotion
        else -> false
    }

    fun beforeChange(exactRemoval: Boolean = false) {
        if (exactRemoval && previous != null) clearCapture()
        if (previous != null || !rows.isAttachedToWindow || rows.height == 0 ||
            !ValueAnimator.areAnimatorsEnabled()) return
        val viewport = rows.parent as? View ?: return
        viewport.getLocationOnScreen(origin)
        val top = origin[1]
        val bottom = top + viewport.height
        rows.getLocationOnScreen(origin)
        val rowTop = origin[1] - rows.scrollY
        val old = HashMap<View, Position>()
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (isPeek(child)) continue
            val base = rowTop + child.top
            val visual = base + child.translationY
            if (visual < bottom && visual + child.height > top) {
                old[child] = Position(visual, base)
            }
            if (base > bottom + rows.dp(48)) break
        }
        if (old.isEmpty()) return
        previous = old
        removalRegroup = exactRemoval
        observer = rows.viewTreeObserver.also { it.addOnPreDrawListener(preDraw) }
        rows.invalidate()
    }

    private fun animate(old: Map<View, Position>, exactRemoval: Boolean) {
        val viewport = rows.parent as? View ?: return
        viewport.getLocationOnScreen(origin)
        val top = origin[1]
        val bottom = top + viewport.height
        rows.getLocationOnScreen(origin)
        val rowTop = origin[1] - rows.scrollY
        peekOwner = null
        peekView = null
        for (i in 1 until rows.childCount) {
            val candidate = rows.getChildAt(i)
            if (isPeek(candidate)) {
                peekView = candidate
                peekOwner = rows.getChildAt(i - 1)
                break
            }
        }
        for (child in active.keys.toList()) {
            if (child.parent !== rows) resetRow(child)
        }
        for (i in 0 until rows.childCount) {
            val child = rows.getChildAt(i)
            if (isPeek(child)) continue
            val y = rowTop + child.top
            if ((y >= bottom || y + child.height <= top) &&
                !(exactRemoval && child in old)) {
                resetRow(child)
                syncPeek(child)
                continue
            }
            val peek = peekView.takeIf { peekOwner === child }
            val extent = if (peek != null) peek.bottom - child.top else child.height
            if (swiping(child)) {
                // A horizontal gesture owns the card: do not start another transform.
                syncPeek(child)
                continue
            }
            val prior = old[child]
            if (prior != null && !exactRemoval && abs(prior.base - y) <= 1) {
                peek?.translationY = child.translationY
                continue
            }
            val desired = prior?.let { it.visual - y } ?: FloatingCardAppearance.arrivalOffset(
                y, extent, top, bottom, rows.dp(8).toFloat())
            // The old 48dp arrival cap is not sufficient when regrouping
            // relocates a whole stack. Continue from its actual old screen
            // position, but never keep an old view or a removed snapshot.
            val dy = if (exactRemoval && prior != null) desired
                else FloatingCardAppearance.boundedRowOffset(desired, y, extent, top, bottom,
                    rows.dp(48).toFloat())
            resetRow(child)
            if (abs(dy) < 1f) {
                peek?.translationY = 0f
                continue
            }
            child.translationY = dy
            peek?.translationY = dy
            val animator = ObjectAnimator.ofFloat(child, View.TRANSLATION_Y, dy, 0f).apply {
                duration = Motion.ms(if (prior == null) 170L else 210L)
                interpolator = easing
            }
            active[child] = animator
            animator.addUpdateListener {
                syncPeek(child)
            }
            animator.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (active[child] === animator) {
                        active.remove(child)
                        child.translationY = 0f
                        syncPeek(child)
                    }
                }
            })
            animator.start()
        }
    }

    private fun syncPeek(child: View) {
        if (peekOwner !== child) return
        peekView?.takeIf { it.parent === rows }?.translationY = child.translationY
    }

    private fun resetRow(child: View) {
        active.remove(child)?.cancel()
        child.translationY = 0f
    }

    private fun clearCapture() {
        observer?.let { if (it.isAlive) it.removeOnPreDrawListener(preDraw) }
        observer = null
        previous = null
        removalRegroup = false
    }

    /** Freeze at the visible position before sliding the entire list down. */
    fun freeze() {
        clearCapture()
        peekOwner = null
        peekView = null
        val animators = active.values.toList()
        active.clear()
        animators.forEach { it.cancel() }
    }

    fun stop() {
        freeze()
        for (i in 0 until rows.childCount) rows.getChildAt(i).translationY = 0f
    }
}
