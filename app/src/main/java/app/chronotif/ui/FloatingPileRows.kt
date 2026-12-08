// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.widget.LinearLayout

/** Draw-only compact pile decoration. The real card and spacer retain their layout and hit targets. */
internal class FloatingPileRows(context: Context) : LinearLayout(context) {
    private val rearCards = FloatingRearCards(context)

    override fun dispatchDraw(canvas: Canvas) {
        drawRearCards(canvas)
        super.dispatchDraw(canvas)
    }

    private fun drawRearCards(canvas: Canvas) {
        // The existing compact-only spacer determines the exact reserved height.
        // No drawing in expanded lists or with a single notification.
        val index = (1 until childCount).firstOrNull { getChildAt(it).tag == "pile:peek" } ?: return
        val spacer = getChildAt(index)
        if (spacer.visibility != View.VISIBLE || spacer.height <= 0) return
        val row = getChildAt(index - 1)
        val card = when (row) {
            is CardView -> row
            is StackView -> row.card
            else -> return
        }
        val left = (if (row === card) row.left else row.left + card.left).toFloat()
        val top = (if (row === card) row.top else row.top + card.top).toFloat()
        val count = if (spacer.height >= context.dp(FloatingCardAppearance.pilePeekHeight(3))) 2 else 1
        rearCards.draw(canvas, card, left, top, spacer.bottom.toFloat(), count)
    }
}

/** Same non-overlapping rounded silhouettes for compact piles and expanded-list groups. */
internal class FloatingRearCards(private val context: Context) {
    private val frontOutline = Path()
    private val rearOutlines = arrayOf(Path(), Path())
    private val bounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pal = Palette(context)

    fun draw(canvas: Canvas, card: CardView, left: Float, top: Float, limitBottom: Float, count: Int) {
        if (count !in 1..2 || card.width <= 0 || card.height <= 0 || card.pileRadius <= 0f) return
        val right = left + card.width
        val bottom = top + card.height
        val radius = card.pileRadius
        bounds.set(left, top, right, bottom)
        frontOutline.rewind()
        frontOutline.addRoundRect(bounds, radius, radius, Path.Direction.CW)

        var offset = 0f
        for (layer in 0 until count) {
            offset += context.dp(FloatingCardAppearance.pileLayerHeight(layer))
            val inset = context.dp(FloatingCardAppearance.pileLayerInset(layer)).toFloat()
            bounds.set(left + inset, top + offset, right - inset, bottom + offset)
            if (bounds.width() <= 0f) return
            val rearRadius = minOf(radius, bounds.width() / 2f, bounds.height() / 2f)
            rearOutlines[layer].rewind()
            rearOutlines[layer].addRoundRect(bounds, rearRadius, rearRadius, Path.Direction.CW)
        }

        // Draw the visible portions only, avoiding dark overlaps through translucent
        // cards. The real front card is drawn normally by LinearLayout afterwards.
        val saved = canvas.save()
        canvas.clipRect(left, bottom - radius, right, minOf(bottom + offset, limitBottom))
        canvas.clipOutPath(frontOutline)
        for (layer in count - 1 downTo 0) {
            val clip = canvas.save()
            if (layer == 1) canvas.clipOutPath(rearOutlines[0])
            paint.color = FloatingGlass.pilePeekColour(FloatingGlass.text(pal.text), card.pileColour, layer)
            canvas.drawPath(rearOutlines[layer], paint)
            canvas.restoreToCount(clip)
        }
        canvas.restoreToCount(saved)
    }
}
