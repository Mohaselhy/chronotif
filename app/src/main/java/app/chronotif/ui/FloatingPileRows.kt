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
    private var previewRow: View? = null
    private var previewCount = 0
    private var previewLimit = 0

    fun compactRearLayers(): Int {
        val spacer = (0 until childCount).map { getChildAt(it) }.firstOrNull { it.tag == "pile:peek" }
            ?: return 0
        if (spacer.visibility != View.VISIBLE || spacer.height <= 0) return 0
        return 1
    }

    fun setClosingPreview(tag: Any?, count: Int, limitBottom: Int) {
        val next = if (tag == null || count !in 1..2) null else
            (0 until childCount).map { getChildAt(it) }.firstOrNull {
                it.tag == tag && it.visibility == View.VISIBLE && (it is CardView || it is StackView)
            }
        val face = when (next) {
            is CardView -> next
            is StackView -> next.card
            else -> null
        }
        // Allow the single rear hint to enter progressively as space becomes
        // available. The renderer clips to the actual live viewport.
        val faceBottom = if (next == null || face == null) Int.MAX_VALUE else
            next.top + if (face === next) next.height else face.bottom
        val fit = next?.takeIf {
            FloatingCascadeTiming.previewSpace(faceBottom, limitBottom)
        }
        if (previewRow !== fit) {
            (previewRow as? StackView)?.suppressRearForClosingPreview(false)
            (fit as? StackView)?.suppressRearForClosingPreview(true)
        }
        if (previewRow !== fit || previewCount != count || previewLimit != limitBottom) {
            previewRow = fit
            previewCount = if (fit == null) 0 else count
            previewLimit = limitBottom
            invalidate()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        // Compact and preview use the same single decoration. During collapse,
        // draw the exposed rear hint last so another live row cannot hide it.
        super.dispatchDraw(canvas)
        drawRearCards(canvas)
    }

    private fun drawRearCards(canvas: Canvas) {
        // The existing compact-only spacer determines the exact reserved height.
        // While closing, use the same renderer on the same live card before
        // the real compact spacer is created. Compact spacer always takes priority.
        val index = (1 until childCount).firstOrNull { getChildAt(it).tag == "pile:peek" }
        if (index == null) {
            val row = previewRow?.takeIf { it.parent === this && it.visibility == View.VISIBLE } ?: return
            val card = when (row) {
                is CardView -> row
                is StackView -> row.card
                else -> return
            }
            val left = (if (row === card) row.left else row.left + card.left).toFloat()
            val top = (if (row === card) row.top else row.top + card.top).toFloat()
            rearCards.draw(canvas, card, left, top, previewLimit.toFloat(), previewCount, outerPile = true)
            return
        }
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
        rearCards.draw(canvas, card, left, top, spacer.bottom.toFloat(), 1, outerPile = true)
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
