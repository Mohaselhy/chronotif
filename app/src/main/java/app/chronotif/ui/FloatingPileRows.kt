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
    private var removalAnchor: Pair<Int, Int>? = null

    /**
     * Keep a short, bottom-anchored list at its existing measured height while
     * blank removal gaps contract. The children move down inside the current
     * window instead of forcing WindowManager to reposition it each frame.
     * Do not expand the touch window or disturb an overflowing/scrolled list.
     */
    fun holdRemovalAnchor() {
        if (removalAnchor != null) return
        val viewport = parent as? android.widget.ScrollView ?: return
        if (height <= 0 || viewport.scrollY != 0 ||
            height > viewport.height - viewport.paddingTop - viewport.paddingBottom) return
        removalAnchor = minimumHeight to gravity
        minimumHeight = height
        gravity = (gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK.inv()) or
            android.view.Gravity.BOTTOM
    }

    /** Children already reach the same bottom anchor when the window wraps again. */
    fun releaseRemovalAnchor() {
        val saved = removalAnchor ?: return
        removalAnchor = null
        minimumHeight = saved.first
        gravity = saved.second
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
