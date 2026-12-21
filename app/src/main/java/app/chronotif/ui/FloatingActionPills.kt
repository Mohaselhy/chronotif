// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.SuppressLint
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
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

/** Fixed right-aligned capsule, with a finger-following rounded overlay.
 * The outer silhouette stays fixed; the incoming face slides inside it. */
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
        compactButtonPadding(context, youtube)
        compactButtonPadding(context, music)
        addView(youtube, LinearLayout.LayoutParams(0, -1, 1f))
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
        compactButtonPadding(context, video)
        addView(video, LinearLayout.LayoutParams(context.dp(40), -1))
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
    private var settling: ValueAnimator? = null
    private var incoming: Mode? = null
    private var incomingSign = 1
    private var progress = 0f
    private val capsule = Path()
    private val movingCapsule = Path()
    private val rim = MediaSurfaceOutline(context)
    private var playbackGlow = false
    private var shortcutGlow = false
    private var glowVisible = false
    // Check state only while visible. This is not a drawing/animation loop:
    // redraw only when playback actually changes.
    private val glowCheck = object : Runnable {
        override fun run() {
            if (!glowVisible || !isAttachedToWindow) return
            val next = !expandedMedia && mode == Mode.NORMAL && incoming == null &&
                !playbackGlow && MediaAppShortcuts.hasPlayingShortcut(context)
            if (shortcutGlow != next) {
                shortcutGlow = next
                invalidate()
            }
            postDelayed(this, 1500L)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        glowVisible = isVisible
        removeCallbacks(glowCheck)
        if (isVisible) post(glowCheck)
        else if (shortcutGlow) {
            shortcutGlow = false
            invalidate()
        }
    }

    internal fun setPlaybackGlow(playing: Boolean) {
        if (playbackGlow == playing) return
        playbackGlow = playing
        if (!playing) shortcutGlow = false
        if (glowVisible) {
            removeCallbacks(glowCheck)
            post(glowCheck)
        }
        invalidate()
    }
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
        cornerRadius = styleRadius(context, context.dp(HEIGHT_DP).toFloat())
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

    private var boundShape: Pair<Int, Boolean>? = null

    fun bind(callback: (() -> Unit)?) {
        dismissAll = callback
        val shape = Prefs.floatingCardShape to Prefs.floatingSamsungStyle
        if (boundShape != shape) {
            boundShape = shape
            videoFace.background = round(0xFF2167CC.toInt())
            clear.background = round(0xFFD32F3F.toInt())
            invalidate()
        }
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
        incoming = null
        progress = 0f
        for (child in listOf(face, videoFace, clear)) child.translationX = 0f
        if (value == Mode.VIDEO) {
            MediaAppShortcuts.updateButton(context, video, MediaAppShortcuts.Target.VIDEO)
        }
        invalidate()
    }

    private fun viewFor(value: Mode): View = when (value) {
        Mode.NORMAL -> face
        Mode.VIDEO -> videoFace
        Mode.CLEAR -> clear
    }

    private fun overlay(value: Mode, direction: Int, amount: Float) {
        val next = value.takeUnless { it == origin }
        if (next == null) {
            show(origin)
            return
        }
        if (incoming != next && next == Mode.VIDEO) {
            MediaAppShortcuts.updateButton(context, video, MediaAppShortcuts.Target.VIDEO)
        }
        incoming = next
        incomingSign = if (direction < 0) -1 else 1
        progress = amount.coerceIn(0f, 1f)
        val under = viewFor(origin)
        val top = viewFor(next)
        val span = face.width.coerceAtLeast(1).toFloat()
        for (child in listOf(face, videoFace, clear)) {
            child.visibility = if (child === under || child === top) VISIBLE else INVISIBLE
            child.translationX = if (child === top) -incomingSign * span * (1f - progress) else 0f
        }
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val next = incoming
        if (expandedMedia) {
            super.dispatchDraw(canvas)
            return
        }
        if (next == null) {
            val radius = styleRadius(context, face.height.toFloat())
            capsule.rewind()
            capsule.addRoundRect(RectF(face.left.toFloat(), face.top.toFloat(),
                face.right.toFloat(), face.bottom.toFloat()), radius, radius, Path.Direction.CW)
            val saved = canvas.save()
            canvas.clipPath(capsule)
            super.dispatchDraw(canvas)
            canvas.restoreToCount(saved)
            drawRim(canvas)
            return
        }
        val base = viewFor(origin)
        val top = viewFor(next)
        val radius = styleRadius(context, face.height.toFloat())
        capsule.rewind()
        capsule.addRoundRect(RectF(face.left.toFloat(), face.top.toFloat(),
            face.right.toFloat(), face.bottom.toFloat()), radius, radius, Path.Direction.CW)
        movingCapsule.rewind()
        movingCapsule.addRoundRect(RectF(top.left + top.translationX, top.top.toFloat(),
            top.right + top.translationX, top.bottom.toFloat()), radius, radius, Path.Direction.CW)
        val outer = canvas.save()
        canvas.clipPath(capsule)
        val under = canvas.save()
        // Avoid bleeding the old surface through a translucent new face.
        canvas.clipOutPath(movingCapsule)
        drawChild(canvas, base, drawingTime)
        canvas.restoreToCount(under)
        drawChild(canvas, top, drawingTime)
        canvas.restoreToCount(outer)
        drawRim(canvas)
    }

    private fun drawRim(canvas: Canvas) {
        val playing = playbackGlow || shortcutGlow
        rim.draw(canvas, face.left.toFloat(), face.top.toFloat(), face.right.toFloat(),
            face.bottom.toFloat(), styleRadius(context, face.height.toFloat()),
            glow = playing && mode == Mode.NORMAL && incoming == null)
    }

    private fun cancelSettle() {
        val old = settling
        settling = null
        old?.cancel()
    }

    private fun settle(value: Mode, direction: Int, commit: Boolean) {
        cancelSettle()
        val next = if (commit) value else incoming
        if (next == null || next == origin) {
            mode = origin
            show(mode)
            capturedClear = null
            return
        }
        val from = if (incoming == next) progress else 0f
        val to = if (commit) 1f else 0f
        val sign = if (incoming == next) incomingSign else direction
        val anim = ValueAnimator.ofFloat(from, to)
        settling = anim
        anim.duration = Motion.ms(190L)
        anim.addUpdateListener {
            if (settling === anim) overlay(next, sign, it.animatedValue as Float)
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (settling !== anim) return
                settling = null
                mode = if (commit) value else origin
                show(mode)
                if (mode == Mode.CLEAR) {
                    committing = true
                    postDelayed(finishClear, 100L)
                } else capturedClear = null
            }
        })
        anim.start()
    }

    private fun reset() {
        cancelSettle()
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

    /** Stable capsule geometry, not the animated incoming child's translation. */
    fun compactTouchBoundsInWindow(): android.graphics.Rect? {
        if (expandedMedia || !isShown || !isLaidOut || face.width <= 0 || face.height <= 0) return null
        val at = IntArray(2)
        getLocationInWindow(at)
        return android.graphics.Rect(at[0] + face.left, at[1] + face.top,
            at[0] + face.right, at[1] + face.bottom)
    }

    fun hitsPill(x: Float, y: Float): Boolean =
        hit(viewFor(mode), x, y) || (incoming != null && hit(viewFor(origin), x, y))

    /** Only the ordinary active-media face accepts vertical expansion.
     * Never steal a gesture from the Video or Clear all overlay. */
    fun hitsExpandableMediaPill(x: Float, y: Float): Boolean =
        media != null && !expandedMedia && mode == Mode.NORMAL && incoming == null &&
            !committing && settling == null && hit(face, x, y)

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
                if (committing || settling != null) return hitsPill(e.rawX, e.rawY)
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
                if (dragging) {
                    val direction = if (dx < 0f) -1 else 1
                    overlay(destination(direction), direction, swipeProgress(dx, face.width.toFloat()))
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
                val direction = if (rejected) 0 else swipeDirection(dx, dy, distance, slop)
                val target = destination(direction)
                dragging = false
                rejected = false
                settle(target, direction, direction != 0 && target != origin)
                return true
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> if (active) {
                if (!dragging && !rejected) cancelChild(e)
                active = false
                parent?.requestDisallowInterceptTouchEvent(false)
                settle(origin, incomingSign, false)
                dragging = false
                rejected = false
                return true
            }
        }
        return super.dispatchTouchEvent(e)
    }

    override fun onDetachedFromWindow() {
        glowVisible = false
        shortcutGlow = false
        removeCallbacks(glowCheck)
        reset()
        super.onDetachedFromWindow()
    }

    companion object {
        internal const val HEIGHT_DP = 31
        internal const val EXPANDED_HEADER_DP = 56
        internal const val CORNER_DP = 16
        internal const val WIDTH_DP = 103
        internal const val COMPACT_ICON_PADDING_DP = 8
        internal const val COMPACT_VERTICAL_PADDING_DP = 5
        internal fun compactButtonPadding(context: Context, button: View) {
            button.setPadding(context.dp(COMPACT_ICON_PADDING_DP), context.dp(COMPACT_VERTICAL_PADDING_DP),
                context.dp(COMPACT_ICON_PADDING_DP), context.dp(COMPACT_VERTICAL_PADDING_DP))
        }
        internal fun swipeProgress(dx: Float, width: Float): Float =
            if (width > 0f) (abs(dx) / width).coerceIn(0f, 1f) else 0f
        internal fun swipeDirection(dx: Float, dy: Float, reveal: Float, slop: Float): Int {
            if (abs(dx) < maxOf(reveal * .65f, slop * 2f) || abs(dx) <= abs(dy) * 1.5f) return 0
            return if (dx > 0f) 1 else -1
        }

        internal fun compactRadius(shape: Int, samsung: Boolean, height: Float): Float =
            if (shape == 2 && !samsung) height / 2f
            else FloatingRecentIcons.miniatureRadius(shape, height)

        private fun styleRadius(context: Context, height: Float): Float =
            compactRadius(Prefs.floatingCardShape, Prefs.floatingSamsungStyle, height)

        internal fun surface(context: Context, radiusDp: Int? = null): Drawable {
            val pal = Palette(context)
            val fg = FloatingGlass.text(pal.text)
            val radius = radiusDp?.let { context.dp(it).toFloat() }
                ?: styleRadius(context, context.dp(HEIGHT_DP).toFloat())
            return when {
                Prefs.floatingCardShape == 3 && FloatingGlass.liveEnabled() ->
                    FloatingGlass.liveBackground(radius, fg, pal.ripple)
                Prefs.floatingCardShape == 3 -> FloatingGlass.background(radius, fg, pal.ripple)
                else -> Ui.pressable(FloatingGlass.solidColour(pal.card), radius, pal.ripple)
            }
        }
    }
}
