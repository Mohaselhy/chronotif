// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.widget.LinearLayout

/** Floating list container. Outer counts are real rows; inner group silhouettes remain local. */
internal class FloatingPileRows(context: Context) : LinearLayout(context)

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
