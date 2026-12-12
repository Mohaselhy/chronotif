// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** Wrap the actual recorder pill. Normal taps still reach its native buttons.
 * A deliberate rightward drag cancels that touch and moves the whole pill over red. */
@SuppressLint("ClickableViewAccessibility")
internal class SwipeClearPill(context: Context, private val face: View) : FrameLayout(context) {
    private val red = Ui.text(context, 18f, Color.WHITE, lines = 1).apply {
        text = "×"
        gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
        setPadding(dp(10), 0, 0, 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xFFD32F3F.toInt())
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }
    private var action: (() -> Unit)? = null
    private var captured: (() -> Unit)? = null
    private var x0 = 0f
    private var y0 = 0f
    private var dragging = false
    private var rejected = false
    private var committing = false
    private var settleAnimator: android.animation.ValueAnimator? = null
    private var active = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    init {
        clipChildren = true
        clipToOutline = true
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(Color.TRANSPARENT)
        }
        addView(red, LayoutParams(-1, -1))
        addView(face, LayoutParams(-1, -1))
    }

    fun bind(callback: (() -> Unit)?) {
        action = callback
        if (callback == null) reset()
    }

    private fun drawReveal(offset: Float) {
        val x = offset.coerceIn(0f, width.toFloat())
        face.translationX = x
        red.visibility = if (x > 0f) VISIBLE else INVISIBLE
        red.clipBounds = Rect(0, 0, x.toInt(), height)
    }

    private fun reset() {
        val old = settleAnimator
        settleAnimator = null
        old?.cancel()
        drawReveal(0f)
        captured = null
        active = false
        dragging = false
        rejected = false
        committing = false
    }

    private fun cancelChild(e: MotionEvent) {
        val cancel = MotionEvent.obtain(e)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun settle(commit: Boolean) {
        val callback = captured
        captured = null
        active = false
        dragging = false
        rejected = false
        parent?.requestDisallowInterceptTouchEvent(false)
        committing = commit && callback != null && action != null
        val target = if (committing) width.toFloat() else 0f
        val animator = android.animation.ValueAnimator.ofFloat(face.translationX, target)
        settleAnimator = animator
        animator.duration = Motion.ms(if (committing) 135L else 180L)
        animator.addUpdateListener { if (settleAnimator === animator && isAttachedToWindow && !active) drawReveal(it.animatedValue as Float) }
        animator.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                if (settleAnimator === animator && !active) {
                    settleAnimator = null
                    val fire = committing && isAttachedToWindow && action != null
                    committing = false
                    drawReveal(0f)
                    if (fire) callback?.invoke()
                }
            }
        })
        animator.start()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (committing) return true
                reset()
                if (action == null) return super.dispatchTouchEvent(e)
                captured = action
                active = true
                x0 = e.rawX
                y0 = e.rawY
                parent?.requestDisallowInterceptTouchEvent(true)
                super.dispatchTouchEvent(e)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (active) {
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                if (!dragging && !rejected && maxOf(abs(dx), abs(dy)) > slop) {
                    cancelChild(e)
                    if (dx > 0f && dx > abs(dy) * 1.5f) dragging = true
                    else rejected = true
                }
                if (dragging) drawReveal(dx)
                else if (!rejected) super.dispatchTouchEvent(e)
                return true
            }
            MotionEvent.ACTION_UP -> if (active) {
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                val tap = !dragging && !rejected && maxOf(abs(dx), abs(dy)) <= slop
                if (tap) {
                    active = false
                    captured = null
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return super.dispatchTouchEvent(e)
                }
                if (!dragging && !rejected) cancelChild(e)
                settle(!rejected && shouldCommit(dx, dy, width.toFloat(), slop))
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (active) {
                if (!dragging && !rejected) cancelChild(e)
                settle(false)
                return true
            }
        }
        return super.dispatchTouchEvent(e)
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    companion object {
        internal fun shouldCommit(dx: Float, dy: Float, width: Float, slop: Float): Boolean =
            width > 0f && dx >= maxOf(width * .45f, slop * 2f) && dx > abs(dy) * 1.5f
    }
}
