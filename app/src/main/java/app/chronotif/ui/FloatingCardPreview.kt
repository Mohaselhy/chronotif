// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import app.chronotif.Prefs
import app.chronotif.R

/** Local synthetic preview: no notification access, actions, or private data. */
internal class FloatingCardPreview(context: Context) : LinearLayout(context) {
    private val compact = LinearLayout(context).apply { orientation = VERTICAL }
    private val opened = LinearLayout(context).apply { orientation = VERTICAL }
    private val outline = MediaSurfaceOutline(context)
    private val compactDepth = FloatingCardDepth(compact, true)
    private val openedDepth = FloatingCardDepth(opened, true)
    private val headline = Ui.text(context, 15f, 0, bold = true).apply {
        setText(R.string.appearance_sample_title)
    }
    private val body = Ui.text(context, 15f, 0).apply { setText(R.string.appearance_sample_body) }
    private val title = Ui.text(context, 15f, 0, bold = true).apply { setText(R.string.appearance_sample_title) }
    private val detail = Ui.text(context, 15f, 0).apply { setText(R.string.appearance_sample_body) }
    private val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        layoutDirection = LAYOUT_DIRECTION_LTR }
    private val left = Ui.text(context, 14f, 0, bold = true, lines = 2).apply {
        setText(R.string.floating_preview_reply); gravity = Gravity.CENTER
    }
    private val right = Ui.text(context, 14f, 0, bold = true, lines = 2).apply {
        setText(R.string.floating_preview_read); gravity = Gravity.CENTER
    }
    init {
        orientation = VERTICAL
        compact.addView(headline, Ui.lp())
        compact.addView(body, Ui.lp().apply { topMargin = dp(3) })
        opened.addView(title, Ui.lp())
        opened.addView(detail, Ui.lp().apply { topMargin = dp(3) })
        row.addView(left, LayoutParams(0, -2, 1f))
        row.addView(right, LayoutParams(0, -2, 1.35f))
        opened.addView(row, Ui.lp().apply { topMargin = dp(10) })
        addView(compact, Ui.lp())
        addView(opened, Ui.lp().apply { topMargin = dp(8) })
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        refresh()
    }
    fun refresh() {
        val pal = Palette(context.applicationContext)
        val glass = Prefs.floatingCardShape == 3
        val fg = FloatingGlass.text(pal.text)
        background = if (glass) android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF365A75.toInt(), 0xFF84798B.toInt(), 0xFF294D58.toInt())).apply {
                cornerRadius = dp(18).toFloat()
            } else null
        val gutter = FloatingCardAppearance.shadowGutter(Prefs.floatingCardDepth)
        val frame = dp(maxOf(if (glass) 8 else 0, gutter))
        clipChildren = gutter == 0
        clipToPadding = gutter == 0
        setPadding(frame, frame, frame, frame)
        val pad = dp(FloatingCardAppearance.padding(Prefs.floatingCardShape))
        compact.setPadding(dp(14), dp(13), dp(14), dp(13))
        compact.minimumHeight = dp(FloatingCardAppearance.previewMinimumHeight(true))
        compact.gravity = Gravity.CENTER_VERTICAL
        opened.setPadding(pad, dp(12), pad, dp(12))
        for (v in listOf(headline, body, title, detail)) {
            v.setTextColor(fg)
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, FloatingCardAppearance.font(15f, Prefs.floatingCardFont))
        }
        for (v in listOf(left, right)) {
            v.setTextColor(fg)
            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, FloatingCardAppearance.font(14f, Prefs.floatingCardFont).coerceAtMost(18f))
            v.minimumHeight = dp(40)
            v.setPadding(dp(6), dp(6), dp(6), dp(6))
            v.background = Ui.rounded(if (glass || FloatingGlass.backgroundRgb() != null) FloatingGlass.chip(fg) else pal.chip, dp(20).toFloat())
        }
        left.layoutParams = (left.layoutParams as LayoutParams).apply { marginEnd = dp(Prefs.floatingActionGap) }
        paint()
        invalidate()
        requestLayout()
    }
    private fun paint() {
        val pal = Palette(context.applicationContext)
        for ((v, expanded) in listOf(compact to false, opened to true)) {
            val radius = FloatingCardAppearance.radius(Prefs.floatingCardShape, dp(22).toFloat(),
                dp(30).toFloat(), dp(36).toFloat(), v.width, v.height, expanded)
            v.background = if (FloatingGlass.liveEnabled()) FloatingGlass.liveBackground(radius, FloatingGlass.text(pal.text), pal.ripple)
                else if (Prefs.floatingCardShape == 3) FloatingGlass.background(radius, FloatingGlass.text(pal.text), pal.ripple)
                else Ui.rounded(FloatingCardAppearance.stackFaceColour(
                    FloatingGlass.solidColour(pal.card), Prefs.floatingSamsungStyle && !expanded,
                    Prefs.floatingSamsungStackDarkness,
                    FloatingCardAppearance.rgb(Prefs.floatingSamsungStackColour)), radius)
            (if (expanded) openedDepth else compactDepth).apply(radius,
                if (FloatingGlass.liveEnabled()) FloatingCardAppearance.opacityAlpha(Prefs.floatingLiveTint)
                else if (Prefs.floatingCardShape == 3) FloatingGlass.surfaceAlpha() else FloatingGlass.solidColour(pal.card) ushr 24)
        }
    }
    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        super.dispatchDraw(canvas)
        if (!Prefs.floatingSamsungStyle || !Prefs.floatingSamsungOutline) return
        for ((v, expanded) in listOf(compact to false, opened to true)) {
            val radius = FloatingCardAppearance.radius(Prefs.floatingCardShape, dp(22).toFloat(),
                dp(30).toFloat(), dp(36).toFloat(), v.width, v.height, expanded)
            outline.draw(canvas, v.left.toFloat(), v.top.toFloat(),
                v.right.toFloat(), v.bottom.toFloat(), radius)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        paint()
    }
}
