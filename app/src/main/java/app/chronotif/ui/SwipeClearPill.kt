// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.abs

/** Swipe-only clear-all affordance. The entire dark foreground slides left,
 * revealing the red fixed track. No click can dismiss notifications. */
@SuppressLint("ClickableViewAccessibility")
internal class SwipeClearPill(context: Context) : FrameLayout(context) {
    private val red = Ui.text(context, 16f, Color.WHITE, lines = 1).apply {
        text = "×"
        gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        setPadding(0, 0, dp(8), 0)
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xFFD32F3F.toInt())
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val face = Ui.text(context, 20f, Color.WHITE, lines = 1).apply {
        text = "‹ ×"
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xFF303030.toInt())
            setStroke(dp(1), 0x44FFFFFF)
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var action: (() -> Unit)? = null
    private var captured: (() -> Unit)? = null
    private var x0 = 0f
    private var y0 = 0f
    private var dragging = false
    private var rejected = false
    private var committing = false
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
        isClickable = true
        isFocusable = true
        contentDescription = "Swipe left to dismiss all notifications"
    }

    fun bind(callback: (() -> Unit)?) {
        action = callback
        if (callback == null) reset()
    }

    private fun reset() {
        face.animate().cancel()
        face.translationX = 0f
        captured = null
        active = false
        dragging = false
        rejected = false
        committing = false
    }

    private fun settle(commit: Boolean) {
        val callback = captured
        captured = null
        active = false
        parent?.requestDisallowInterceptTouchEvent(false)
        if (commit && callback != null && action != null) {
            committing = true
            face.animate().translationX(-width.toFloat()).setDuration(Motion.ms(135L))
                .withEndAction {
                    if (committing) {
                        committing = false
                        if (isAttachedToWindow && action != null) callback()
                        face.translationX = 0f
                    }
                }.start()
        } else {
            face.animate().translationX(0f).setDuration(Motion.ms(180L)).start()
        }
        dragging = false
        rejected = false
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (committing || action == null) return true
                reset()
                captured = action
                x0 = e.rawX
                y0 = e.rawY
                active = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (active) {
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                if (!dragging && !rejected && maxOf(abs(dx), abs(dy)) > slop) {
                    if (dx < 0f && -dx > abs(dy) * 1.5f) dragging = true
                    else rejected = true
                }
                if (dragging) face.translationX = dx.coerceIn(-width.toFloat(), 0f)
            }
            MotionEvent.ACTION_UP -> if (active) {
                val dx = e.rawX - x0
                val dy = e.rawY - y0
                val commit = !rejected && shouldCommit(dx, dy, width.toFloat(), slop)
                val tap = !dragging && !rejected && maxOf(abs(dx), abs(dy)) <= slop
                settle(commit)
                if (tap) performClick()
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (active) settle(false)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        Toast.makeText(context, "Swipe left to dismiss all notifications", Toast.LENGTH_SHORT).show()
        return true
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    companion object {
        internal fun shouldCommit(dx: Float, dy: Float, width: Float, slop: Float): Boolean =
            width > 0f && -dx >= maxOf(width * .55f, slop * 2f) && -dx > abs(dy) * 1.5f
    }
}
