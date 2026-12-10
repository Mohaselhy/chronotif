// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.widget.LinearLayout
import android.view.View
import android.graphics.Rect
import android.graphics.Typeface
import android.util.TypedValue

/** Floating list container. Outer counts are real rows; inner group silhouettes remain local. */
internal class FloatingPileRows(context: Context) : LinearLayout(context) {
    private var heldHeight = 0
    private var savedGravity = 0
    private var savedBottom = 0
    private val location = IntArray(2)
    private var guard: android.view.ViewTreeObserver.OnPreDrawListener? = null
    private var guardObserver: android.view.ViewTreeObserver? = null
    val removalReflowHeld: Boolean get() = heldHeight > 0
    private var atomicCommit = false

    /** A short bottom-anchored window must not resize on every animation frame. */
    fun beginAtomicShortRemoval(): Boolean {
        val viewport = parent as? android.widget.ScrollView ?: return false
        if (heldHeight > 0 || height <= 0 || viewport.scrollY != 0 ||
            height > viewport.height - viewport.paddingTop - viewport.paddingBottom) return false
        clearGuard()
        viewport.getLocationOnScreen(location)
        val bottom = location[1] + viewport.height
        // Keep the previous submitted frame until the new layout has the same
        // screen bottom. Do not move or draw survivor rows at the old origin.
        atomicCommit = true
        var traversals = 0
        var stable = 0
        var lastHeight = -1
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            viewport.getLocationOnScreen(location)
            val ready = kotlin.math.abs(location[1] + viewport.height - bottom) <= 1 &&
                !viewport.isLayoutRequested && !isLayoutRequested
            stable = if (ready && viewport.height == lastHeight) stable + 1 else 0
            lastHeight = viewport.height
            traversals++
            if (isAttachedToWindow && stable < 1 && traversals < 8) {
                viewport.postInvalidateOnAnimation()
                false
            } else {
                clearGuard()
                true
            }
        }
        guard = listener
        guardObserver = viewTreeObserver.also { it.addOnPreDrawListener(listener) }
        requestLayout()
        return true
    }

    val atomicRemovalPending: Boolean get() = atomicCommit

    // Hold only an already visible, fully fitting list. The reserved sensor
    // area, outer window bounds and long-list scrolling remain unchanged.
    fun beginRemovalReflow() {
        if (heldHeight > 0) return
        clearGuard()
        val viewport = parent as? android.widget.ScrollView ?: return
        if (height <= 0 || viewport.scrollY != 0 ||
            height > viewport.height - viewport.paddingTop - viewport.paddingBottom) return
        viewport.getLocationOnScreen(location)
        savedBottom = location[1] + viewport.height
        savedGravity = gravity
        heldHeight = height
        gravity = (gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK.inv()) or
            android.view.Gravity.BOTTOM
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // UnboundedHeightScrollView supplies an UNSPECIFIED height even for
        // an explicit child layout height. Enforce the hold here, not in LP.
        if (heldHeight > 0 && measuredHeight < heldHeight) {
            super.onMeasure(widthMeasureSpec,
                View.MeasureSpec.makeMeasureSpec(heldHeight, View.MeasureSpec.EXACTLY))
        }
    }

    fun endRemovalReflow(settle: Boolean = false) {
        // A harmless Running content refresh can call reconciliation again
        // during the final window handoff. It must not cancel the draw guard.
        if (heldHeight == 0) return
        heldHeight = 0
        gravity = savedGravity
        requestLayout()
        clearGuard()
        val viewport = parent as? android.widget.ScrollView ?: return
        if (!settle || !isAttachedToWindow) return
        val bottom = savedBottom
        var skipped = 0
        // Don't submit the transient frame with the new height at the old
        // window origin. Bounded to four traversals, never block indefinitely.
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            viewport.getLocationOnScreen(location)
            if (isAttachedToWindow && viewport.scrollY == 0 &&
                kotlin.math.abs(location[1] + viewport.height - bottom) > 1 && skipped < 4) {
                skipped++
                viewport.postInvalidateOnAnimation()
                false
            } else {
                clearGuard()
                true
            }
        }
        guard = listener
        guardObserver = viewTreeObserver.also { it.addOnPreDrawListener(listener) }
    }

    fun cancelRemovalReflow() {
        endRemovalReflow()
        clearGuard()
    }

    private fun clearGuard() {
        guard?.let { listener ->
            guardObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        }
        guard = null
        guardObserver = null
        atomicCommit = false
    }

    override fun onDetachedFromWindow() {
        cancelRemovalReflow()
        super.onDetachedFromWindow()
    }
}

