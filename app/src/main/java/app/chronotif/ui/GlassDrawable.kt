// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import app.chronotif.core.Appearance

/**
 * A Glass surface (ADR 0035): a layer under the veil where there's no blur, the veil, a soft glow
 * inside the edge and a rim brightest at the top and bottom. Android can't blur or bend what
 * lies under one view, so this draws over the window's blur instead; a half-transparent rim
 * takes on the colour behind it. Paths and gradients are made when the size changes, never
 * per frame, so a scrolling list costs what a flat card does.
 *
 * [radii] are the eight corner radii, as [android.graphics.drawable.GradientDrawable] takes them.
 */
class GlassDrawable(
    private val glass: Appearance.Glass,
    private val radii: FloatArray,
    private val rimWidth: Float,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = rimWidth }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shape = Path()
    private val rimPath = Path()
    /** Bands stepping inwards from the rim, fainter each step: a soft glow without a blur mask. */
    private val glowPaths = List(GLOW_STEPS) { Path() }

    constructor(glass: Appearance.Glass, radius: Float, rimWidth: Float) : this(glass, FloatArray(8) { radius }, rimWidth)

    internal fun updateUniformRadius(radius: Float) {
        if (radii.all { it == radius }) return
        radii.fill(radius)
        if (!bounds.isEmpty) onBoundsChange(bounds)
        invalidateSelf()
    }

    private val gradientBounds = Rect()
    override fun onBoundsChange(bounds: Rect) {
        val r = RectF(bounds)
        shape.reset()
        shape.addRoundRect(r, radii, Path.Direction.CW)
        rimPath.reset()
        rimPath.addRoundRect(inset(r, rimWidth / 2), shrunk(rimWidth / 2), Path.Direction.CW)
        glow.strokeWidth = rimWidth * 2
        glowPaths.forEachIndexed { i, p ->
            val d = rimWidth * (2 * i + 2)
            p.reset()
            p.addRoundRect(inset(r, d), shrunk(d), Path.Direction.CW)
        }
        // A radius-only morph reuses the existing gradients. Their stops
        // depend on size, not curvature.
        if (gradientBounds == bounds) return
        gradientBounds.set(bounds)
        val h = r.height().coerceAtLeast(1f)
        // Brightest along the top and bottom edges, as light catches glass; the sides stay faint.
        // The bands are in dp so a tall card's sides fade as a short card's do.
        val edge = (EDGE_BAND * rimWidth / h).coerceIn(0.05f, 0.45f)
        rim.shader = LinearGradient(
            0f, r.top, 0f, r.bottom,
            intArrayOf(glass.rim, glass.rimSide, glass.rimSide, Appearance.withAlpha(glass.rim, (glass.rim ushr 24) * 3 / 4)),
            floatArrayOf(0f, edge, 1f - edge, 1f), Shader.TileMode.CLAMP,
        )
        glow.shader = LinearGradient(
            0f, r.top, 0f, r.bottom,
            intArrayOf(glass.glow, 0, 0, Appearance.withAlpha(glass.glow, (glass.glow ushr 24) / 2)),
            floatArrayOf(0f, edge * 1.5f, 1f - edge * 1.5f, 1f), Shader.TileMode.CLAMP,
        )
    }

    private fun inset(r: RectF, d: Float) = RectF(r.left + d, r.top + d, r.right - d, r.bottom - d)

    private fun shrunk(d: Float) = FloatArray(8) { (radii[it] - d).coerceAtLeast(0f) }

    override fun draw(canvas: Canvas) {
        if (glass.under != 0) {
            fill.color = glass.under
            canvas.drawPath(shape, fill)
        }
        fill.color = glass.veil
        canvas.drawPath(shape, fill)
        glowPaths.forEachIndexed { i, p ->
            glow.alpha = 255 * (GLOW_STEPS - i) / (GLOW_STEPS + 1)
            canvas.drawPath(p, glow)
        }
        canvas.drawPath(rimPath, rim)
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        const val GLOW_STEPS = 3
        /** How far, in rim widths, the bright top and bottom reach before the sides' faint rim. */
        const val EDGE_BAND = 14f
    }
}
