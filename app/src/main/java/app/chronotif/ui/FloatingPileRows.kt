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

/** Bottom-anchor handoff for removal. No animation ever fills a gap from below. */
internal object FloatingRemovalAnchor {
    data class Handoff(val topReserve: Int, val scroll: Int)

    // getLocationOnScreen includes the view's current translation.
    fun pinOffset(targetTop: Int, visualTop: Int, translation: Float): Float =
        translation + (targetTop - visualTop)

    fun handoff(oldHeight: Int, naturalHeight: Int, viewportHeight: Int, oldScroll: Int): Handoff {
        val shrink = (oldHeight - naturalHeight).coerceAtLeast(0)
        // A fitting list, or a list shrinking below the viewport while already
        // at its bottom, can wrap to the new size without changing the anchor.
        if (oldHeight <= viewportHeight ||
            (naturalHeight <= viewportHeight && oldHeight - oldScroll <= viewportHeight + 1))
            return Handoff(0, 0)
        // A long list keeps its current lower rows stationary. When the
        // scroll range cannot absorb the shrink, keep an empty top reserve
        // until ordinary scrolling consumes it or the pile is folded.
        return Handoff((shrink - oldScroll).coerceAtLeast(0),
            (oldScroll - shrink).coerceAtLeast(0))
    }
}

/** Floating list container. Removal is anchored at its bottom, not its top. */
internal class FloatingPileRows(context: Context) : LinearLayout(context) {
    private var heldHeight = 0
    private var naturalHeight = 0
    private var topReserve = 0
    private var bottomReserve = 0
    private var savedBottom = 0
    private val location = IntArray(2)
    private var guard: android.view.ViewTreeObserver.OnPreDrawListener? = null
    private var guardObserver: android.view.ViewTreeObserver? = null
    val removalReflowHeld: Boolean get() = heldHeight > 0
    val atomicRemovalPending: Boolean get() = guard != null
    private data class RowPin(val tag: Any?, val screenTop: Int, val baseline: Float)
    private val lowerPins = LinkedHashMap<View, RowPin>()
    private var pinObserver: android.view.ViewTreeObserver? = null
    private val pinDraw = android.view.ViewTreeObserver.OnPreDrawListener {
        applyLowerPins()
        true
    }

    // The card identity, not the current list index, owns the anchor.
    private fun pinLowerRows(below: List<View>) {
        val keep = below.toHashSet()
        for ((child, pin) in lowerPins.toMap()) {
            if (child !in keep || child.parent !== this || child.tag != pin.tag) {
                if (child.parent === this && child.tag == pin.tag) child.translationY = pin.baseline
                lowerPins.remove(child)
            }
        }
        for (child in below) {
            if (child.parent !== this || !child.isShown || child.height <= 0 || child in lowerPins) continue
            child.getLocationOnScreen(location)
            lowerPins[child] = RowPin(child.tag, location[1], child.translationY)
        }
        if (lowerPins.isNotEmpty() && pinObserver == null) {
            pinObserver = viewTreeObserver.also { it.addOnPreDrawListener(pinDraw) }
        }
    }

    private fun applyLowerPins() {
        for ((child, pin) in lowerPins.toMap()) {
            if (child.parent !== this || child.tag != pin.tag) {
                lowerPins.remove(child)
                continue
            }
            child.getLocationOnScreen(location)
            child.translationY = FloatingRemovalAnchor.pinOffset(
                pin.screenTop, location[1], child.translationY)
        }
    }

    private fun lowerPinsSettled(): Boolean = lowerPins.all { (child, pin) ->
        child.parent !== this || child.tag != pin.tag ||
            kotlin.math.abs(child.translationY - pin.baseline) <= 1f
    }

    private fun clearLowerPins() {
        pinObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(pinDraw)
        pinObserver = null
        for ((child, pin) in lowerPins) {
            if (child.parent === this && child.tag == pin.tag) child.translationY = pin.baseline
        }
        lowerPins.clear()
    }