/** Draw the actual numeral's ink bounds at the circle's geometric centre. */
internal class OuterCountBadgeView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Rect()
    private var label = ""
    private var textSizeSp = 11f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(count: Int) {
        val next = count.toString()
        if (label == next) return
        label = next
        textSizeSp = FloatingCardAppearance.outerBadgeTextSize(count)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || label.isEmpty()) return
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(cx, cy)
        paint.color = 0xFFFF4148.toInt()
        canvas.drawCircle(cx, cy, radius, paint)
        paint.color = 0xFF000000.toInt()
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
            textSizeSp, resources.displayMetrics)
        paint.getTextBounds(label, 0, label.length, ink)
        val limit = radius * 1.6f
        val extent = maxOf(ink.width(), ink.height()).toFloat()
        if (extent > limit && extent > 0f) {
            paint.textSize *= limit / extent
            paint.getTextBounds(label, 0, label.length, ink)
        }
        canvas.drawText(label, FloatingCardAppearance.centerInk(cx, ink.left, ink.right),
            FloatingCardAppearance.centerInk(cy, ink.top, ink.bottom), paint)
    }
}

/** Same non-overlapping rounded silhouettes for compact piles and expanded-list groups. */
internal class FloatingRearCards(private val context: Context) {
    private val frontOutline = Path()
    private val rearOutlines = arrayOf(Path(), Path())
    private val bounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pal = Palette(context)

    fun draw(canvas: Canvas, card: CardView, left: Float, top: Float, limitBottom: Float, count: Int,
        outerPile: Boolean = false) {
        if (count !in 1..2 || card.width <= 0 || card.height <= 0 || card.pileRadius <= 0f) return
        val right = left + card.width
        val bottom = top + card.height
        val radius = card.pileRadius
        bounds.set(left, top, right, bottom)
        frontOutline.rewind()
        frontOutline.addRoundRect(bounds, radius, radius, Path.Direction.CW)

        var offset = 0f
        for (layer in 0 until count) {
            offset += context.dp(if (outerPile) FloatingCardAppearance.outerPilePeekHeight(2)
                else FloatingCardAppearance.pileLayerHeight(layer))
            val inset = context.dp(FloatingCardAppearance.pileLayerInset(layer)).toFloat()
            bounds.set(left + inset, top + offset, right - inset, bottom + offset)
            if (bounds.width() <= 0f) return
            val rearRadius = minOf(radius, bounds.width() / 2f, bounds.height() / 2f)
            rearOutlines[layer].rewind()
            rearOutlines[layer].addRoundRect(bounds, rearRadius, rearRadius, Path.Direction.CW)
        }

        // Draw the visible portions only, avoiding dark overlaps through translucent
        // cards. For the outer pile the front outline is excluded even when
        // painting after the live children; only the exposed extension is drawn.
        val saved = canvas.save()
        canvas.clipRect(left, bottom - radius, right, minOf(bottom + offset, limitBottom))
        canvas.clipOutPath(frontOutline)
        for (layer in count - 1 downTo 0) {
            val clip = canvas.save()
            if (layer == 1) canvas.clipOutPath(rearOutlines[0])
            val colour = FloatingGlass.pilePeekColour(FloatingGlass.text(pal.text), card.pileColour, layer)
            paint.color = if (outerPile) FloatingCardAppearance.outerPileColour(colour) else colour
            canvas.drawPath(rearOutlines[layer], paint)
            canvas.restoreToCount(clip)
        }
        canvas.restoreToCount(saved)
    }
}
