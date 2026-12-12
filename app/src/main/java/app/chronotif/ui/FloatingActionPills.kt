// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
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

/** Fixed right-aligned capsule. Swipes replace the entire face in place;
 * neither a reveal margin nor a translated/clipped foreground is needed. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class FloatingActionPills(context: Context, cb: CardCallbacks,
    private val media: View? = null) : FrameLayout(context) {
    private enum class Mode { NORMAL, VIDEO, CLEAR }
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
    private val video = MediaAppShortcuts.button(context, MediaAppShortcuts.Target.VIDEO)
    private val videoFace = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = round(0xFF2167CC.toInt())
        addView(Ui.text(context, 14f, Color.WHITE, lines = 1).apply {
            text = "Video"
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -1, 1f))
        addView(video, LinearLayout.LayoutParams(context.dp(48), -1))
        setOnClickListener { video.performClick() }
        visibility = INVISIBLE
    }
    private val clear = Ui.text(context, 15f, Color.WHITE, lines = 1).apply {
        text = "×  Clear all"
        gravity = Gravity.CENTER
        background = round(0xFFD32F3F.toInt())
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = INVISIBLE
    }
    private val distance = context.dp(80).toFloat()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var expandedMedia = false
    private var dismissAll: (() -> Unit)? = null
    private var capturedClear: (() -> Unit)? = null
    private var mode = Mode.NORMAL
    private var origin = Mode.NORMAL
    private var active = false
    private var dragging = false
    private var rejected = false
    private var startX = 0f
    private var startY = 0f
    private var committing = false
    private val finishClear = Runnable {
        val callback = capturedClear
        capturedClear = null
        val fire = committing && isAttachedToWindow && dismissAll != null
        committing = false
        mode = Mode.NORMAL
        show(mode)
        if (fire) callback?.invoke()
    }

    private fun round(colour: Int) = GradientDrawable().apply {
        cornerRadius = context.dp(HEIGHT_DP / 2).toFloat()
        setColor(colour)
    }

    private fun faceParams(expanded: Boolean) =
        LayoutParams(if (expanded) -1 else context.dp(WIDTH_DP), -1, Gravity.RIGHT)

    init {
        clipChildren = false
        clipToPadding = false
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        addView(clear, faceParams(false))
        addView(videoFace, faceParams(false))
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

    private fun show(value: Mode) {
        face.visibility = if (value == Mode.NORMAL) VISIBLE else INVISIBLE
        videoFace.visibility = if (value == Mode.VIDEO) VISIBLE else INVISIBLE
        clear.visibility = if (value == Mode.CLEAR) VISIBLE else INVISIBLE
        if (value == Mode.VIDEO) {
            MediaAppShortcuts.updateButton(context, video, MediaAppShortcuts.Target.VIDEO)
        }
    }

    private fun reset() {
        removeCallbacks(finishClear)
        active = false
        dragging = false
        rejected = false
        committing = false
        capturedClear = null
        mode = Mode.NORMAL
        show(mode)
    }

    private fun hit(child: View, x: Float, y: Float): Boolean {
        if (!child.isShown || child.width == 0) return false
        val at = IntArray(2)
        child.getLocationOnScreen(at)
        return x >= at[0] && x < at[0] + child.width &&
            y >= at[1] && y < at[1] + child.height
    }

    fun hitsPill(x: Float, y: Float): Boolean =
        hit(face, x, y) || hit(videoFace, x, y) || hit(clear, x, y)

    private fun cancelChild(e: MotionEvent) {
        val cancel = MotionEvent.obtain(e)
        cancel.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    private fun destination(direction: Int): Mode = when {
        origin == Mode.VIDEO && direction > 0 -> Mode.NORMAL
        origin == Mode.VIDEO -> Mode.VIDEO
        direction < 0 -> Mode.VIDEO
        direction > 0 && capturedClear != null -> Mode.CLEAR
        else -> Mode.NORMAL
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (expandedMedia) return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (committing) return hitsPill(e.rawX, e.rawY)
                if (!hitsPill(e.rawX, e.rawY)) return super.dispatchTouchEvent(e)
                origin = mode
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
                if (dragging) show(destination(swipeDirection(dx, dy, distance, slop)))
                else if (!rejected) super.dispatchTouchEvent(e)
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
                mode = destination(if (rejected) 0 else swipeDirection(dx, dy, distance, slop))
                show(mode)
                dragging = false
                rejected = false
                if (mode == Mode.CLEAR) {
                    // Hold red briefly on release, then run the original guarded clear.
                    committing = true
                    postDelayed(finishClear, 140L)
                } else capturedClear = null
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (active) {
                if (!dragging && !rejected) cancelChild(e)
                active = false
                parent?.requestDisallowInterceptTouchEvent(false)
                mode = origin
                show(mode)
                capturedClear = null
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
        internal const val HEIGHT_DP = 44
        internal const val WIDTH_DP = 144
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
