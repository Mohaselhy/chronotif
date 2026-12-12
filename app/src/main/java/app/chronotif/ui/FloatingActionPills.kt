// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.chronotif.Prefs
import kotlin.math.abs

/** A full-width gesture host, not a pill-sized clipping container.
 * Foreground and coloured actions are independent round views; the face can
 * translate fully in either direction without a rectangular cutoff. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class FloatingActionPills(context: Context, cb: CardCallbacks,
    private val media: View? = null) : FrameLayout(context) {
    private val youtube = MediaAppShortcuts.button(context, MediaAppShortcuts.Target.YOUTUBE)
    private val music = MediaAppShortcuts.button(context, MediaAppShortcuts.Target.MUSIC)
    private val idle = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(youtube, LinearLayout.LayoutParams(0, -1, 1f))
        addView(Ui.text(context, 19f, FloatingGlass.text(Palette(context).text), lines = 1).apply {
            text = "⋮"
            gravity = Gravity.CENTER
            alpha = .35f
            contentDescription = "No media card available"
        }, LinearLayout.LayoutParams(0, -1, 1f))
        addView(music, LinearLayout.LayoutParams(0, -1, 1f))
    }
    private val face = media ?: idle
    private val video = MediaAppShortcuts.button(context, MediaAppShortcuts.Target.VIDEO).apply {
        background = round(0xFF2167CC.toInt())
        visibility = INVISIBLE
    }
    private val clear = Ui.text(context, 21f, Color.WHITE, lines = 1).apply {
        text = "×"
        gravity = Gravity.CENTER
        background = round(0xFFD32F3F.toInt())
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }
    private val reveal = context.dp(48).toFloat()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val outline = Path()
    private var expandedMedia = false
    private var dismissAll: (() -> Unit)? = null
    private var capturedClear: (() -> Unit)? = null
    private var shownVideo = false
    private var active = false
    private var dragging = false
    private var rejected = false
    private var startX = 0f
    private var startY = 0f
    private var origin = 0f
    private var settling: ValueAnimator? = null
    private var committing = false

    private fun round(colour: Int) = GradientDrawable().apply {
        cornerRadius = context.dp(HEIGHT_DP / 2).toFloat()
        setColor(colour)
    }

    private fun faceParams(expanded: Boolean) = LayoutParams(
        if (expanded) -1 else context.dp(144), -1, Gravity.RIGHT).apply {
        rightMargin = if (expanded) 0 else reveal.toInt()
    }

    init {
        clipChildren = false
        clipToPadding = false
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        // Coloured back controls occupy the original left/right 48dp of the face.
        addView(clear, LayoutParams(reveal.toInt(), -1, Gravity.RIGHT).apply {
            rightMargin = reveal.toInt() + context.dp(96)
        })
        addView(video, LayoutParams(reveal.toInt(), -1, Gravity.RIGHT).apply {
            rightMargin = reveal.toInt()
        })
        addView(face, faceParams(false))
        if (media == null) idle.background = surface(context)
    }

    fun bind(callback: (() -> Unit)?) {
        dismissAll = callback
        if (media == null) {
            idle.background = surface(context)
            MediaAppShortcuts.updateButton(context, youtube, MediaAppShortcuts.Target.YOUTUBE)
            MediaAppShortcuts.updateButton(context, music, MediaAppShortcuts.Target.MUSIC)
        }
        MediaAppShortcuts.updateButton(context, video, MediaAppShortcuts.Target.VIDEO)
    }

    fun setExpandedMedia(expanded: Boolean) {
        if (expandedMedia == expanded) return
        reset()
        expandedMedia = expanded
        face.layoutParams = faceParams(expanded)
    }

    // Draw only the exposed portions of the coloured rounded controls; no
    // colour bleeds through a translucent notification-coloured moving face.
    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child !== clear && child !== video) return super.drawChild(canvas, child, drawingTime)
        val save = canvas.save()
        val x = face.left + face.translationX
        val y = face.top.toFloat()
        outline.rewind()
        outline.addRoundRect(RectF(x, y, x + face.width, y + face.height),
            face.height / 2f, face.height / 2f, Path.Direction.CW)
        canvas.clipOutPath(outline)
        val result = super.drawChild(canvas, child, drawingTime)
        canvas.restoreToCount(save)
        return result
    }

    private fun offset(value: Float) {
        val x = value.coerceIn(-reveal, reveal)
        face.translationX = x
        clear.visibility = if (x > 0f && (dismissAll != null || committing)) VISIBLE else INVISIBLE
        video.visibility = if (x < 0f) VISIBLE else INVISIBLE
        invalidate()
    }

    private fun cancelAnimation() {
        val old = settling
        settling = null
        committing = false
        old?.cancel()
    }

    private fun reset() {
        cancelAnimation()
        active = false
        dragging = false
        rejected = false
        capturedClear = null
        shownVideo = false
        offset(0f)
    }

    private fun animateTo(target: Float, clearOnEnd: Boolean = false) {
        val callback = capturedClear
        capturedClear = null
        cancelAnimation()
        committing = clearOnEnd
        val anim = ValueAnimator.ofFloat(face.translationX, target)
        settling = anim
        anim.duration = Motion.ms(180L)
        anim.addUpdateListener { if (settling === anim) offset(it.animatedValue as Float) }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (settling !== anim) return
                settling = null
                val fire = committing && isAttachedToWindow && dismissAll != null
                committing = false
                shownVideo = target < 0f
                offset(if (fire) 0f else target)
                if (fire) {
                    shownVideo = false
                    callback?.invoke()
                }
            }
        })
        anim.start()
    }

    private fun hit(child: View, x: Float, y: Float): Boolean {
        if (!child.isShown || child.width == 0) return false
        val at = IntArray(2)
        child.getLocationOnScreen(at)
        return x >= at[0] && x < at[0] + child.width &&
            y >= at[1] && y < at[1] + child.height
    }

    fun hitsPill(x: Float, y: Float): Boolean =
        hit(face, x, y) || (shownVideo && hit(video, x, y)) || hit(clear, x, y)

    private fun cancelChild(e: MotionEvent) {
        val cancel = MotionEvent.obtain(e)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (expandedMedia) return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (committing) return true
                if (!hit(face, e.rawX, e.rawY)) return super.dispatchTouchEvent(e)
                cancelAnimation()
                origin = if (shownVideo) -reveal else 0f
                offset(origin)
                startX = e.rawX
                startY = e.rawY
                dragging = false
                rejected = false
                active = true
                capturedClear = dismissAll
                parent?.requestDisallowInterceptTouchEvent(true)
                super.dispatchTouchEvent(e)
                return true
            }
            MotionEvent.ACTION_MOVE -> if (active) {
                val dx = e.rawX - startX
                val dy = e.rawY - startY
                if (!dragging && !rejected && maxOf(abs(dx), abs(dy)) > slop) {
                    cancelChild(e)
                    if (abs(dx) > abs(dy) * 1.5f) dragging = true else rejected = true
                }
                if (dragging) {
                    val maximum = if (origin < 0f || capturedClear == null) 0f else reveal
                    offset((origin + dx).coerceIn(-reveal, maximum))
                } else if (!rejected) super.dispatchTouchEvent(e)
                return true
            }
            MotionEvent.ACTION_UP -> if (active) {
                val dx = e.rawX - startX
                val dy = e.rawY - startY
                active = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!dragging && !rejected && maxOf(abs(dx), abs(dy)) <= slop) {
                    capturedClear = null
                    return super.dispatchTouchEvent(e)
                }
                if (!dragging && !rejected) cancelChild(e)
                val direction = if (rejected) 0 else swipeDirection(dx, dy, reveal, slop)
                when {
                    origin < 0f && direction > 0 -> animateTo(0f)
                    origin < 0f -> animateTo(-reveal)
                    direction < 0 -> animateTo(-reveal)
                    direction > 0 && capturedClear != null -> animateTo(reveal, true)
                    else -> animateTo(0f)
                }
                dragging = false
                rejected = false
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (active) {
                if (!dragging && !rejected) cancelChild(e)
                active = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateTo(origin)
                dragging = false
                rejected = false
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
        internal const val HEIGHT_DP = 32
        internal fun swipeDirection(dx: Float, dy: Float, reveal: Float, slop: Float): Int {
            if (abs(dx) < maxOf(reveal * .65f, slop * 2f) || abs(dx) <= abs(dy) * 1.5f) return 0
            return if (dx > 0f) 1 else -1
        }

        internal fun surface(context: Context): Drawable {
            val pal = Palette(context)
            val fg = FloatingGlass.text(pal.text)
            val radius = context.dp(HEIGHT_DP / 2).toFloat()
            return when {
                Prefs.floatingCardShape == 3 && FloatingGlass.liveEnabled() ->
                    FloatingGlass.liveBackground(radius, fg, pal.ripple)
                Prefs.floatingCardShape == 3 -> FloatingGlass.background(radius, fg, pal.ripple)
                else -> Ui.pressable(FloatingGlass.solidColour(pal.card), radius, pal.ripple)
            }
        }
    }
}