    fun beginRemovalReflow(below: List<View>) {
        if (heldHeight > 0) {
            pinLowerRows(below)
            return
        }
        val viewport = parent as? android.widget.ScrollView ?: return
        if (height <= 0 || viewport.height <= 0) return
        clearGuard()
        viewport.getLocationOnScreen(location)
        savedBottom = location[1] + viewport.height
        heldHeight = height
        pinLowerRows(below)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        naturalHeight = measuredHeight
        // Measure all real rows naturally. Reserve only empty space above them;
        // do not remeasure or stretch the real card heights to fill the hold.
        val target = maxOf(naturalHeight + topReserve + bottomReserve, heldHeight)
        if (target != measuredHeight) setMeasuredDimension(measuredWidth, target)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (heldHeight == 0 && topReserve == 0 && bottomReserve == 0) return
        // Explicit bottom-to-top layout. A shrinking removal spacer moves only
        // rows ABOVE the gap downward; rows below it keep their coordinates.
        // The measured height and ScrollView window remain stable during exit.
        var bottom = height - paddingBottom - bottomReserve
        for (i in childCount - 1 downTo 0) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val lp = child.layoutParams as LinearLayout.LayoutParams
            bottom -= lp.bottomMargin
            val top = bottom - child.measuredHeight
            child.layout(child.left, top, child.right, bottom)
            bottom = top - lp.topMargin
        }
    }

    fun endRemovalReflow(settle: Boolean = false) {
        if (heldHeight == 0) return
        val viewport = parent as? android.widget.ScrollView
        val oldHeight = height
        heldHeight = 0
        clearGuard()
        if (!settle || viewport == null || !isAttachedToWindow) {
            topReserve = 0
            bottomReserve = 0
            clearLowerPins()
            requestLayout()
            return
        }
        val handoff = FloatingRemovalAnchor.handoff(oldHeight, naturalHeight + bottomReserve,
            viewport.height - viewport.paddingTop - viewport.paddingBottom, viewport.scrollY)
        topReserve = handoff.topReserve
        settleWindow(viewport, savedBottom, handoff.scroll)
    }

    /** Empty top reserve is consumed by natural scrolling, not a reverse animation. */
    fun releaseConsumedReserve() {
        if (heldHeight != 0 || guard != null) return
        val viewport = parent as? android.widget.ScrollView ?: return
        val scroll = viewport.scrollY
        // Release lower reserve only when real rows still fill the viewport
        // and removing it cannot clamp scroll or shift the bottom-anchored window.
        if (bottomReserve > 0 && naturalHeight + topReserve >= viewport.height &&
            scroll <= (naturalHeight + topReserve + viewport.paddingTop +
                viewport.paddingBottom - viewport.height).coerceAtLeast(0)) {
            bottomReserve = 0
            requestLayout()
            return
        }
        if (topReserve == 0 || bottomReserve != 0) return
        val wrapsAtBottom = naturalHeight <= viewport.height && !viewport.canScrollVertically(1)
        if (scroll < topReserve && !wrapsAtBottom) return
        val target = if (wrapsAtBottom) 0 else (scroll - topReserve).coerceAtLeast(0)
        viewport.getLocationOnScreen(location)
        val bottom = location[1] + viewport.height
        topReserve = 0
        settleWindow(viewport, bottom, target)
    }

    private fun settleWindow(viewport: android.widget.ScrollView, bottom: Int, targetScroll: Int) {
        clearGuard()
        var traversals = 0
        var desiredScroll = targetScroll
        var corrections = 0
        val reserveLimit = viewport.height.coerceAtLeast(1)
        var lastHeight = -1
        var stable = 0
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            val range = (height + viewport.paddingTop + viewport.paddingBottom - viewport.height).coerceAtLeast(0)
            val target = desiredScroll.coerceIn(0, range)
            val needsScroll = viewport.scrollY != target
            if (needsScroll) viewport.scrollTo(0, target)
            viewport.getLocationOnScreen(location)
            // The pin callback runs before this guard, but a scroll correction
            // above may have moved the children again in this very traversal.
            applyLowerPins()
            // Solve against the actual position of a surviving lower row, rather
            // than releasing its translation on a guessed window-settle frame.
            // First use available scroll; only then allocate invisible reserve.
            val anchor = lowerPins.entries.firstOrNull { (child, pin) ->
                child.parent === this && child.tag == pin.tag
            }
            if (!needsScroll && !viewport.isLayoutRequested && !isLayoutRequested &&
                anchor != null && corrections < 4) {
                val (child, pin) = anchor
                child.getLocationOnScreen(location)
                val naturalTop = location[1] - child.translationY + pin.baseline
                val delta = (pin.screenTop - naturalTop).toInt()
                if (kotlin.math.abs(delta) > 1) {
                    val corrected = (viewport.scrollY - delta).coerceIn(0, range)
                    val remainder = delta - (viewport.scrollY - corrected)
                    desiredScroll = corrected
                    corrections++
                    if (remainder > 1 && height >= viewport.height) {
                        val extra = remainder.coerceAtMost(reserveLimit - topReserve)
                        if (extra > 0) topReserve += extra
                    } else if (remainder < -1) {
                        val extra = (-remainder).coerceAtMost(reserveLimit - bottomReserve)
                        if (extra > 0) {
                            bottomReserve += extra
                            // A capped viewport does not move when reserve grows.
                            // Scroll through the new lower reserve instead.
                            if (height > viewport.height) desiredScroll += extra
                        }
                    }
                    requestLayout()
                    viewport.requestLayout()
                    viewport.postInvalidateOnAnimation()
                    return@OnPreDrawListener false
                }
            }
            viewport.getLocationOnScreen(location)
            val ready = !needsScroll && !viewport.isLayoutRequested && !isLayoutRequested &&
                kotlin.math.abs(location[1] + viewport.height - bottom) <= 1 &&
                lowerPinsSettled()
            stable = if (ready && lastHeight == viewport.height) stable + 1 else 0
            lastHeight = viewport.height
            traversals++
            if (isAttachedToWindow && stable < 1 && traversals < 20) {
                viewport.postInvalidateOnAnimation()
                false
            } else {
                // Bounded fallback for a real height/geometry change. Never
                // keep interactive rows translated indefinitely.
                clearLowerPins()
                clearGuard()
                true
            }
        }
        guard = listener
        guardObserver = viewTreeObserver.also { it.addOnPreDrawListener(listener) }
        requestLayout()
        viewport.requestLayout()
    }

    fun cancelRemovalReflow() {
        val relayout = heldHeight != 0 || topReserve != 0 || bottomReserve != 0
        heldHeight = 0
        topReserve = 0
        bottomReserve = 0
        clearLowerPins()
        clearGuard()
        if (relayout) requestLayout()
    }

    private fun clearGuard() {
        guard?.let { listener ->
            guardObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        }
        guard = null
        guardObserver = null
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
