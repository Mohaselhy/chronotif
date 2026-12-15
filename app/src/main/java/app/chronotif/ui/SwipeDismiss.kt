// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.sign

/**
 * Horizontal swipe-to-dismiss that coexists with vertical scrolling and the view's own
 * click/long-press handling (it only takes over once a horizontal drag is recognised).
 * While [resist] says so (Swipe to clear is off), a sideways drag still takes over, so it
 * doesn't end as a tap, but the view only gives a little and springs back.
 */
class SwipeDismiss(
    private val canDismiss: () -> Boolean,
    private val onDismiss: () -> Unit,
    private val resist: () -> Boolean = { false },
) : View.OnTouchListener {
    internal var floatingMotion = false
    internal var onMotionFrame: (() -> Unit)? = null
    internal var depth: () -> Int = { 0 }
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var resisting = false
    private var returning = false
    private var exitAnimating = false
    private var startOffset = 0f
    internal val inMotion: Boolean get() = dragging || dismissing || returning
    private var tracker: VelocityTracker? = null
    var dismissing = false
        private set

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        if (dismissing || !canDismiss()) return false
        val cfg = ViewConfiguration.get(v.context)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                dragging = false
                startOffset = 0f
                // Leave a return animation running until a new horizontal drag is claimed.
                tracker?.recycle()
                tracker = VelocityTracker.obtain()
                track(e)
            }
            MotionEvent.ACTION_MOVE -> {
                track(e)
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (!dragging && abs(dx) > cfg.scaledTouchSlop && abs(dx) > abs(dy) * 1.5f) {
                    dragging = true
                    resisting = resist()
                    if (floatingMotion && returning) {
                        returning = false
                        v.animate().withEndAction(null).cancel()
                        startOffset = v.translationX
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    v.cancelLongPress()
                    v.isPressed = false
                }
                if (dragging && resisting) {
                    v.translationX = startOffset + dx * RESISTANCE
                } else if (dragging) {
                    v.translationX = startOffset + dx
                    v.alpha = 1f - (abs(v.translationX) / v.width.coerceAtLeast(1)).coerceAtMost(1f) * (if (floatingMotion) 0.45f else 0.7f)
                }
                if (floatingMotion && dragging) {
                    v.rotationY = if (android.animation.ValueAnimator.areAnimatorsEnabled())
                        FloatingCardAppearance.swipeTilt(v.translationX, v.width, depth()) else 0f
                }
                if (dragging) onMotionFrame?.invoke()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) {
                    tracker?.recycle()
                    tracker = null
                    return false
                }
                dragging = false
                val dx = e.rawX - downX
                val t = tracker
                t?.computeCurrentVelocity(1000)
                val vx = t?.xVelocity ?: 0f
                t?.recycle()
                tracker = null
                val fling = abs(vx) > cfg.scaledMinimumFlingVelocity * 6 && sign(vx) == sign(dx)
                if (!resisting && e.actionMasked == MotionEvent.ACTION_UP && (abs(dx) > v.width * 0.4f || fling)) {
                    dismissing = true
                    exitAnimating = true
                    val exit = v.animate().translationX(sign(dx) * v.width).alpha(0f)
                        .setDuration(Motion.ms(if (floatingMotion) 190L else 160L))
                    if (floatingMotion) exit.rotationY(0f).setInterpolator(android.view.animation.AccelerateInterpolator(1.15f))
                    exit.setUpdateListener { onMotionFrame?.invoke() }
                    exit.withEndAction {
                        exitAnimating = false
                        onMotionFrame?.invoke()
                        onDismiss()
                    }.start()
                } else {
                    val back = v.animate().translationX(0f).alpha(1f)
                        .setDuration(Motion.ms(if (floatingMotion) 220L else 160L))
                    if (floatingMotion) {
                        returning = true
                        back.rotationY(0f).setInterpolator(android.view.animation.DecelerateInterpolator(1.8f))
                            .withEndAction { returning = false }
                    }
                    back.setUpdateListener { onMotionFrame?.invoke() }
                    back.start()
                }
                return true
            }
        }
        return dragging
    }

    private companion object {
        /** How far a card follows the finger when it can't be swiped away. */
        const val RESISTANCE = 0.12f
    }

    /** The view is being reused for fresh content: forget any finished dismissal. */
    fun reset(v: View, force: Boolean = false) {
        // Rebinding unchanged floating content must not snap a disappearing
        // card back into view before Android confirms its removal.
        if (floatingMotion && exitAnimating && !force) return
        if (dismissing) {
            exitAnimating = false
            dismissing = false
            returning = false
            v.animate().withEndAction(null).cancel()
            v.translationX = 0f
            v.alpha = 1f
            if (floatingMotion) v.rotationY = 0f
            onMotionFrame?.invoke()
        }
    }

    /** Cancel a routed gesture without dismissing or leaving a displaced card. */
    internal fun abort(v: View) {
        tracker?.recycle()
        tracker = null
        if (dragging && !dismissing) {
            returning = false
            v.animate().withEndAction(null).cancel()
            v.translationX = 0f
            v.alpha = 1f
            if (floatingMotion) v.rotationY = 0f
            onMotionFrame?.invoke()
        }
        dragging = false
        resisting = false
        v.parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun track(e: MotionEvent) {
        val copy = MotionEvent.obtain(e)
        copy.setLocation(e.rawX, e.rawY)
        tracker?.addMovement(copy)
        copy.recycle()
    }
}
